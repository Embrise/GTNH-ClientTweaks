package gtnhclienttweaks.migration;

import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.merge.*;
import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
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
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Discovers launcher instances and migration archives, scans migratable client data,
 * and performs per-file import with backup and selective ZIP export.
 */
public final class MigrationEngine {
    public static final int MAX_EXPORT_NAME_LENGTH = 180;
    private static final Pattern WIN_RESERVED_NAME = Pattern.compile(
        "(?i)^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?$");

    private MigrationEngine() {}

    public static List<DiscoveredSource> discoverSources(Path currentGameDir) {
        return discoverSources(currentGameDir, true, true, null);
    }

    public static List<DiscoveredSource> discoverSources(
        Path currentGameDir,
        boolean includeInstances,
        boolean includeZips,
        MigrationItem.ProgressListener progress
    ) {
        Path current = currentGameDir.toAbsolutePath().normalize();
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        List<DiscoveredSource> result = new ArrayList<>();
        Set<Path> exportDirs = new LinkedHashSet<>();
        if (includeInstances) {
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingInstances"));
            result.addAll(InstanceDiscovery.find(current, null).sources);
        }

        // Keep ZIP discovery scoped to the original current and sibling export directories.
        if (includeZips) {
            exportDirs.addAll(ClientTweaksPaths.packageRoots(current));
            if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                    for (Path candidate : ds) {
                        MigrationProgress.checkCancelled();
                        if (!Files.isDirectory(candidate) || isSamePathSafe(candidate, currentInstance)) continue;
                        Path mcDir = findInstanceMcDir(candidate);
                        if (mcDir != null) exportDirs.addAll(ClientTweaksPaths.packageRoots(mcDir));
                    }
                } catch (IOException ignored) {}
            }
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingZips"));
            List<DiscoveredSource> zips = new ArrayList<>();
            Set<Path> seenZips = new HashSet<>();
            for (Path exportDir : exportDirs) collectZips(exportDir, seenZips, zips);
            Collections.sort(zips, (a, b) -> Long.compare(zipTimestamp(b), zipTimestamp(a)));
            result.addAll(zips);
        }
        return result;
    }

    private static void collectZips(Path dir, Set<Path> seen, List<DiscoveredSource> out) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                MigrationProgress.checkCancelled();
                if (!Files.isRegularFile(p)) continue;
                String fn = p.getFileName().toString();
                if (!fn.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                Path norm = p.toAbsolutePath().normalize();
                if (seen.add(norm)) {
                    DataSource.ZipMeta meta = DataSource.peekZipMeta(norm);
                    out.add(new DiscoveredSource(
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
                        meta != null ? meta.customCfgCount : 0,
                        meta != null ? meta.fileCount : 0,
                        meta != null ? meta.worldNames : Collections.<String>emptyList()
                    ));
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static long zipTimestamp(DiscoveredSource source) {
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

    public static List<MigrationItem> scanSource(DataSource src, Path targetGameDir, String currentPlayerUuid) {
        return scanSource(src, targetGameDir, currentPlayerUuid, null);
    }

    public static List<MigrationItem> scanSource(
        DataSource src,
        Path targetGameDir,
        String currentPlayerUuid,
        MigrationItem.ProgressListener progress
    ) {
        return scanSource(src, targetGameDir, currentPlayerUuid, progress, new ScanCoverage());
    }

    public static List<MigrationItem> scanSource(DataSource src, Path targetGameDir, String currentPlayerUuid,
            MigrationItem.ProgressListener progress, ScanCoverage coverage) {
        List<MigrationItem> items = new ArrayList<>();
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanWorlds"));
        Set<String> vpServerDirs = new HashSet<>(src.listChildren("visualprospecting/server"));
        Set<String> saveNames = new HashSet<>();
        for (String name : src.listChildren("saves")) {
            MigrationProgress.checkCancelled();
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/" + name + "/level.dat")) {
                saveNames.add(name);
                WorldSave.scan(src, name, items, vpServerDirs);
            }
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanMp"));
        List<String> vpPlayers = src.listChildren("visualprospecting/client");
        for (String pUuid : vpPlayers) {
            MigrationProgress.checkCancelled();
            if (!src.exists("visualprospecting/client/" + pUuid) || src.listChildren("visualprospecting/client/" + pUuid).isEmpty()) {
                continue;
            }
            for (String worldDir : src.listChildren("visualprospecting/client/" + pUuid)) {
                MigrationProgress.checkCancelled();
                if (vpServerDirs.contains(worldDir) || matchesAnySave(worldDir, saveNames)) continue;
                MigrationItem item = buildVpItem(
                    MigrationItem.Category.VP_CLIENT, src,
                    "visualprospecting/client/" + pUuid + "/" + worldDir, worldDir, pUuid
                );
                if (item != null) items.add(item);
            }
        }

        for (String folder : src.listChildren("journeymap/data/mp")) {
            MigrationProgress.checkCancelled();
            MigrationItem item = buildJmItem(MigrationItem.Category.JM_MP, src, "journeymap/data/mp/" + folder, folder);
            if (item != null) items.add(item);
        }

        for (String folder : src.listChildren("TCNodeTracker")) {
            MigrationProgress.checkCancelled();
            if (saveNames.contains(folder) || folder.equals("sp_world")) continue;
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!src.exists(jsonRel)) continue;
            int count = 0;
            try { count = ThaumcraftNodes.countTcNodes(src.readFile(jsonRel)); } catch (IOException ignored) {}
            MigrationItem tcItem = new MigrationItem(MigrationItem.Category.TC_NODES,
                "TCNodeTracker/" + folder, folder, null, L10n.tr("gtnhclienttweaks.migration.item.tcNodes", count), count == 0);
            items.add(tcItem);
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanSettings"));
        for (String name : new String[]{"bookmarks.ini", "favorites.ini"}) {
            MigrationProgress.checkCancelled();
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
        PersonalSettings.scan(src, items, coverage);
        CustomConfigs.scan(src, items, coverage);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanExtras"));
        ExtraFiles.scan(src, items);
        ExtraFiles.scanPackOrder(src, items, targetGameDir);
        boolean hasCustomCfg = false;
        for (MigrationItem item : items) {
            if (item.category == MigrationItem.Category.CUSTOM_CFG) {
                hasCustomCfg = true;
                break;
            }
        }
        boolean exporting = src.isSameRoot(targetGameDir);
        String targetVersion = !hasCustomCfg ? ""
            : exporting ? src.modpackVersion() : SourceInfo.detectModpackVersion(targetGameDir, null);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanStats"));
        for (MigrationItem item : items) {
            MigrationProgress.checkCancelled();
            if (item.category == MigrationItem.Category.TC_NODES) item.files.add(item.sourceRelDir + "/nodes.json");
            if (item.category.personal()) item.importSummary = PersonalSettings.preview(src, item, targetGameDir);
            if (item.category == MigrationItem.Category.CUSTOM_CFG) {
                item.importSummary = CustomConfigs.preview(src, item, targetGameDir, targetVersion, exporting);
            }
            for (String path : item.files) {
                MigrationProgress.checkCancelled();
                long size = src.size(path);
                item.bytes += size;
                if (PersonalSettings.OPTIONS.equals(path)) item.optionsBytes = size;
                long mtime = src.lastModified(path);
                if (mtime > item.lastModified) item.lastModified = mtime;
            }
            if (item.world != null) item.lastModified = item.world.played;
        }
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanConflicts"));
        MigrationPolicy.prepare(src, items, targetGameDir, currentPlayerUuid);
        coverage.summarize(items, exporting);
        MigrationProgress.checkCancelled();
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
                    Prospecting.VpDimStats stats = Prospecting.inspectVpDim(src.readFile(relDir + "/" + fn));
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
        item.worldId = JourneyMap.extractJmWorldId(folder);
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

    public static MigrationReport executeImport(
        DataSource src,
        List<MigrationItem> items,
        Path targetGameDir,
        String currentPlayerUuid,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        Path targetRoot = targetGameDir.toAbsolutePath().normalize();
        if (src instanceof DataSource.ZipDataSource) {
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
            ((DataSource.ZipDataSource) src).verifyContents(progress);
        }
        MigrationPolicy.verify(src, items, targetRoot, currentPlayerUuid);
        WorldTargets.space(items, targetRoot);
        String backupSource = SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance());
        if (backupSource.isEmpty()) backupSource = src.displayName();
        try (MigrationBackup backup = new MigrationBackup(targetRoot, "import", backupSource)) {
            return new MigrationImport(src, items, targetRoot, progress, backup).run(selection(items));
        }
    }

    private static Set<MigrationItem.Category> selection(List<MigrationItem> items) {
        Set<MigrationItem.Category> chosen = java.util.EnumSet.noneOf(MigrationItem.Category.class);
        for (MigrationItem it : items) if (it.selected) chosen.add(it.category);
        return chosen;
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

    public static String defaultExportFileName(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        String instName = SourceInfo.readInstanceName(norm.getParent(), "GTNH");
        String safeName = instName.replaceAll("[^a-zA-Z0-9._-]+", "_");
        if (safeName.isEmpty()) safeName = "GTNH";
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        return "GTNH-Migration-" + safeName + "-" + stamp + ".zip";
    }

    public static Path defaultExportPath(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        return ClientTweaksPaths.packages(norm).resolve(defaultExportFileName(norm));
    }

    public static MigrationReport executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        return executeExport(sourceGameDir, items, outputZip, instanceLabel, false, progress);
    }

    public static MigrationReport executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        boolean overwrite,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        return executeExport(sourceGameDir, items, outputZip, instanceLabel, null, null, overwrite, progress);
    }

    public static MigrationReport executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        String modpackVersion,
        String note,
        boolean overwrite,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        return executeExport(sourceGameDir, items, outputZip, instanceLabel, modpackVersion, note, overwrite, progress, false);
    }

    public static MigrationReport executeExport(Path sourceGameDir, List<MigrationItem> items,
            Path outputZip, String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationItem.ProgressListener progress, boolean includeMods) throws IOException {
        Path srcRoot = sourceGameDir.toAbsolutePath().normalize();
        Path zipTarget = outputZip.toAbsolutePath().normalize();
        if (zipTarget.startsWith(srcRoot.resolve("saves"))) throw DataSource.ZipDataSource.invalid();
        WorldTargets.space(items, zipTarget.getParent());
        boolean managed = zipTarget.getParent().equals(ClientTweaksPaths.packages(srcRoot));
        if (managed) MigrationWork.managed(srcRoot, zipTarget.getParent());
        else Files.createDirectories(zipTarget.getParent());
        if (!overwrite && Files.exists(zipTarget)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.exportExists"));
        String resolvedPackVersion = (modpackVersion == null || modpackVersion.trim().isEmpty())
            ? SourceInfo.detectModpackVersion(srcRoot, null) : modpackVersion.trim();
        String cleanedNote = SourceInfo.normalizeNote(note);
        try (MigrationWork work = managed ? new MigrationWork(srcRoot) : null) {
            Path parent = managed ? work.dir : zipTarget.getParent();
            Path tmpZip = Files.createTempFile(parent, "gtnh-mig-", ".tmp");
            try {
                return pack(srcRoot, items, zipTarget, instanceLabel, resolvedPackVersion, cleanedNote, overwrite, progress, tmpZip, includeMods);
            } finally {
                Files.deleteIfExists(tmpZip);
            }
        }
    }

    private static MigrationReport pack(Path srcRoot, List<MigrationItem> items, Path zipTarget,
            String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationItem.ProgressListener progress, Path tmpZip, boolean includeMods) throws IOException {
        Set<MigrationItem.Category> chosen = selection(items);
        Set<String> personal = new HashSet<>();
        Map<String, MigrationItem> customCfg = new LinkedHashMap<>();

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
                m.put("summary", item.category == MigrationItem.Category.CUSTOM_CFG
                    ? L10n.tr("gtnhclienttweaks.migration.customCfg.summary", item.selectedRuleCount()) : item.detailSummary);
                manifestItems.add(m);

                if (item.world != null) {
                    WorldSave.verify(src, item.world);
                    relFiles.addAll(item.world.payload());
                } else relFiles.addAll(item.files);
                if (item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER) {
                    personal.addAll(item.files);
                } else if (item.category == MigrationItem.Category.CUSTOM_CFG) {
                    customCfg.put(item.sourceRelDir, item);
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
            if (includeMods) manifest.put("extraMods",
                gtnhclienttweaks.migration.pack.ModCheck.snapshot(srcRoot, modpackVersion, progress));

            int count = 0;
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tmpZip), StandardCharsets.UTF_8)) {
                DigestOutputStream payload = new DigestOutputStream(zos, Sha256.sha256Digest());
                byte[] buffer = new byte[65536];
                for (String rel : relFiles) {
                    count++;
                    if (count == 1 || count % 40 == 0 || count == relFiles.size()) {
                        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.pack", count, relFiles.size()),
                            count - 1, relFiles.size());
                    }
                    ZipEntry entry = new ZipEntry(rel);
                    long modified = src.lastModified(rel);
                    if (modified > 0) entry.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(modified));
                    zos.putNextEntry(entry);
                    if (rel.equals("servers.dat")) {
                        payload.write(MigrationPolicy.servers(src, items));
                    } else if (personal.contains(rel)) {
                        payload.write(PersonalSettings.filter(rel, src.readFile(rel), chosen, modpackVersion));
                    } else if (customCfg.containsKey(rel)) {
                        payload.write(CustomConfigs.filter(customCfg.get(rel), src.readFile(rel), modpackVersion));
                    } else {
                        src.transfer(rel, payload, buffer, progress);
                    }
                    zos.closeEntry();
                    hashes.put(rel, Sha256.toHex(payload.getMessageDigest().digest()));
                }
                if (count > 0) MigrationProgress.report(progress,
                    L10n.tr("gtnhclienttweaks.migration.progress.pack", count, count), count, count);
                byte[] metadata = (MiniJson.toJson(manifest, false) + "\n").getBytes(StandardCharsets.UTF_8);
                if (metadata.length > DataSource.ZipDataSource.MAX_MANIFEST) throw DataSource.ZipDataSource.invalid();
                zos.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
                zos.write(metadata);
                zos.closeEntry();
            }
            try (DataSource.ZipDataSource validated = new DataSource.ZipDataSource(tmpZip)) {
                validated.verifyContents(progress);
            }
            for (MigrationItem item : items) if (item.selected && item.world != null) WorldSave.verify(src, item.world);
            if (overwrite) Files.move(tmpZip, zipTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(tmpZip, zipTarget);
            return new MigrationReport(
                itemsProcessed, count, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                null, zipTarget, Collections.<String>emptyList()
            );
        }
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

}
