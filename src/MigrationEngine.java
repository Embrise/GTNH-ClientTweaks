package gtnhclienttweaks;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Discovers launcher instances and migration archives, scans migratable client data,
 * and performs atomic lossless import/merge and selective zip export.
 */
public final class MigrationEngine {
    public static final String EXPORTS_DIR_NAME = "gtnh-migration-exports";
    public static final String BACKUPS_DIR_NAME = "gtnh-migration-backups";
    public static final String MANIFEST_ENTRY = "gtnh-migration-manifest.json";

    private MigrationEngine() {}

    public enum Category {
        VP_CLIENT("VP联机", 0x55FFFF),
        VP_SERVER("VP单人", 0x55FF55),
        JM_MP("JM联机", 0xFFAA00),
        JM_SP("JM单人", 0xFFFF55),
        TC_NODES("TC节点", 0xDD77FF),
        NEI_GLOBAL("NEI", 0xFF77AA),
        SERVERS_DAT("服务器", 0xAAAAAA);

        public final String tag;
        public final int color;

        Category(String tag, int color) {
            this.tag = tag;
            this.color = color;
        }
    }

    public interface ProgressListener {
        void onProgress(String message);
    }

    public interface DataSource extends Closeable {
        String displayName();
        String subtitle();
        boolean exists(String relPath);
        List<String> listChildren(String relDir);
        List<String> listFilesRecursive(String relDir);
        byte[] readFile(String relPath) throws IOException;
    }

    public static final class DiscoveredSource {
        public final Path path;
        public final boolean isZip;
        public final String displayName;
        public final String subtitle;

        public DiscoveredSource(Path path, boolean isZip, String displayName, String subtitle) {
            this.path = path;
            this.isZip = isZip;
            this.displayName = displayName;
            this.subtitle = subtitle;
        }
    }

    public static final class MigrationItem {
        public final Category category;
        public final String sourceRelDir;
        public final String sourceKey;
        public final String playerUuid;
        public final String effectivePlayerUuid;
        public final String displayName;
        public final String detailSummary;
        public final boolean empty;
        public boolean selected;
        public final List<String> targetIds;
        public final List<String> targetLabels;
        public int targetIndex;
        public final boolean autoMatched;

        public MigrationItem(
            Category category,
            String sourceRelDir,
            String sourceKey,
            String playerUuid,
            String effectivePlayerUuid,
            String displayName,
            String detailSummary,
            boolean empty,
            List<String> targetIds,
            List<String> targetLabels,
            int defaultTargetIndex,
            boolean autoMatched
        ) {
            this.category = category;
            this.sourceRelDir = sourceRelDir;
            this.sourceKey = sourceKey;
            this.playerUuid = playerUuid;
            this.effectivePlayerUuid = effectivePlayerUuid;
            this.displayName = displayName;
            this.detailSummary = detailSummary;
            this.empty = empty;
            this.selected = !empty;
            this.targetIds = targetIds;
            this.targetLabels = targetLabels;
            this.targetIndex = defaultTargetIndex;
            this.autoMatched = autoMatched;
        }

        public boolean hasTargetMapping() {
            return targetIds != null && targetIds.size() > 1;
        }

        public String selectedTargetId() {
            if (targetIds == null || targetIds.isEmpty()) return sourceKey;
            return targetIds.get(targetIndex);
        }

        public String selectedTargetLabel() {
            if (targetLabels == null || targetLabels.isEmpty()) return "";
            return targetLabels.get(targetIndex);
        }

        public void cycleTarget() {
            if (targetIds != null && targetIds.size() > 1) {
                targetIndex = (targetIndex + 1) % targetIds.size();
            }
        }
    }

    public static final class MigrationReport {
        public final int itemsProcessed;
        public final int filesWritten;
        public final int addedVeins;
        public final int addedFluids;
        public final int addedWaypoints;
        public final int mergedTiles;
        public final int addedNodes;
        public final int addedNeiLines;
        public final int addedServers;
        public final Path backupDir;
        public final Path outputZip;
        public final List<String> warnings;

