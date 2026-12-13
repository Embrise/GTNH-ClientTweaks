package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.MiniJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Discovers launcher instances and migration archives, scans migratable client data,
 * and performs atomic lossless import/merge and selective zip export.
 */
public final class MigrationEngine {
    public static final String EXPORTS_DIR_NAME = "gtnh-migration-exports";
    public static final String BACKUPS_DIR_NAME = "gtnh-migration-backups";
    public static final String MANIFEST_ENTRY = "gtnh-migration-manifest.json";
    private static final Pattern VP_WORLD_ID_PATTERN = Pattern.compile(
        "([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$"
    );

    private MigrationEngine() {}

    public static List<MigrationItem.DiscoveredSource> discoverSources(Path currentGameDir) {
        Path current = currentGameDir.toAbsolutePath().normalize();
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        List<MigrationItem.DiscoveredSource> result = new ArrayList<>();
        Set<Path> exportDirs = new LinkedHashSet<>();
        exportDirs.add(current.resolve(EXPORTS_DIR_NAME).normalize());

        if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
            List<MigrationItem.DiscoveredSource> instances = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                for (Path candidate : ds) {
                    if (!Files.isDirectory(candidate) || isSamePathSafe(candidate, currentInstance)) continue;
                    Path mcDir = findInstanceMcDir(candidate);
                    if (mcDir == null) continue;
                    exportDirs.add(mcDir.resolve(EXPORTS_DIR_NAME).normalize());
                    if (!DataSource.hasMigratableMarker(mcDir)) continue;
                    String instName = DataSource.readInstanceName(candidate, candidate.getFileName().toString());
                    instances.add(new MigrationItem.DiscoveredSource(mcDir, false, instName, candidate.getFileName().toString()));
                }
            } catch (IOException ignored) {
            }
            Collections.sort(instances, (a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
            result.addAll(instances);
        }

        List<MigrationItem.DiscoveredSource> zips = new ArrayList<>();
        Set<Path> seenZips = new HashSet<>();
        for (Path exportDir : exportDirs) collectZips(exportDir, false, seenZips, zips);
        if (instancesRoot != null) collectZips(instancesRoot, true, seenZips, zips);
        String home = System.getProperty("user.home");
        if (home != null && !home.isEmpty()) {
            collectZips(Paths.get(home, "Desktop"), true, seenZips, zips);
            collectZips(Paths.get(home, "Downloads"), true, seenZips, zips);
        }
        Collections.sort(zips, (a, b) -> Long.compare(lastModifiedSafe(b.path), lastModifiedSafe(a.path)));
        result.addAll(zips);
        return result;
    }

