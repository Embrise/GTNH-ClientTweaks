package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.update.UpdateVersion;
import java.security.DigestOutputStream;
import gtnhclienttweaks.codec.MiniJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.EnumMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Discovers launcher instances and migration archives, scans migratable client data,
 * and performs per-file import with backup and selective ZIP export.
 */
public final class MigrationEngine {
    public static final String MANIFEST_ENTRY = "gtnh-migration-manifest.json";
    public static final int MAX_NOTE_LENGTH = 160;
    public static final int MAX_EXPORT_NAME_LENGTH = 180;
    private static final Pattern PACK_TITLE_VER = Pattern.compile(
        "(?i)(?:GT\\s*:?\\s*New\\s+Horizons|GTNH)\\s+v?(\\d+\\.\\d+(?:\\.\\d+)?(?:-[A-Za-z0-9.]+)?)");
    private static final Pattern PACK_FOLDER_VER = Pattern.compile(
        "(?i)(?:GT[_ -]*New[_ -]*Horizons|GTNH)[_ -]*v?(\\d+\\.\\d+(?:\\.\\d+)?(?:-[A-Za-z0-9.]+)?)");
    private static final Pattern WIN_RESERVED_NAME = Pattern.compile(
        "(?i)^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?$");
    public static final class CancelledException extends RuntimeException {}

    private MigrationEngine() {}