        public MigrationReport(
            int itemsProcessed,
            int filesWritten,
            int addedVeins,
            int addedFluids,
            int addedWaypoints,
            int mergedTiles,
            int addedNodes,
            int addedNeiLines,
            int addedServers,
            Path backupDir,
            Path outputZip,
            List<String> warnings
        ) {
            this.itemsProcessed = itemsProcessed;
            this.filesWritten = filesWritten;
            this.addedVeins = addedVeins;
            this.addedFluids = addedFluids;
            this.addedWaypoints = addedWaypoints;
            this.mergedTiles = mergedTiles;
            this.addedNodes = addedNodes;
            this.addedNeiLines = addedNeiLines;
            this.addedServers = addedServers;
            this.backupDir = backupDir;
            this.outputZip = outputZip;
            this.warnings = warnings;
        }

        public String toSummaryText() {
            if (outputZip != null) {
                return "导出完成: " + outputZip.getFileName() + " (" + filesWritten + " 个文件)";
            }
            List<String> parts = new ArrayList<>();
            if (addedVeins > 0) parts.add("+" + addedVeins + "矿脉");
            if (addedFluids > 0) parts.add("+" + addedFluids + "流体");
            if (addedWaypoints > 0) parts.add("+" + addedWaypoints + "路标");
            if (mergedTiles > 0) parts.add("+" + mergedTiles + "地图瓦片");
            if (addedNodes > 0) parts.add("+" + addedNodes + "灵气节点");
            if (addedNeiLines > 0) parts.add("+" + addedNeiLines + "NEI条");
            if (addedServers > 0) parts.add("+" + addedServers + "服务器");
            String delta = parts.isEmpty() ? "目标已包含全部数据 (无新增写入)" : String.join(" · ", parts);
            String backupNote = backupDir != null ? " | 已备份至 " + backupDir.getFileName() : "";
            String warnNote = warnings.isEmpty() ? "" : " | " + warnings.size() + "条警告";
            return "导入完成 (" + filesWritten + "文件): " + delta + backupNote + warnNote;
        }
    }

    public static final class DirDataSource implements DataSource {
        public final Path root;
        private final String name;
        private final String sub;

        public DirDataSource(Path mcDir, String displayName, String subtitle) {
            this.root = mcDir.toAbsolutePath().normalize();
            this.name = displayName;
            this.sub = subtitle;
        }

        public String displayName() { return name; }
        public String subtitle() { return sub; }

        private Path resolveSafe(String relPath) {
            String clean = normalizeRel(relPath);
            Path resolved = clean.isEmpty() ? root : root.resolve(clean).normalize();
            if (!resolved.startsWith(root)) {
                throw new IllegalArgumentException("Path escapes source root: " + relPath);
            }
            return resolved;
        }

        public boolean exists(String relPath) {
            return Files.exists(resolveSafe(relPath));
        }