    private static void collectZips(Path dir, boolean prefixOnly, Set<Path> seen, List<MigrationItem.DiscoveredSource> out) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) continue;
                String fn = p.getFileName().toString();
                if (!fn.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                if (prefixOnly && !fn.startsWith("GTNH-Migration-")) continue;
                Path norm = p.toAbsolutePath().normalize();
                if (seen.add(norm)) {
                    out.add(new MigrationItem.DiscoveredSource(norm, true, fn, norm.getParent().toString()));
                }
            }
        } catch (IOException ignored) {
        }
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
        String normPlayerUuid = normalizeUuid(currentPlayerUuid);
        List<MigrationItem> items = new ArrayList<>();
        Set<String> vpServerDirs = new HashSet<>(src.listChildren("visualprospecting/server"));
        Set<String> saveNames = new HashSet<>();
        for (String name : src.listChildren("saves")) {
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/" + name + "/level.dat")) {
                saveNames.add(name);
            }
        }

        List<String> vpPlayers = src.listChildren("visualprospecting/client");
        for (String pUuid : vpPlayers) {
            if (!src.exists("visualprospecting/client/" + pUuid) || src.listChildren("visualprospecting/client/" + pUuid).isEmpty()) {
                continue;
            }
            String effUuid = pUuid;
            if (!normPlayerUuid.isEmpty() && vpPlayers.size() == 1 && !pUuid.equalsIgnoreCase(normPlayerUuid)
                && Files.isDirectory(targetGameDir.resolve("visualprospecting/client").resolve(normPlayerUuid))) {
                effUuid = normPlayerUuid;
            }
            List<String> existingTargets = listDirChildren(targetGameDir.resolve("visualprospecting/client").resolve(effUuid));
            for (String worldDir : src.listChildren("visualprospecting/client/" + pUuid)) {
                MigrationItem item = buildVpItem(
                    MigrationItem.Category.VP_CLIENT, src,
                    "visualprospecting/client/" + pUuid + "/" + worldDir, worldDir, pUuid, effUuid, existingTargets
                );
                if (item != null) {
                    item.singleplayerVp = vpServerDirs.contains(worldDir) || matchesAnySave(worldDir, saveNames);
                    items.add(item);
                }
            }
        }

        List<String> vpServerTargets = listDirChildren(targetGameDir.resolve("visualprospecting/server"));
        for (String worldDir : src.listChildren("visualprospecting/server")) {
            MigrationItem item = buildVpItem(
                MigrationItem.Category.VP_SERVER, src,
                "visualprospecting/server/" + worldDir, worldDir, null, null, vpServerTargets
            );
            if (item != null) items.add(item);
        }

        List<String> jmMpTargets = listDirChildren(targetGameDir.resolve("journeymap/data/mp"));
        for (String folder : src.listChildren("journeymap/data/mp")) {
            MigrationItem item = buildJmItem(MigrationItem.Category.JM_MP, src, "journeymap/data/mp/" + folder, folder, jmMpTargets);
            if (item != null) items.add(item);
        }

        List<String> jmSpTargets = listDirChildren(targetGameDir.resolve("journeymap/data/sp"));
        for (String folder : src.listChildren("journeymap/data/sp")) {
            MigrationItem item = buildJmItem(MigrationItem.Category.JM_SP, src, "journeymap/data/sp/" + folder, folder, jmSpTargets);
            if (item != null) items.add(item);
        }

        List<String> tcTargets = listDirChildren(targetGameDir.resolve("TCNodeTracker"));
        for (String folder : src.listChildren("TCNodeTracker")) {
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!src.exists(jsonRel)) continue;
            int count = 0;
            try { count = DataMergers.countTcNodes(src.readFile(jsonRel)); } catch (IOException ignored) {}
            TargetChoiceList targets = buildTargetChoices(folder, tcTargets, false);
            MigrationItem tcItem = new MigrationItem(
                MigrationItem.Category.TC_NODES, "TCNodeTracker/" + folder, folder, null, null,
                folder, count + "节点", count == 0, targets.ids, targets.labels, targets.defaultIndex, false
            );
            tcItem.dataScore = count;
            items.add(tcItem);
        }

        boolean hasBookmarks = src.exists("saves/NEI/global/bookmarks.ini");
        boolean hasFavorites = src.exists("saves/NEI/global/favorites.ini");
        if (hasBookmarks || hasFavorites) {
            List<String> parts = new ArrayList<>();
            int count = 0;
            if (hasBookmarks) {
                int c = countNonCommentLines(src, "saves/NEI/global/bookmarks.ini");
                count += c;
                parts.add("书签" + c + "条");
            }
            if (hasFavorites) {
                int c = countNonCommentLines(src, "saves/NEI/global/favorites.ini");
                count += c;
                parts.add("收藏" + c + "条");
            }
            items.add(new MigrationItem(
                MigrationItem.Category.NEI_GLOBAL, "saves/NEI/global", "global", null, null,
                "NEI 全局书签/收藏", String.join(" · ", parts), count == 0, null, null, 0, false
            ));
        }

        if (src.exists("servers.dat")) {
            int count = 0;
            try { count = DataMergers.countServers(src.readFile("servers.dat")); } catch (IOException ignored) {}
            items.add(new MigrationItem(
                MigrationItem.Category.SERVERS_DAT, "servers.dat", "servers.dat", null, null,
                "服务器列表 (servers.dat)", count + "个服务器", count == 0, null, null, 0, false
            ));
        }

        PersonalSettings.scan(src, items);
        ExtraFiles.scan(src, items);
        for (MigrationItem item : items) {
            switch (item.category) {
                case VP_CLIENT:
                case VP_SERVER:
                    for (String fn : src.listChildren(item.sourceRelDir)) {
                        if (fn.startsWith("DIM") && fn.endsWith(".dat")) item.files.add(item.sourceRelDir + "/" + fn);
                    }
                    break;
                case JM_MP:
                case JM_SP:
                    if (item.files.isEmpty()) item.files.addAll(src.listFilesRecursive(item.sourceRelDir));
                    break;
                case TC_NODES:
                    if (src.exists(item.sourceRelDir + "/nodes.json")) item.files.add(item.sourceRelDir + "/nodes.json");
                    break;
                case NEI_GLOBAL:
                    if (src.exists("saves/NEI/global/bookmarks.ini")) item.files.add("saves/NEI/global/bookmarks.ini");
                    if (src.exists("saves/NEI/global/favorites.ini")) item.files.add("saves/NEI/global/favorites.ini");
                    break;
                case SERVERS_DAT:
                    if (src.exists("servers.dat")) item.files.add("servers.dat");
                    break;
            }
            if (item.category.personal()) item.importSummary = PersonalSettings.preview(src, item, targetGameDir);
            for (String path : item.files) item.bytes += src.size(path);
        }
        Collections.sort(items, (a, b) -> {
            if (a.empty != b.empty) return a.empty ? 1 : -1;
            int catCmp = Integer.compare(a.category.ordinal(), b.category.ordinal());
            return catCmp != 0 ? catCmp : a.displayName.compareToIgnoreCase(b.displayName);
        });
        return items;
    }

    private static MigrationItem buildVpItem(
        MigrationItem.Category cat, DataSource src, String relDir, String worldDir,
        String playerUuid, String effUuid, List<String> existingTargets
    ) {
        int dimCount = 0, veins = 0, fluids = 0;
        for (String fn : src.listChildren(relDir)) {
            if (fn.startsWith("DIM") && fn.endsWith(".dat")) {
                dimCount++;
                try {
                    DataMergers.VpDimStats stats = DataMergers.inspectVpDim(src.readFile(relDir + "/" + fn));
                    veins += stats.oreVeins;
                    fluids += stats.undergroundFluids;
                } catch (IOException ignored) {
                }
            }
        }
        if (dimCount == 0) return null;
        TargetChoiceList targets = buildTargetChoices(worldDir, existingTargets, false);
        MigrationItem item = new MigrationItem(
            cat, relDir, worldDir, playerUuid, effUuid, worldDir,
            dimCount + "维度 · " + veins + "矿脉 · " + fluids + "流体",
            veins == 0 && fluids == 0, targets.ids, targets.labels, targets.defaultIndex, false
        );
        item.dataScore = veins + fluids * 5;
        item.worldId = extractVpWorldId(worldDir);
        return item;
    }

    private static String extractVpWorldId(String worldDir) {
        if (worldDir == null) return null;
        Matcher m = VP_WORLD_ID_PATTERN.matcher(worldDir);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    private static boolean matchesAnySave(String worldDir, Set<String> saveNames) {
        if (worldDir == null || saveNames.isEmpty()) return false;
        for (String save : saveNames) {
            if (worldDir.equals(save) || worldDir.startsWith(save + "_")) return true;
        }
        return false;
    }

    private static MigrationItem buildJmItem(
        MigrationItem.Category cat, DataSource src, String relDir, String folder, List<String> existingTargets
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
        TargetChoiceList targets = buildTargetChoices(folder, existingTargets, cat == MigrationItem.Category.JM_MP);
        MigrationItem item = new MigrationItem(
            cat, relDir, folder, null, null, folder,
            dims.size() + " 个维度 · " + waypoints + " 个路标 · " + tiles + " 张地图",
            tiles == 0 && waypoints == 0, targets.ids, targets.labels, targets.defaultIndex, targets.autoMatched
        );
        item.files.addAll(files);
        item.dataScore = tiles + waypoints * 20;
        item.worldId = cat == MigrationItem.Category.JM_MP ? DataMergers.extractJmWorldId(folder) : null;
        return item;
    }

    private static final class TargetChoiceList {
        final List<String> ids = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        int defaultIndex = 0;
        boolean autoMatched = false;
    }

    private static TargetChoiceList buildTargetChoices(String sourceKey, List<String> existingTargets, boolean matchJmWorldId) {
        TargetChoiceList out = new TargetChoiceList();
        boolean exactExists = existingTargets.contains(sourceKey);
        out.ids.add(sourceKey);
        out.labels.add(exactExists ? "同名: " + sourceKey : "原名: " + sourceKey);

        String srcWorldId = matchJmWorldId ? DataMergers.extractJmWorldId(sourceKey) : null;
        for (String t : existingTargets) {
            if (t.equals(sourceKey)) continue;
            String tWorldId = srcWorldId != null ? DataMergers.extractJmWorldId(t) : null;
            boolean idMatch = srcWorldId != null && srcWorldId.equals(tWorldId);
            out.ids.add(t);
            out.labels.add((idMatch ? "自动: " : "合并到: ") + t);
            if (!exactExists && idMatch && !out.autoMatched) {
                out.defaultIndex = out.ids.size() - 1;
                out.autoMatched = true;
            }
        }
        return out;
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
        MigrationBackup backup = new MigrationBackup(targetRoot);
        Set<MigrationItem.Category> chosen = selection(items);
        Set<String> processed = new HashSet<>();
        List<String> warnings = new ArrayList<>();

        int itemsProcessed = 0, filesWritten = 0;
        int addedVeins = 0, addedFluids = 0, addedWaypoints = 0, mergedTiles = 0;
        int addedNodes = 0, addedNeiLines = 0, addedServers = 0;

        for (MigrationItem item : items) {
            if (!item.selected) continue;
            itemsProcessed++;
            if (item.category.personal()) {
                notifyProgress(progress, "正在导入" + item.category.tag);
                for (String path : item.files) {
                    if (!processed.add(path)) continue;
                    Path file = targetRoot.resolve(path);
                    byte[] before = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
                    byte[] after = PersonalSettings.merge(path, src.readFile(path), before, chosen, warnings);
                    if (after != null && !java.util.Arrays.equals(before, after)) {
                        backup.write(file, after);
                        filesWritten++;
                    }
                }
                continue;
            }
            if (item.category.extra()) {
                filesWritten += ExtraFiles.copy(item, src, targetRoot, backup, warnings, progress);
                continue;
            }
            String targetKey = item.selectedTargetId();

            switch (item.category) {
                case VP_CLIENT:
                case VP_SERVER: {
                    Path dstDir = item.category == MigrationItem.Category.VP_CLIENT
                        ? targetRoot.resolve("visualprospecting/client").resolve(item.effectivePlayerUuid).resolve(targetKey)
                        : targetRoot.resolve("visualprospecting/server").resolve(targetKey);
                    for (String fn : src.listChildren(item.sourceRelDir)) {
                        if (!fn.startsWith("DIM") || !fn.endsWith(".dat")) continue;
                        notifyProgress(progress, "正在合并 " + item.category.tag + " " + fn + "...");
                        Path dstFile = dstDir.resolve(fn);
                        byte[] dstBytes = Files.isRegularFile(dstFile) ? Files.readAllBytes(dstFile) : null;
                        DataMergers.MergeResult res = DataMergers.mergeVpDim(src.readFile(item.sourceRelDir + "/" + fn), dstBytes);
                        if (res.warning != null) warnings.add(item.displayName + "/" + fn + ": " + res.warning);
                        if (res.changed) {
                            backup.write(dstFile, res.data);
                            filesWritten++;
                        }
                        addedVeins += res.addedCount;
                        addedFluids += res.secondaryAddedCount;
                    }
                    break;
                }
                case JM_MP:
                case JM_SP: {
                    Path dstDir = targetRoot.resolve(item.category == MigrationItem.Category.JM_MP ? "journeymap/data/mp" : "journeymap/data/sp")
                        .resolve(targetKey);
                    Set<String> existingWaypointKeys = collectTargetWaypointKeys(dstDir.resolve("waypoints"));
                    List<String> srcFiles = src.listFilesRecursive(item.sourceRelDir);
                    String prefix = item.sourceRelDir + "/";
                    int idx = 0;
                    for (String f : srcFiles) {
                        idx++;
                        if (!f.startsWith(prefix)) continue;
                        String sub = f.substring(prefix.length());
                        if (idx == 1 || idx % 40 == 0 || idx == srcFiles.size()) {
                            notifyProgress(progress, "正在迁移 " + item.category.tag + " (" + idx + "/" + srcFiles.size() + ")...");
                        }
                        byte[] srcBytes = src.readFile(f);
                        if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                            String wpFileName = sub.substring("waypoints/".length());
                            if (existingWaypointKeys.add(DataMergers.waypointDedupKey(srcBytes, wpFileName))) {
                                backup.write(uniqueSibling(dstDir.resolve("waypoints"), wpFileName), srcBytes);
                                filesWritten++;
                                addedWaypoints++;
                            }
                        } else if (sub.endsWith(".png")) {
                            Path dstFile = dstDir.resolve(sub);
                            if (!Files.exists(dstFile)) {
                                backup.write(dstFile, srcBytes);
                                filesWritten++;
                                mergedTiles++;
                            } else {
                                byte[] merged = DataMergers.mergeJmTilePng(srcBytes, Files.readAllBytes(dstFile));
                                if (merged != null) {
                                    backup.write(dstFile, merged);
                                    filesWritten++;
                                    mergedTiles++;
                                }
                            }
                        } else {
                            Path dstFile = dstDir.resolve(sub);
                            if (!Files.exists(dstFile)) {
                                backup.write(dstFile, srcBytes);
                                filesWritten++;
                            }
                        }
                    }
                    break;
                }
                case TC_NODES: {
                    notifyProgress(progress, "正在合并灵气节点 " + item.displayName + "...");
                    Path dstFile = targetRoot.resolve("TCNodeTracker").resolve(targetKey).resolve("nodes.json");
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
                    notifyProgress(progress, "正在合并 NEI 全局书签与收藏...");
                    for (boolean isBookmarks : new boolean[]{true, false}) {
                        String rel = isBookmarks ? "saves/NEI/global/bookmarks.ini" : "saves/NEI/global/favorites.ini";
                        if (!src.exists(rel)) continue;
                        Path dst = targetRoot.resolve(rel);
                        byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                        DataMergers.MergeResult res = isBookmarks
                            ? DataMergers.mergeNeiBookmarks(src.readFile(rel), dstBytes)
                            : DataMergers.mergeNeiFavorites(src.readFile(rel), dstBytes);
                        if (res.changed) {
                            backup.write(dst, res.data);
                            filesWritten++;
                        }
                        addedNeiLines += res.addedCount;
                    }
                    break;
                }
                case SERVERS_DAT: {
                    notifyProgress(progress, "正在合并服务器列表...");
                    Path dst = targetRoot.resolve("servers.dat");
                    byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                    DataMergers.MergeResult res = DataMergers.mergeServersDat(src.readFile("servers.dat"), dstBytes);
                    if (res.changed) {
                        backup.write(dst, res.data);
                        filesWritten++;
                    }
                    addedServers += res.addedCount;
                    break;
                }
            }
        }

        return new MigrationItem.Report(
            itemsProcessed, filesWritten, addedVeins, addedFluids,
            addedWaypoints, mergedTiles, addedNodes, addedNeiLines, addedServers,
            backup.dir, null, warnings
        );
    }

    private static Set<MigrationItem.Category> selection(List<MigrationItem> items) {
        Set<MigrationItem.Category> chosen = java.util.EnumSet.noneOf(MigrationItem.Category.class);
        for (MigrationItem it : items) if (it.selected) chosen.add(it.category);
        return chosen;
    }

    public static Path defaultExportPath(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        String instName = DataSource.readInstanceName(norm.getParent(), "GTNH");
        String safeName = instName.replaceAll("[^a-zA-Z0-9._-]+", "_");
        if (safeName.isEmpty()) safeName = "GTNH";
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date());
        return norm.resolve(EXPORTS_DIR_NAME).resolve("GTNH-Migration-" + safeName + "-" + stamp + ".zip");
    }

    public static MigrationItem.Report executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        Path srcRoot = sourceGameDir.toAbsolutePath().normalize();
        Path zipTarget = outputZip.toAbsolutePath().normalize();
        Files.createDirectories(zipTarget.getParent());
        if (Files.exists(zipTarget)) throw new IOException("目标 ZIP 已存在，请换一个文件名");
        Path tmpZip = Files.createTempFile(zipTarget.getParent(), "gtnh-mig-", ".tmp");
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

                relFiles.addAll(item.files);
                if (item.category.personal()) personal.addAll(item.files);
            }

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("formatVersion", 1);
            manifest.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()));
            manifest.put("sourceInstance", instanceLabel != null ? instanceLabel : "");
            manifest.put("items", manifestItems);

            int count = 0;
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tmpZip), StandardCharsets.UTF_8)) {
                zos.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
                zos.write((MiniJson.toJson(manifest, true) + "\n").getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();

                for (String rel : relFiles) {
                    count++;
                    if (count == 1 || count % 40 == 0 || count == relFiles.size()) {
                        notifyProgress(progress, "正在打包 (" + count + "/" + relFiles.size() + ")...");
                    }
                    zos.putNextEntry(new ZipEntry(rel));
                    if (personal.contains(rel)) {
                        zos.write(PersonalSettings.filter(rel, src.readFile(rel), chosen));
                    } else {
                        Files.copy(srcRoot.resolve(rel), zos);
                    }
                    zos.closeEntry();
                }
            }
            Files.move(tmpZip, zipTarget);
            return new MigrationItem.Report(
                itemsProcessed, count, 0, 0, 0, 0, 0, 0, 0,
                null, zipTarget, Collections.<String>emptyList()
            );
        } finally {
            Files.deleteIfExists(tmpZip);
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

    private static Path uniqueSibling(Path dir, String fileName) {
        Path p = dir.resolve(fileName);
        if (!Files.exists(p)) return p;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 2; i < 10000; i++) {
            Path cand = dir.resolve(stem + "_" + i + ext);
            if (!Files.exists(cand)) return cand;
        }
        return dir.resolve(stem + "_" + System.currentTimeMillis() + ext);
    }

    private static List<String> listDirChildren(Path dir) {
        if (!Files.isDirectory(dir)) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) if (Files.isDirectory(p)) out.add(p.getFileName().toString());
        } catch (IOException ignored) {
        }
        Collections.sort(out);
        return out;
    }

    private static boolean isSamePathSafe(Path a, Path b) {
        if (a == null || b == null) return false;
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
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
}