    static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancelledException();
    }

    public static List<MigrationItem.DiscoveredSource> discoverSources(Path currentGameDir) {
        return discoverSources(currentGameDir, true, true, null);
    }

    public static List<MigrationItem.DiscoveredSource> discoverSources(
        Path currentGameDir,
        boolean includeInstances,
        boolean includeZips,
        MigrationItem.ProgressListener progress
    ) {
        Path current = currentGameDir.toAbsolutePath().normalize();
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        List<MigrationItem.DiscoveredSource> result = new ArrayList<>();
        Set<Path> exportDirs = new LinkedHashSet<>();
        if (includeZips) exportDirs.addAll(ClientTweaksPaths.packageRoots(current));

        if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
            if (includeInstances) {
                notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingInstances"));
            }
            List<MigrationItem.DiscoveredSource> instances = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                for (Path candidate : ds) {
                    checkCancelled();
                    if (!Files.isDirectory(candidate) || isSamePathSafe(candidate, currentInstance)) continue;
                    Path mcDir = findInstanceMcDir(candidate);
                    if (mcDir == null) continue;
                    if (includeZips) exportDirs.addAll(ClientTweaksPaths.packageRoots(mcDir));
                    if (!includeInstances || !DataSource.hasMigratableMarker(mcDir)) continue;
                    String instName = DataSource.readInstanceName(candidate, candidate.getFileName().toString());
                    String packVer = detectModpackVersion(mcDir, null);
                    instances.add(new MigrationItem.DiscoveredSource(
                        mcDir,
                        false,
                        instName,
                        candidate.toString(),
                        instName,
                        packVer,
                        "",
                        "",
                        "",
                        0L,
                        lastModifiedSafe(mcDir)
                    ));
                }
            } catch (IOException ignored) {
            }
            if (includeInstances) {
                Collections.sort(instances, (a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
                result.addAll(instances);
            }
        }

        if (includeZips) {
            notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingZips"));
            List<MigrationItem.DiscoveredSource> zips = new ArrayList<>();
            Set<Path> seenZips = new HashSet<>();
            for (Path exportDir : exportDirs) collectZips(exportDir, seenZips, zips);
            Collections.sort(zips, (a, b) -> Long.compare(zipTimestamp(b), zipTimestamp(a)));
            result.addAll(zips);
        }
        return result;
    }

    private static void collectZips(Path dir, Set<Path> seen, List<MigrationItem.DiscoveredSource> out) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                checkCancelled();
                if (!Files.isRegularFile(p)) continue;
                String fn = p.getFileName().toString();
                if (!fn.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                Path norm = p.toAbsolutePath().normalize();
                if (seen.add(norm)) {
                    DataSource.ZipMeta meta = DataSource.peekZipMeta(norm);
                    out.add(new MigrationItem.DiscoveredSource(
                        norm,
                        true,
                        fn,
                        norm.getParent().toString(),
                        meta != null ? meta.sourceInstance : "",
                        meta != null ? meta.modpackVersion : "",
                        meta != null ? meta.exportedAt : "",
                        meta != null ? meta.note : "",
                        meta != null ? meta.modVersion : "",
                        sizeSafe(norm),
                        lastModifiedSafe(norm),
                        meta != null ? meta.personalCount : 0,
                        meta != null ? meta.multiplayerCount : 0,
                        meta != null ? meta.worldCount : 0,
                        meta != null ? meta.extraCount : 0,
                        meta != null ? meta.fileCount : 0,
                        meta != null ? meta.worldNames : Collections.<String>emptyList()
                    ));
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static long zipTimestamp(MigrationItem.DiscoveredSource source) {
        if (source.exportedAt != null && !source.exportedAt.isEmpty()) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
                fmt.setLenient(false);
                return fmt.parse(source.exportedAt).getTime();
            } catch (ParseException ignored) {
            }
        }
        return source.lastModified;
    }

    private static Path findInstanceMcDir(Path instanceDir) {
        Path dotMc = instanceDir.resolve(".minecraft");
        if (Files.isDirectory(dotMc)) return dotMc;
        Path mc = instanceDir.resolve("minecraft");
        return Files.isDirectory(mc) ? mc : null;
    }

    public static String normalizeUuid(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.length() == 32 && trimmed.matches("[0-9a-f]{32}")) {
            return trimmed.substring(0, 8) + "-" + trimmed.substring(8, 12) + "-"
                + trimmed.substring(12, 16) + "-" + trimmed.substring(16, 20) + "-"
                + trimmed.substring(20);
        }
        return trimmed;
    }

    public static List<MigrationItem> scanSource(DataSource src, Path targetGameDir, String currentPlayerUuid) {
        return scanSource(src, targetGameDir, currentPlayerUuid, null);
    }

    public static List<MigrationItem> scanSource(
        DataSource src,
        Path targetGameDir,
        String currentPlayerUuid,
        MigrationItem.ProgressListener progress
    ) {
        List<MigrationItem> items = new ArrayList<>();
        checkCancelled();
        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanWorlds"));
        Set<String> vpServerDirs = new HashSet<>(src.listChildren("visualprospecting/server"));
        Set<String> saveNames = new HashSet<>();
        for (String name : src.listChildren("saves")) {
            checkCancelled();
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/" + name + "/level.dat")) {
                saveNames.add(name);
                WorldSave.scan(src, name, items, vpServerDirs);
            }
        }

        checkCancelled();
        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanMp"));
        List<String> vpPlayers = src.listChildren("visualprospecting/client");
        for (String pUuid : vpPlayers) {
            checkCancelled();
            if (!src.exists("visualprospecting/client/" + pUuid) || src.listChildren("visualprospecting/client/" + pUuid).isEmpty()) {
                continue;
            }
            for (String worldDir : src.listChildren("visualprospecting/client/" + pUuid)) {
                checkCancelled();
                if (vpServerDirs.contains(worldDir) || matchesAnySave(worldDir, saveNames)) continue;
                MigrationItem item = buildVpItem(
                    MigrationItem.Category.VP_CLIENT, src,
                    "visualprospecting/client/" + pUuid + "/" + worldDir, worldDir, pUuid
                );
                if (item != null) items.add(item);
            }
        }

        for (String folder : src.listChildren("journeymap/data/mp")) {
            checkCancelled();
            MigrationItem item = buildJmItem(MigrationItem.Category.JM_MP, src, "journeymap/data/mp/" + folder, folder);
            if (item != null) items.add(item);
        }

        for (String folder : src.listChildren("TCNodeTracker")) {
            checkCancelled();
            if (saveNames.contains(folder) || folder.equals("sp_world")) continue;
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!src.exists(jsonRel)) continue;
            int count = 0;
            try { count = DataMergers.countTcNodes(src.readFile(jsonRel)); } catch (IOException ignored) {}
            MigrationItem tcItem = new MigrationItem(MigrationItem.Category.TC_NODES,
                "TCNodeTracker/" + folder, folder, null, L10n.tr("gtnhclienttweaks.migration.item.tcNodes", count), count == 0);
            items.add(tcItem);
        }

        checkCancelled();
        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanSettings"));
        for (String name : new String[]{"bookmarks.ini", "favorites.ini"}) {
            checkCancelled();
            String file = "saves/NEI/global/" + name;
            if (!src.exists(file)) continue;
            int count = countNonCommentLines(src, file);
            if (count == 0) continue;
            MigrationItem item = MigrationItem.simple(MigrationItem.Category.NEI_GLOBAL, file,
                L10n.tr(name.equals("bookmarks.ini")
                    ? "gtnhclienttweaks.migration.item.neiBookmarks"
                    : "gtnhclienttweaks.migration.item.neiFavorites", count));
            item.files.add(file);
            items.add(item);
        }
        MigrationPolicy.addServers(src, items);
        PersonalSettings.scan(src, items);
        checkCancelled();
        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanExtras"));
        ExtraFiles.scan(src, items);
        ExtraFiles.scanPackOrder(src, items, targetGameDir);
        checkCancelled();
        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanStats"));
        for (MigrationItem item : items) {
            checkCancelled();
            if (item.category == MigrationItem.Category.TC_NODES) item.files.add(item.sourceRelDir + "/nodes.json");
            if (item.category.personal()) item.importSummary = PersonalSettings.preview(src, item, targetGameDir);
            for (String path : item.files) {
                checkCancelled();
                item.bytes += src.size(path);
                long mtime = src.lastModified(path);
                if (mtime > item.lastModified) item.lastModified = mtime;
            }
            if (item.world != null) item.lastModified = item.world.played;
        }
        checkCancelled();
        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanConflicts"));
        MigrationPolicy.prepare(src, items, targetGameDir, currentPlayerUuid);
        checkCancelled();
        Collections.sort(items, (a, b) -> {
            if (a.empty != b.empty) return a.empty ? 1 : -1;
            int catCmp = Integer.compare(a.category.ordinal(), b.category.ordinal());
            if (catCmp != 0) return catCmp;
            if (a.category == MigrationItem.Category.PACKS) {
                boolean aActive = a.packOrder > 0, bActive = b.packOrder > 0;
                if (aActive != bActive) return aActive ? -1 : 1;
                if (aActive) {
                    int rankCmp = Integer.compare(a.packOrder, b.packOrder);
                    if (rankCmp != 0) return rankCmp;
                }
            }
            return a.displayName.compareToIgnoreCase(b.displayName);
        });
        return items;
    }

    public static String previewPackOrder(MigrationItem order, List<MigrationItem> items) {
        Set<String> available = new HashSet<>(order.targetExistingPacks);
        for (MigrationItem it : items) {
            if (it.selected && it.category == MigrationItem.Category.PACKS) {
                available.add(MigrationItem.packName(it.sourceKey));
            }
        }
        List<String> kept = new ArrayList<>();
        int missing = 0;
        for (String p : order.activePacks) {
            if (available.contains(p)) kept.add(p);
            else missing++;
        }
        if (kept.isEmpty()) return L10n.tr("gtnhclienttweaks.migration.packOrder.previewNone", missing);
        if (missing == 0 && kept.equals(order.targetActivePacks)) {
            return L10n.tr("gtnhclienttweaks.migration.packOrder.previewSame", kept.size());
        }
        if (missing == 0) return L10n.tr("gtnhclienttweaks.migration.packOrder.previewAll", kept.size());
        return L10n.tr("gtnhclienttweaks.migration.packOrder.previewPartial", kept.size(), order.activePacks.size(), missing);
    }

    private static MigrationItem buildVpItem(
        MigrationItem.Category cat, DataSource src, String relDir, String worldDir,
        String playerUuid
    ) {
        int dimCount = 0, veins = 0, fluids = 0;
        List<String> files = new ArrayList<>();
        for (String fn : src.listChildren(relDir)) {
            if (fn.matches("DIM-?[0-9]+[.]dat")) {
                try {
                    DataMergers.VpDimStats stats = DataMergers.inspectVpDim(src.readFile(relDir + "/" + fn));
                    if (stats.version < 2 || stats.version > 3 || !fn.equals("DIM"+stats.dimId+".dat")) continue;
                    files.add(relDir + "/" + fn);
                    dimCount++;
                    veins += stats.oreVeins;
                    fluids += stats.undergroundFluids;
                } catch (IOException ignored) {
                }
            }
        }
        if (dimCount == 0) return null;
        MigrationItem item = new MigrationItem(cat, relDir, worldDir, playerUuid,
            L10n.tr("gtnhclienttweaks.migration.item.vp", dimCount, veins, fluids), veins == 0 && fluids == 0);
        item.files.addAll(files);
        return item;
    }

    private static boolean matchesAnySave(String worldDir, Set<String> saveNames) {
        if (worldDir == null || saveNames.isEmpty()) return false;
        for (String save : saveNames) {
            if (worldDir.equals(save) || worldDir.startsWith(save + "_")) return true;
        }
        return false;
    }

    private static MigrationItem buildJmItem(
        MigrationItem.Category cat, DataSource src, String relDir, String folder
    ) {
        List<String> files = src.listFilesRecursive(relDir);
        if (files.isEmpty() && src.listChildren(relDir).isEmpty()) return null;
        Set<String> dims = new HashSet<>();
        int tiles = 0, waypoints = 0;
        String prefix = relDir + "/";
        for (String f : files) {
            if (!f.startsWith(prefix)) continue;
            String sub = f.substring(prefix.length());
            if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                waypoints++;
            } else if (sub.startsWith("DIM")) {
                int slash = sub.indexOf('/');
                if (slash > 0) dims.add(sub.substring(0, slash));
                if (sub.endsWith(".png")) tiles++;
            }
        }
        MigrationItem item = new MigrationItem(cat, relDir, folder, null,
            L10n.tr("gtnhclienttweaks.migration.item.jm", dims.size(), waypoints, tiles), tiles == 0 && waypoints == 0);
        for (String file : files) {
            if (!file.startsWith(prefix)) continue;
            String part = file.substring(prefix.length());
            if ((part.startsWith("waypoints/") && part.endsWith(".json"))
                || (part.startsWith("DIM") && part.endsWith(".png"))) item.files.add(file);
        }
        item.worldId = DataMergers.extractJmWorldId(folder);
        return item;
    }

    private static int countNonCommentLines(DataSource src, String relPath) {
        try {
            String text = new String(src.readFile(relPath), StandardCharsets.UTF_8);
            int c = 0;
            for (String line : text.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith(";")) c++;
            }
            return c;
        } catch (IOException e) {
            return 0;
        }
    }

    public static MigrationItem.Report executeImport(
        DataSource src,
        List<MigrationItem> items,
        Path targetGameDir,
        String currentPlayerUuid,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        Path targetRoot = targetGameDir.toAbsolutePath().normalize();
        if (src instanceof DataSource.ZipDataSource) {
            notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
            ((DataSource.ZipDataSource) src).verifyContents(progress);
        }
        MigrationPolicy.verify(src, items, targetRoot, currentPlayerUuid);
        WorldTargets.space(items, targetRoot);
        String backupSource = formatPackOrigin(src.modpackVersion(), src.sourceInstance());
        if (backupSource.isEmpty()) backupSource = src.displayName();
        try (MigrationBackup backup = new MigrationBackup(targetRoot, "import", backupSource)) {
            return applyImport(src, items, targetRoot, progress, backup);
        }
    }

    private static MigrationItem.Report applyImport(DataSource src, List<MigrationItem> items, Path targetRoot,
            MigrationItem.ProgressListener progress, MigrationBackup backup) throws IOException {
        Set<MigrationItem.Category> chosen = selection(items);
        Set<String> availablePacks = new HashSet<>(ExtraFiles.listPackNames(targetRoot));
        for (MigrationItem it : items) {
            if (it.selected && it.category == MigrationItem.Category.PACKS) {
                availablePacks.add(MigrationItem.packName(it.sourceKey));
            }
        }
        Set<String> processed = new HashSet<>();
        WorldTargets targets = null;
        List<String> warnings = new ArrayList<>();

        Map<MigrationItem.Category, List<String>> extras = new EnumMap<>(MigrationItem.Category.class);
        int itemsProcessed = 0, filesWritten = 0, settingsFiles = 0, extraFiles = 0;
        int addedVeins = 0, addedFluids = 0, addedWaypoints = 0, mergedTiles = 0;
        int addedNodes = 0, addedNeiLines = 0, addedServers = 0;

        for (MigrationItem item : items) {
            if (!item.selected) continue;
            itemsProcessed++;
            if (item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER) {
                notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.importItem", item.category.tag()));
                for (String path : item.files) {
                    if (!processed.add(path)) continue;
                    Path file = targetRoot.resolve(path);
                    byte[] before = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
                    byte[] after = PersonalSettings.merge(path, src.readFile(path), before, chosen, availablePacks, warnings);
                    if (after != null && !java.util.Arrays.equals(before, after)) {
                        backup.write(file, after);
                        settingsFiles++;
                        filesWritten++;
                    }
                }
                continue;
            }
            if (item.category.extra()) {
                extras.computeIfAbsent(item.category, k -> new ArrayList<>()).addAll(item.files);
                continue;
            }
            switch (item.category) {
                case WORLD:
                    if (targets == null) targets = new WorldTargets(targetRoot);
                    WorldTargets.Copy copy = targets.new Copy(item.world);
                    filesWritten += item.world.stage(src, backup, copy, progress);
                    item.importedWorld = L10n.tr("gtnhclienttweaks.migration.world.added", copy.label, "saves/" + copy.folder);
                    break;
                case VP_CLIENT: {
                    Path dstDir = targetRoot.resolve(item.sourceRelDir);
                    for (String file : item.files) {
                        String fn = file.substring(item.sourceRelDir.length()+1);
                        if (!fn.startsWith("DIM") || !fn.endsWith(".dat")) continue;
                        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeVp", item.category.tag(), fn));
                        Path dstFile = dstDir.resolve(fn);
                        byte[] dstBytes = Files.isRegularFile(dstFile) ? Files.readAllBytes(dstFile) : null;
                        byte[] input = src.readFile(item.sourceRelDir + "/" + fn);
                        if (java.util.Arrays.equals(input, dstBytes)) continue;
                        DataMergers.MergeResult res = DataMergers.mergeVpDim(input, dstBytes);
                        if (res.warning != null) warnings.add(item.displayName + "/" + fn + ": " + res.warning);
                        if (res.changed) {
                            backup.write(dstFile, res.data);
                            if (dstBytes == null) preserveDate(src, file, backup.staged(dstFile), warnings);
                            filesWritten++;
                        }
                        addedVeins += res.addedCount;
                        addedFluids += res.secondaryAddedCount;
                    }
                    break;
                }
                case JM_MP: {
                    Path dstDir = targetRoot.resolve(item.sourceRelDir);
                    Set<String> existingWaypointKeys = collectTargetWaypointKeys(dstDir.resolve("waypoints"));
                    List<String> srcFiles = item.files;
                    String prefix = item.sourceRelDir + "/";
                    int idx = 0;
                    for (String f : srcFiles) {
                        idx++;
                        if (!f.startsWith(prefix)) continue;
                        String sub = f.substring(prefix.length());
                        if (idx == 1 || idx % 40 == 0 || idx == srcFiles.size()) {
                            notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.migrateJm",
                                item.category.tag(), idx, srcFiles.size()), idx - 1, srcFiles.size());
                        }
                        byte[] srcBytes = src.readFile(f);
                        if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                            String wpFileName = sub.substring("waypoints/".length());
                            if (existingWaypointKeys.add(DataMergers.waypointDedupKey(srcBytes, wpFileName))) {
                                Path dst = uniqueSibling(backup, dstDir.resolve("waypoints"), wpFileName);
                                backup.write(dst, srcBytes);
                                preserveDate(src, f, backup.staged(dst), warnings);
                                filesWritten++;
                                addedWaypoints++;
                            }
                        } else if (sub.endsWith(".png")) {
                            Path dstFile = dstDir.resolve(sub);
                            if (!Files.exists(dstFile)) {
                                backup.write(dstFile, srcBytes);
                                preserveDate(src, f, backup.staged(dstFile), warnings);
                                filesWritten++;
                                mergedTiles++;
                            } else {
                                byte[] current = Files.readAllBytes(dstFile);
                                if (java.util.Arrays.equals(srcBytes, current)) continue;
                                byte[] merged = DataMergers.mergeJmTilePng(srcBytes, current);
                                if (merged != null) {
                                    backup.write(dstFile, merged);
                                    filesWritten++;
                                    mergedTiles++;
                                }
                            }
                        }
                    }
                    break;
                }
                case TC_NODES: {
                    notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeTc", item.displayName));
                    Path dstFile = targetRoot.resolve(item.sourceRelDir).resolve("nodes.json");
                    byte[] dstBytes = Files.isRegularFile(dstFile) ? Files.readAllBytes(dstFile) : null;
                    DataMergers.MergeResult res = DataMergers.mergeTcNodes(src.readFile(item.sourceRelDir + "/nodes.json"), dstBytes);
                    if (res.warning != null) warnings.add(item.displayName + ": " + res.warning);
                    if (res.changed) {
                        backup.write(dstFile, res.data);
                        filesWritten++;
                    }
                    addedNodes += res.addedCount;
                    break;
                }
                case NEI_GLOBAL: {
                    notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeNei"));
                    for (String rel : item.files) {
                        boolean isBookmarks = rel.endsWith("bookmarks.ini");
                        Path dst = targetRoot.resolve(rel);
                        byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                        byte[] original = src.readFile(rel);
                        if (java.util.Arrays.equals(original, dstBytes)) continue;
                        DataMergers.MergeResult res = isBookmarks
                            ? DataMergers.mergeNeiBookmarks(original, dstBytes)
                            : DataMergers.mergeNeiFavorites(original, dstBytes);
                        if (res.changed) {
                            backup.write(dst, res.data);
                            filesWritten++;
                        }
                        addedNeiLines += res.addedCount;
                    }
                    break;
                }
                case SERVERS_DAT: {
                    notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeServers"));
                    if (!processed.add("servers.dat")) break;
                    Path dst = targetRoot.resolve("servers.dat");
                    byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                    DataMergers.MergeResult res = DataMergers.mergeServersDat(MigrationPolicy.servers(src, items), dstBytes);
                    if (res.changed) {
                        backup.write(dst, res.data);
                        filesWritten++;
                    }
                    addedServers += res.addedCount;
                    break;
                }
            }
        }

        for (Map.Entry<MigrationItem.Category, List<String>> entry : extras.entrySet()) {
            extraFiles += ExtraFiles.copy(entry.getKey(), entry.getValue(), src, targetRoot, backup, warnings, progress);
        }
        for (MigrationItem item : items) if (item.selected && item.world != null) item.world.verify(src);
        backup.commit(progress);
        return new MigrationItem.Report(
            itemsProcessed, filesWritten + extraFiles, settingsFiles, extraFiles, addedVeins, addedFluids,
            addedWaypoints, mergedTiles, addedNodes, addedNeiLines, addedServers,
            backup.dir, null, warnings
        );
    }

    // Only new exploration files keep the source date. A real merge is a new revision.
    private static void preserveDate(DataSource src, String path, Path dst, List<String> warnings) {
        long modified = src.lastModified(path);
        if (modified <= 0) return;
        try {
            Files.setLastModifiedTime(dst, java.nio.file.attribute.FileTime.fromMillis(modified));
        } catch (IOException | UnsupportedOperationException ex) {
            String note = L10n.tr("gtnhclienttweaks.migration.warn.preserveDate");
            if (!warnings.contains(note)) warnings.add(note);
        }
    }

    private static Set<MigrationItem.Category> selection(List<MigrationItem> items) {
        Set<MigrationItem.Category> chosen = java.util.EnumSet.noneOf(MigrationItem.Category.class);
        for (MigrationItem it : items) if (it.selected) chosen.add(it.category);
        return chosen;
    }

    public static String normalizeNote(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        return cleaned.length() > MAX_NOTE_LENGTH ? cleaned.substring(0, MAX_NOTE_LENGTH).trim() : cleaned;
    }

    public static String stripZipSuffix(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            return trimmed.substring(0, trimmed.length() - 4).trim();
        }
        return trimmed;
    }

    public static String exportFileNameError(String rawName) {
        String stem = stripZipSuffix(rawName);
        if (stem.isEmpty()) return L10n.tr("gtnhclienttweaks.migration.err.emptyExportName");
        if (".".equals(stem) || "..".equals(stem) || stem.endsWith(".") || stem.endsWith(" ")) {
            return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
        }
        for (int i = 0; i < stem.length(); i++) {
            char c = stem.charAt(i);
            if (c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0) {
                return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
            }
        }
        if (WIN_RESERVED_NAME.matcher(stem).matches()) {
            return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
        }
        if ((stem + ".zip").length() > MAX_EXPORT_NAME_LENGTH) {
            return L10n.tr("gtnhclienttweaks.migration.err.exportNameTooLong", MAX_EXPORT_NAME_LENGTH);
        }
        return null;
    }

    public static String normalizeExportFileName(String rawName) {
        return stripZipSuffix(rawName) + ".zip";
    }

    public static String detectModpackVersion(Path gameDir, String windowTitle) {
        if (gameDir != null) {
            Path norm = gameDir.toAbsolutePath().normalize();
            String[] configCandidates = {
                "config/CustomMainMenu/mainmenu.json",
                "config/CustomMainMenu/menu.json",
                "config/itlt.cfg",
                "config/itlt/itlt.cfg",
                "config/betterloadingscreen/betterloadingscreen.cfg"
            };
            for (String rel : configCandidates) {
                Path candidate = norm.resolve(rel);
                if (!Files.isRegularFile(candidate)) continue;
                try {
                    if (Files.size(candidate) > 512L * 1024L) continue;
                    String content = new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
                    String ver = extractPackVersion(content, PACK_TITLE_VER);
                    if (!ver.isEmpty()) return "GTNH " + ver;
                } catch (IOException ignored) {
                }
            }
        }
        String fromTitle = extractPackVersion(windowTitle, PACK_TITLE_VER);
        if (!fromTitle.isEmpty()) return "GTNH " + fromTitle;
        if (gameDir != null) {
            Path parent = gameDir.toAbsolutePath().normalize().getParent();
            if (parent != null) {
                String folderName = parent.getFileName() != null ? parent.getFileName().toString() : "";
                String fromFolder = extractPackVersion(folderName, PACK_FOLDER_VER);
                if (!fromFolder.isEmpty()) return "GTNH " + fromFolder;
                String inst = DataSource.readInstanceName(parent, "");
                String fromInst = extractPackVersion(inst, PACK_FOLDER_VER);
                if (!fromInst.isEmpty()) return "GTNH " + fromInst;
            }
        }
        return "";
    }

    private static String extractPackVersion(String text, Pattern pattern) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    public static String formatPackOrigin(String modpackVersion, String sourceInstance) {
        String ver = modpackVersion == null ? "" : modpackVersion.trim();
        String inst = sourceInstance == null ? "" : sourceInstance.trim();
        boolean genericInst = ".minecraft".equalsIgnoreCase(inst) || "minecraft".equalsIgnoreCase(inst);
        if (!ver.isEmpty() && (inst.isEmpty() || genericInst)) {
            return ver;
        }
        if (!ver.isEmpty() && !inst.isEmpty()) {
            String normVer = ver.replaceAll("\\s+", " ");
            String normInst = inst.replaceAll("\\s+", " ");
            return normVer.equalsIgnoreCase(normInst) ? ver : inst + " (" + ver + ")";
        }
        return !inst.isEmpty() ? inst : "";
    }

    public static boolean isNewerModVersion(String packModVersion, String currentModVersion) {
        String pack = packModVersion == null ? "" : packModVersion.trim();
        String current = currentModVersion == null ? "" : currentModVersion.trim();
        if (pack.isEmpty() || current.isEmpty()) return false;
        try {
            return UpdateVersion.compareVersion(pack, current) > 0;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static String defaultExportFileName(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        String instName = DataSource.readInstanceName(norm.getParent(), "GTNH");
        String safeName = instName.replaceAll("[^a-zA-Z0-9._-]+", "_");
        if (safeName.isEmpty()) safeName = "GTNH";
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        return "GTNH-Migration-" + safeName + "-" + stamp + ".zip";
    }

    public static Path defaultExportPath(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        return ClientTweaksPaths.packages(norm).resolve(defaultExportFileName(norm));
    }

    public static MigrationItem.Report executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        return executeExport(sourceGameDir, items, outputZip, instanceLabel, false, progress);
    }

    public static MigrationItem.Report executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        boolean overwrite,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        return executeExport(sourceGameDir, items, outputZip, instanceLabel, null, null, overwrite, progress);
    }

    public static MigrationItem.Report executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        String modpackVersion,
        String note,
        boolean overwrite,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        Path srcRoot = sourceGameDir.toAbsolutePath().normalize();
        Path zipTarget = outputZip.toAbsolutePath().normalize();
        if (zipTarget.startsWith(srcRoot.resolve("saves"))) throw DataSource.ZipDataSource.invalid();
        WorldTargets.space(items, zipTarget.getParent());
        boolean managed = zipTarget.getParent().equals(ClientTweaksPaths.packages(srcRoot));
        if (managed) MigrationWork.managed(srcRoot, zipTarget.getParent());
        else Files.createDirectories(zipTarget.getParent());
        if (!overwrite && Files.exists(zipTarget)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.exportExists"));
        String resolvedPackVersion = (modpackVersion == null || modpackVersion.trim().isEmpty())
            ? detectModpackVersion(srcRoot, null) : modpackVersion.trim();
        String cleanedNote = normalizeNote(note);
        try (MigrationWork work = managed ? new MigrationWork(srcRoot) : null) {
            Path parent = managed ? work.dir : zipTarget.getParent();
            Path tmpZip = Files.createTempFile(parent, "gtnh-mig-", ".tmp");
            try {
                return pack(srcRoot, items, zipTarget, instanceLabel, resolvedPackVersion, cleanedNote, overwrite, progress, tmpZip);
            } finally {
                Files.deleteIfExists(tmpZip);
            }
        }
    }

    private static MigrationItem.Report pack(Path srcRoot, List<MigrationItem> items, Path zipTarget,
            String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationItem.ProgressListener progress, Path tmpZip) throws IOException {
        Set<MigrationItem.Category> chosen = selection(items);
        Set<String> personal = new HashSet<>();

        Set<String> relFiles = new LinkedHashSet<>();
        List<Map<String, Object>> manifestItems = new ArrayList<>();
        int itemsProcessed = 0;

        try (DataSource.DirDataSource src = new DataSource.DirDataSource(srcRoot, instanceLabel, srcRoot.toString())) {
            for (MigrationItem item : items) {
                if (!item.selected) continue;
                itemsProcessed++;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("category", item.category.name());
                m.put("key", item.sourceKey);
                m.put("summary", item.detailSummary);
                manifestItems.add(m);

                if (item.world != null) {
                    item.world.verify(src);
                    relFiles.addAll(item.world.payload());
                } else relFiles.addAll(item.files);
                if (item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER) {
                    personal.addAll(item.files);
                }
            }

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("formatVersion", 1);
            manifest.put("modVersion", BuildVersion.VALUE);
            Map<String, String> hashes = new LinkedHashMap<>();
            manifest.put("sha256", hashes);
            manifest.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()));
            manifest.put("sourceInstance", instanceLabel != null ? instanceLabel : "");
            if (modpackVersion != null && !modpackVersion.isEmpty()) manifest.put("modpackVersion", modpackVersion);
            if (note != null && !note.isEmpty()) manifest.put("note", note);
            manifest.put("items", manifestItems);

            int count = 0;
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tmpZip), StandardCharsets.UTF_8)) {
                DigestOutputStream payload = new DigestOutputStream(zos, UpdateVersion.sha256Digest());
                byte[] buffer = new byte[65536];
                for (String rel : relFiles) {
                    count++;
                    if (count == 1 || count % 40 == 0 || count == relFiles.size()) {
                        notifyProgress(progress, L10n.tr("gtnhclienttweaks.migration.progress.pack", count, relFiles.size()),
                            count - 1, relFiles.size());
                    }
                    ZipEntry entry = new ZipEntry(rel);
                    long modified = src.lastModified(rel);
                    if (modified > 0) entry.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(modified));
                    zos.putNextEntry(entry);
                    if (rel.equals("servers.dat")) {
                        payload.write(MigrationPolicy.servers(src, items));
                    } else if (personal.contains(rel)) {
                        payload.write(PersonalSettings.filter(rel, src.readFile(rel), chosen));
                    } else {
                        src.transfer(rel, payload, buffer, progress);
                    }
                    zos.closeEntry();
                    hashes.put(rel, UpdateVersion.toHex(payload.getMessageDigest().digest()));
                }
                if (count > 0) notifyProgress(progress,
                    L10n.tr("gtnhclienttweaks.migration.progress.pack", count, count), count, count);
                byte[] metadata = (MiniJson.toJson(manifest, false) + "\n").getBytes(StandardCharsets.UTF_8);
                if (metadata.length > DataSource.ZipDataSource.MAX_MANIFEST) throw DataSource.ZipDataSource.invalid();
                zos.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
                zos.write(metadata);
                zos.closeEntry();
            }
            try (DataSource.ZipDataSource validated = new DataSource.ZipDataSource(tmpZip)) {
                validated.verifyContents(progress);
            }
            for (MigrationItem item : items) if (item.selected && item.world != null) item.world.verify(src);
            if (overwrite) Files.move(tmpZip, zipTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(tmpZip, zipTarget);
            return new MigrationItem.Report(
                itemsProcessed, count, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                null, zipTarget, Collections.<String>emptyList()
            );
        }
    }

    private static Set<String> collectTargetWaypointKeys(Path waypointsDir) {
        Set<String> keys = new HashSet<>();
        if (!Files.isDirectory(waypointsDir)) return keys;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(waypointsDir, "*.json")) {
            for (Path p : ds) {
                try {
                    keys.add(DataMergers.waypointDedupKey(Files.readAllBytes(p), p.getFileName().toString()));
                } catch (IOException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
        return keys;
    }

    private static Path uniqueSibling(MigrationBackup backup, Path dir, String fileName) {
        Path p = dir.resolve(fileName);
        if (!Files.exists(p) && !backup.reserved(p)) return p;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 2; i < 10000; i++) {
            Path cand = dir.resolve(stem + "_" + i + ext);
            if (!Files.exists(cand) && !backup.reserved(cand)) return cand;
        }
        return dir.resolve(stem + "_" + System.currentTimeMillis() + ext);
    }

    private static boolean isSamePathSafe(Path a, Path b) {
        if (a == null || b == null) return false;
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        }
    }

    private static long sizeSafe(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0L;
        }
    }

    private static long lastModifiedSafe(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static void notifyProgress(MigrationItem.ProgressListener progress, String message) {
        if (progress != null) progress.onProgress(message);
    }

    private static void notifyProgress(MigrationItem.ProgressListener progress, String message, int current, int total) {
        if (progress != null) progress.onProgress(message, current, total);
    }
}