        public List<String> listChildren(String relDir) {
            Path dir = resolveSafe(relDir);
            if (!Files.isDirectory(dir)) return Collections.emptyList();
            List<String> out = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    out.add(p.getFileName().toString());
                }
            } catch (IOException ignored) {
            }
            Collections.sort(out);
            return out;
        }

        public List<String> listFilesRecursive(String relDir) {
            Path dir = resolveSafe(relDir);
            if (!Files.isDirectory(dir)) return Collections.emptyList();
            final List<String> out = new ArrayList<>();
            try {
                Files.walk(dir).forEach(p -> {
                    if (Files.isRegularFile(p)) {
                        out.add(root.relativize(p).toString().replace('\\', '/'));
                    }
                });
            } catch (IOException ignored) {
            }
            Collections.sort(out);
            return out;
        }

        public byte[] readFile(String relPath) throws IOException {
            return Files.readAllBytes(resolveSafe(relPath));
        }

        public void close() {}
    }

    public static final class ZipDataSource implements DataSource {
        public final Path zipPath;
        private final ZipFile zip;
        private final Map<String, ZipEntry> entries = new LinkedHashMap<>();
        private String name;
        private String sub;

        public ZipDataSource(Path zipPath) throws IOException {
            this.zipPath = zipPath.toAbsolutePath().normalize();
            this.zip = new ZipFile(this.zipPath.toFile(), StandardCharsets.UTF_8);
            this.name = this.zipPath.getFileName().toString();
            this.sub = this.zipPath.toString();

            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String normalized = validateZipPath(e.getName());
                if (!e.isDirectory() && !normalized.isEmpty()) {
                    entries.put(normalized, e);
                }
            }
            ZipEntry manifest = entries.get(MANIFEST_ENTRY);
            if (manifest != null) {
                try {
                    String text = new String(readEntry(manifest), StandardCharsets.UTF_8);
                    Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(text));
                    if (obj != null) {
                        String src = MiniJson.asString(obj.get("sourceInstance"), null);
                        String at = MiniJson.asString(obj.get("exportedAt"), null);
                        if (src != null && !src.isEmpty()) {
                            this.name = src + " (" + this.zipPath.getFileName() + ")";
                        }
                        if (at != null && !at.isEmpty()) {
                            this.sub = "导出时间: " + at;
                        }
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }

        public String displayName() { return name; }
        public String subtitle() { return sub; }

        public boolean exists(String relPath) {
            String p = normalizeRel(relPath);
            if (entries.containsKey(p)) return true;
            String prefix = p + "/";
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix)) return true;
            }
            return false;
        }

        public List<String> listChildren(String relDir) {
            String prefix = normalizeRel(relDir);
            if (!prefix.isEmpty()) prefix += "/";
            Set<String> children = new LinkedHashSet<>();
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix)) {
                    String rest = k.substring(prefix.length());
                    int slash = rest.indexOf('/');
                    children.add(slash >= 0 ? rest.substring(0, slash) : rest);
                }
            }
            List<String> out = new ArrayList<>(children);
            Collections.sort(out);
            return out;
        }

        public List<String> listFilesRecursive(String relDir) {
            String prefix = normalizeRel(relDir);
            if (!prefix.isEmpty()) prefix += "/";
            List<String> out = new ArrayList<>();
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix)) out.add(k);
            }
            Collections.sort(out);
            return out;
        }

        public byte[] readFile(String relPath) throws IOException {
            ZipEntry e = entries.get(normalizeRel(relPath));
            if (e == null) throw new IOException("Missing zip entry: " + relPath);
            return readEntry(e);
        }

        private byte[] readEntry(ZipEntry e) throws IOException {
            try (InputStream in = zip.getInputStream(e)) {
                return readAllBytes(in);
            }
        }

        public void close() throws IOException {
            zip.close();
        }
    }

    static String validateZipPath(String rawName) throws IOException {
        if (rawName == null) throw new IOException("Null zip entry name");
        String s = rawName.replace('\\', '/');
        if (s.startsWith("/") || (s.length() >= 2 && s.charAt(1) == ':')) {
            throw new IOException("Unsafe absolute zip entry: " + rawName);
        }
        String[] parts = s.split("/");
        List<String> clean = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) {
                throw new IOException("Unsafe zip path traversal: " + rawName);
            }
            clean.add(part);
        }
        return String.join("/", clean);
    }

    public static DataSource openSource(Path rawInput) throws IOException {
        Path resolved = resolveSourcePath(rawInput);
        if (Files.isRegularFile(resolved) && resolved.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            return new ZipDataSource(resolved);
        }
        if (Files.isDirectory(resolved)) {
            Path parent = resolved.getParent();
            String label = readInstanceName(parent, resolved.getFileName().toString());
            return new DirDataSource(resolved, label, resolved.toString());
        }
        throw new IOException("找不到有效的实例目录或 .zip 迁移包: " + rawInput);
    }

    public static Path resolveSourcePath(Path rawInput) {
        if (rawInput == null) throw new IllegalArgumentException("路径不能为空");
        Path p = rawInput.toAbsolutePath().normalize();
        if (Files.isRegularFile(p)) return p;
        if (!Files.isDirectory(p)) return p;
        if (hasMigratableMarker(p)) return p;
        Path dotMc = p.resolve(".minecraft");
        if (Files.isDirectory(dotMc)) return dotMc;
        Path mc = p.resolve("minecraft");
        if (Files.isDirectory(mc)) return mc;
        return p;
    }

    private static boolean hasMigratableMarker(Path dir) {
        return Files.isDirectory(dir.resolve("visualprospecting"))
            || Files.isDirectory(dir.resolve("journeymap/data"))
            || Files.isDirectory(dir.resolve("TCNodeTracker"))
            || Files.isDirectory(dir.resolve("saves/NEI/global"))
            || Files.isRegularFile(dir.resolve("servers.dat"));
    }

    public static List<DiscoveredSource> discoverSources(Path currentGameDir) {
        Path current = currentGameDir.toAbsolutePath().normalize();
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        List<DiscoveredSource> result = new ArrayList<>();
        Set<Path> exportDirs = new LinkedHashSet<>();
        exportDirs.add(current.resolve(EXPORTS_DIR_NAME).normalize());

        if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
            List<DiscoveredSource> instances = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                for (Path candidate : ds) {
                    if (!Files.isDirectory(candidate)) continue;
                    if (isSamePathSafe(candidate, currentInstance)) continue;
                    Path mcDir = findInstanceMcDir(candidate);
                    if (mcDir == null) continue;
                    exportDirs.add(mcDir.resolve(EXPORTS_DIR_NAME).normalize());
                    if (!hasMigratableMarker(mcDir)) continue;
                    String instName = readInstanceName(candidate, candidate.getFileName().toString());
                    instances.add(new DiscoveredSource(mcDir, false, instName, candidate.getFileName().toString()));
                }
            } catch (IOException ignored) {
            }
            Collections.sort(instances, (a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
            result.addAll(instances);
        }

        List<DiscoveredSource> zips = new ArrayList<>();
        Set<Path> seenZips = new HashSet<>();
        for (Path exportDir : exportDirs) {
            collectZips(exportDir, false, seenZips, zips);
        }
        if (instancesRoot != null) {
            collectZips(instancesRoot, true, seenZips, zips);
        }
        String home = System.getProperty("user.home");
        if (home != null && !home.isEmpty()) {
            collectZips(Paths.get(home, "Desktop"), true, seenZips, zips);
            collectZips(Paths.get(home, "Downloads"), true, seenZips, zips);
        }
        Collections.sort(zips, (a, b) -> Long.compare(lastModifiedSafe(b.path), lastModifiedSafe(a.path)));
        result.addAll(zips);
        return result;
    }

    private static void collectZips(Path dir, boolean prefixOnly, Set<Path> seen, List<DiscoveredSource> out) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) continue;
                String fn = p.getFileName().toString();
                if (!fn.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                if (prefixOnly && !fn.startsWith("GTNH-Migration-")) continue;
                Path norm = p.toAbsolutePath().normalize();
                if (seen.add(norm)) {
                    out.add(new DiscoveredSource(norm, true, fn, norm.getParent().toString()));
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static Path findInstanceMcDir(Path instanceDir) {
        Path dotMc = instanceDir.resolve(".minecraft");
        if (Files.isDirectory(dotMc)) return dotMc;
        Path mc = instanceDir.resolve("minecraft");
        if (Files.isDirectory(mc)) return mc;
        return null;
    }

    public static String readInstanceName(Path instanceDir, String fallback) {
        if (instanceDir == null) return fallback;
        Path cfg = instanceDir.resolve("instance.cfg");
        if (Files.isRegularFile(cfg)) {
            try {
                for (String line : Files.readAllLines(cfg, StandardCharsets.UTF_8)) {
                    if (line.startsWith("name=")) {
                        String v = line.substring(5).trim();
                        if (!v.isEmpty()) return v;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return fallback;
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

        // 1. VisualProspecting Client
        List<String> vpPlayers = src.listChildren("visualprospecting/client");
        for (String pUuid : vpPlayers) {
            if (!src.exists("visualprospecting/client/" + pUuid) || src.listChildren("visualprospecting/client/" + pUuid).isEmpty()) {
                continue;
            }
            String effUuid = pUuid;
            if (!normPlayerUuid.isEmpty() && vpPlayers.size() == 1 && !pUuid.equalsIgnoreCase(normPlayerUuid)) {
                Path targetPlayerDir = targetGameDir.resolve("visualprospecting/client").resolve(normPlayerUuid);
                if (Files.isDirectory(targetPlayerDir)) {
                    effUuid = normPlayerUuid;
                }
            }
            List<String> existingTargets = listDirChildren(targetGameDir.resolve("visualprospecting/client").resolve(effUuid));
            for (String worldDir : src.listChildren("visualprospecting/client/" + pUuid)) {
                String relDir = "visualprospecting/client/" + pUuid + "/" + worldDir;
                MigrationItem item = buildVpItem(Category.VP_CLIENT, src, relDir, worldDir, pUuid, effUuid, existingTargets);
                if (item != null) items.add(item);
            }
        }

        // 2. VisualProspecting Server (Singleplayer)
        List<String> vpServerTargets = listDirChildren(targetGameDir.resolve("visualprospecting/server"));
        for (String worldDir : src.listChildren("visualprospecting/server")) {
            String relDir = "visualprospecting/server/" + worldDir;
            MigrationItem item = buildVpItem(Category.VP_SERVER, src, relDir, worldDir, null, null, vpServerTargets);
            if (item != null) items.add(item);
        }

        // 3. JourneyMap MP
        List<String> jmMpTargets = listDirChildren(targetGameDir.resolve("journeymap/data/mp"));
        for (String folder : src.listChildren("journeymap/data/mp")) {
            MigrationItem item = buildJmItem(Category.JM_MP, src, "journeymap/data/mp/" + folder, folder, jmMpTargets);
            if (item != null) items.add(item);
        }

        // 4. JourneyMap SP
        List<String> jmSpTargets = listDirChildren(targetGameDir.resolve("journeymap/data/sp"));
        for (String folder : src.listChildren("journeymap/data/sp")) {
            MigrationItem item = buildJmItem(Category.JM_SP, src, "journeymap/data/sp/" + folder, folder, jmSpTargets);
            if (item != null) items.add(item);
        }

        // 5. TCNodeTracker
        List<String> tcTargets = listDirChildren(targetGameDir.resolve("TCNodeTracker"));
        for (String folder : src.listChildren("TCNodeTracker")) {
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!src.exists(jsonRel)) continue;
            int count = 0;
            try {
                count = DataMergers.countTcNodes(src.readFile(jsonRel));
            } catch (IOException ignored) {
            }
            TargetChoiceList targets = buildTargetChoices(folder, tcTargets, false);
            items.add(new MigrationItem(
                Category.TC_NODES, "TCNodeTracker/" + folder, folder, null, null,
                folder, count + "节点", count == 0,
                targets.ids, targets.labels, targets.defaultIndex, false
            ));
        }

        // 6. NEI Global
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
                Category.NEI_GLOBAL, "saves/NEI/global", "global", null, null,
                "NEI 全局书签/收藏", String.join(" · ", parts), count == 0,
                null, null, 0, false
            ));
        }

        // 7. servers.dat
        if (src.exists("servers.dat")) {
            int count = 0;
            try {
                count = DataMergers.countServers(src.readFile("servers.dat"));
            } catch (IOException ignored) {
            }
            items.add(new MigrationItem(
                Category.SERVERS_DAT, "servers.dat", "servers.dat", null, null,
                "服务器列表 (servers.dat)", count + "个服务器", count == 0,
                null, null, 0, false
            ));
        }

        Collections.sort(items, (a, b) -> {
            if (a.empty != b.empty) return a.empty ? 1 : -1;
            int catCmp = Integer.compare(a.category.ordinal(), b.category.ordinal());
            if (catCmp != 0) return catCmp;
            return a.displayName.compareToIgnoreCase(b.displayName);
        });
        return items;
    }

    private static MigrationItem buildVpItem(
        Category cat, DataSource src, String relDir, String worldDir,
        String playerUuid, String effUuid, List<String> existingTargets
    ) {
        List<String> children = src.listChildren(relDir);
        int dimCount = 0;
        int veins = 0;
        int fluids = 0;
        for (String fn : children) {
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
        String summary = dimCount + "维度 · " + veins + "矿脉 · " + fluids + "流体";
        TargetChoiceList targets = buildTargetChoices(worldDir, existingTargets, false);
        return new MigrationItem(
            cat, relDir, worldDir, playerUuid, effUuid,
            worldDir, summary, veins == 0 && fluids == 0,
            targets.ids, targets.labels, targets.defaultIndex, false
        );
    }

    private static MigrationItem buildJmItem(
        Category cat, DataSource src, String relDir, String folder, List<String> existingTargets
    ) {
        List<String> files = src.listFilesRecursive(relDir);
        if (files.isEmpty() && src.listChildren(relDir).isEmpty()) return null;
        Set<String> dims = new HashSet<>();
        int tiles = 0;
        int waypoints = 0;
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
        boolean empty = tiles == 0 && waypoints == 0;
        String summary = dims.size() + "维度 · " + waypoints + "路标 · " + tiles + "瓦片";
        TargetChoiceList targets = buildTargetChoices(folder, existingTargets, cat == Category.JM_MP);
        return new MigrationItem(
            cat, relDir, folder, null, null,
            folder, summary, empty,
            targets.ids, targets.labels, targets.defaultIndex, targets.autoMatched
        );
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

    private static final class BackupSession {
        final Path targetRoot;
        final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        Path backupDir;
        final Set<String> backedUp = new HashSet<>();

        BackupSession(Path targetRoot) {
            this.targetRoot = targetRoot;
        }

        void backupIfNeeded(Path targetFile) throws IOException {
            if (!Files.exists(targetFile)) return;
            String rel = targetRoot.relativize(targetFile).toString().replace('\\', '/');
            if (!backedUp.add(rel)) return;
            if (backupDir == null) {
                backupDir = targetRoot.resolve(BACKUPS_DIR_NAME).resolve(stamp);
                Files.createDirectories(backupDir);
            }
            Path dest = backupDir.resolve(rel);
            Files.createDirectories(dest.getParent());
            Files.copy(targetFile, dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static MigrationReport executeImport(
        DataSource src,
        List<MigrationItem> items,
        Path targetGameDir,
        String currentPlayerUuid,
        ProgressListener progress
    ) throws IOException {
        Path targetRoot = targetGameDir.toAbsolutePath().normalize();
        BackupSession backup = new BackupSession(targetRoot);
        List<String> warnings = new ArrayList<>();

        int itemsProcessed = 0;
        int filesWritten = 0;
        int addedVeins = 0;
        int addedFluids = 0;
        int addedWaypoints = 0;
        int mergedTiles = 0;
        int addedNodes = 0;
        int addedNeiLines = 0;
        int addedServers = 0;

        for (MigrationItem item : items) {
            if (!item.selected) continue;
            itemsProcessed++;
            String targetKey = item.selectedTargetId();

            switch (item.category) {
                case VP_CLIENT:
                case VP_SERVER: {
                    Path dstDir = item.category == Category.VP_CLIENT
                        ? targetRoot.resolve("visualprospecting/client").resolve(item.effectivePlayerUuid).resolve(targetKey)
                        : targetRoot.resolve("visualprospecting/server").resolve(targetKey);
                    for (String fn : src.listChildren(item.sourceRelDir)) {
                        if (!fn.startsWith("DIM") || !fn.endsWith(".dat")) continue;
                        notifyProgress(progress, "正在合并 " + item.category.tag + " " + fn + "...");
                        byte[] srcBytes = src.readFile(item.sourceRelDir + "/" + fn);
                        Path dstFile = dstDir.resolve(fn);
                        byte[] dstBytes = Files.isRegularFile(dstFile) ? Files.readAllBytes(dstFile) : null;
                        DataMergers.MergeResult res = DataMergers.mergeVpDim(srcBytes, dstBytes);
                        if (res.warning != null) warnings.add(item.displayName + "/" + fn + ": " + res.warning);
                        if (res.changed) {
                            backup.backupIfNeeded(dstFile);
                            writeAtomic(dstFile, res.data);
                            filesWritten++;
                        }
                        addedVeins += res.addedCount;
                        addedFluids += res.secondaryAddedCount;
                    }
                    break;
                }
                case JM_MP:
                case JM_SP: {
                    Path dstDir = targetRoot.resolve(item.category == Category.JM_MP ? "journeymap/data/mp" : "journeymap/data/sp")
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
                            notifyProgress(progress, "正在迁移 " + item.displayName + " (" + idx + "/" + srcFiles.size() + ")...");
                        }
                        byte[] srcBytes = src.readFile(f);
                        if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                            String wpFileName = sub.substring("waypoints/".length());
                            String key = DataMergers.waypointDedupKey(srcBytes, wpFileName);
                            if (existingWaypointKeys.add(key)) {
                                Path dstFile = uniqueSibling(dstDir.resolve("waypoints"), wpFileName);
                                writeAtomic(dstFile, srcBytes);
                                filesWritten++;
                                addedWaypoints++;
                            }
                        } else if (sub.endsWith(".png")) {
                            Path dstFile = dstDir.resolve(sub);
                            if (!Files.exists(dstFile)) {
                                writeAtomic(dstFile, srcBytes);
                                filesWritten++;
                                mergedTiles++;
                            } else {
                                byte[] dstBytes = Files.readAllBytes(dstFile);
                                byte[] merged = DataMergers.mergeJmTilePng(srcBytes, dstBytes);
                                if (merged != null) {
                                    backup.backupIfNeeded(dstFile);
                                    writeAtomic(dstFile, merged);
                                    filesWritten++;
                                    mergedTiles++;
                                }
                            }
                        } else {
                            Path dstFile = dstDir.resolve(sub);
                            if (!Files.exists(dstFile)) {
                                writeAtomic(dstFile, srcBytes);
                                filesWritten++;
                            }
                        }
                    }
                    break;
                }
                case TC_NODES: {
                    notifyProgress(progress, "正在合并 TC 节点: " + item.displayName + "...");
                    byte[] srcBytes = src.readFile(item.sourceRelDir + "/nodes.json");
                    Path dstFile = targetRoot.resolve("TCNodeTracker").resolve(targetKey).resolve("nodes.json");
                    byte[] dstBytes = Files.isRegularFile(dstFile) ? Files.readAllBytes(dstFile) : null;
                    DataMergers.MergeResult res = DataMergers.mergeTcNodes(srcBytes, dstBytes);
                    if (res.warning != null) warnings.add(item.displayName + ": " + res.warning);
                    if (res.changed) {
                        backup.backupIfNeeded(dstFile);
                        writeAtomic(dstFile, res.data);
                        filesWritten++;
                    }
                    addedNodes += res.addedCount;
                    break;
                }
                case NEI_GLOBAL: {
                    notifyProgress(progress, "正在合并 NEI 全局书签与收藏...");
                    if (src.exists("saves/NEI/global/bookmarks.ini")) {
                        Path dst = targetRoot.resolve("saves/NEI/global/bookmarks.ini");
                        byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                        DataMergers.MergeResult res = DataMergers.mergeNeiBookmarks(
                            src.readFile("saves/NEI/global/bookmarks.ini"), dstBytes
                        );
                        if (res.changed) {
                            backup.backupIfNeeded(dst);
                            writeAtomic(dst, res.data);
                            filesWritten++;
                        }
                        addedNeiLines += res.addedCount;
                    }
                    if (src.exists("saves/NEI/global/favorites.ini")) {
                        Path dst = targetRoot.resolve("saves/NEI/global/favorites.ini");
                        byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                        DataMergers.MergeResult res = DataMergers.mergeNeiFavorites(
                            src.readFile("saves/NEI/global/favorites.ini"), dstBytes
                        );
                        if (res.changed) {
                            backup.backupIfNeeded(dst);
                            writeAtomic(dst, res.data);
                            filesWritten++;
                        }
                        addedNeiLines += res.addedCount;
                    }
                    break;
                }
                case SERVERS_DAT: {
                    notifyProgress(progress, "正在合并服务器列表...");
                    byte[] srcBytes = src.readFile("servers.dat");
                    Path dst = targetRoot.resolve("servers.dat");
                    byte[] dstBytes = Files.isRegularFile(dst) ? Files.readAllBytes(dst) : null;
                    DataMergers.MergeResult res = DataMergers.mergeServersDat(srcBytes, dstBytes);
                    if (res.changed) {
                        backup.backupIfNeeded(dst);
                        writeAtomic(dst, res.data);
                        filesWritten++;
                    }
                    addedServers += res.addedCount;
                    break;
                }
            }
        }

        return new MigrationReport(
            itemsProcessed, filesWritten, addedVeins, addedFluids,
            addedWaypoints, mergedTiles, addedNodes, addedNeiLines, addedServers,
            backup.backupDir, null, warnings
        );
    }

    public static Path defaultExportPath(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        String instName = readInstanceName(norm.getParent(), "GTNH");
        String safeName = instName.replaceAll("[^a-zA-Z0-9._-]+", "_");
        if (safeName.isEmpty()) safeName = "GTNH";
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        return norm.resolve(EXPORTS_DIR_NAME).resolve("GTNH-Migration-" + safeName + "-" + stamp + ".zip");
    }

    public static MigrationReport executeExport(
        Path sourceGameDir,
        List<MigrationItem> items,
        Path outputZip,
        String instanceLabel,
        ProgressListener progress
    ) throws IOException {
        Path srcRoot = sourceGameDir.toAbsolutePath().normalize();
        Path zipTarget = outputZip.toAbsolutePath().normalize();
        Files.createDirectories(zipTarget.getParent());
        Path tmpZip = zipTarget.resolveSibling(zipTarget.getFileName().toString() + ".gtnh-mig.tmp");

        Set<String> relFiles = new LinkedHashSet<>();
        List<Map<String, Object>> manifestItems = new ArrayList<>();
        int itemsProcessed = 0;

        try (DirDataSource src = new DirDataSource(srcRoot, instanceLabel, srcRoot.toString())) {
            for (MigrationItem item : items) {
                if (!item.selected) continue;
                itemsProcessed++;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("category", item.category.name());
                m.put("key", item.sourceKey);
                m.put("summary", item.detailSummary);
                manifestItems.add(m);

                switch (item.category) {
                    case VP_CLIENT:
                    case VP_SERVER:
                        for (String fn : src.listChildren(item.sourceRelDir)) {
                            if (fn.startsWith("DIM") && fn.endsWith(".dat")) {
                                relFiles.add(item.sourceRelDir + "/" + fn);
                            }
                        }
                        break;
                    case JM_MP:
                    case JM_SP:
                        relFiles.addAll(src.listFilesRecursive(item.sourceRelDir));
                        break;
                    case TC_NODES:
                        if (src.exists(item.sourceRelDir + "/nodes.json")) {
                            relFiles.add(item.sourceRelDir + "/nodes.json");
                        }
                        break;
                    case NEI_GLOBAL:
                        if (src.exists("saves/NEI/global/bookmarks.ini")) {
                            relFiles.add("saves/NEI/global/bookmarks.ini");
                        }
                        if (src.exists("saves/NEI/global/favorites.ini")) {
                            relFiles.add("saves/NEI/global/favorites.ini");
                        }
                        break;
                    case SERVERS_DAT:
                        if (src.exists("servers.dat")) relFiles.add("servers.dat");
                        break;
                }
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
                    byte[] data = src.readFile(rel);
                    zos.putNextEntry(new ZipEntry(rel));
                    zos.write(data);
                    zos.closeEntry();
                }
            }
            Files.move(tmpZip, zipTarget, StandardCopyOption.REPLACE_EXISTING);
            return new MigrationReport(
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

    private static void writeAtomic(Path target, byte[] data) throws IOException {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".gtnh-mig.tmp");
        try {
            Files.write(tmp, data);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static List<String> listDirChildren(Path dir) {
        if (!Files.isDirectory(dir)) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (Files.isDirectory(p)) out.add(p.getFileName().toString());
            }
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

    private static String normalizeRel(String relPath) {
        String s = relPath == null ? "" : relPath.replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void notifyProgress(ProgressListener progress, String message) {
        if (progress != null) progress.onProgress(message);
    }
}
