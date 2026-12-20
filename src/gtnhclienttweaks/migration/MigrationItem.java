package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Value types and summary reports used by migration scanning, UI selection, and import/export.
 */
public final class MigrationItem {
    public enum Category {
        GAME("gtnhclienttweaks.migration.cat.game", 0x82dcff),
        KEYS("gtnhclienttweaks.migration.cat.keys", 0x82dcff),
        TWEAKS("gtnhclienttweaks.migration.cat.tweaks", 0x82dcff),
        NEI_PREFS("gtnhclienttweaks.migration.cat.neiPrefs", 0x82dcff),
        MAP_PREFS("gtnhclienttweaks.migration.cat.mapPrefs", 0x82dcff),
        VP_CLIENT("gtnhclienttweaks.migration.cat.vpClient", 0x55FFFF),
        JM_MP("gtnhclienttweaks.migration.cat.jmMp", 0xFFAA00),
        TC_NODES("gtnhclienttweaks.migration.cat.tcNodes", 0xDD77FF),
        NEI_GLOBAL("gtnhclienttweaks.migration.cat.neiGlobal", 0xFF77AA),
        SERVERS_DAT("gtnhclienttweaks.migration.cat.serversDat", 0xAAAAAA),
        PLANS("gtnhclienttweaks.migration.cat.plans", 0xffdb91),
        PACK_ORDER("gtnhclienttweaks.migration.cat.packOrder", 0xffdb91),
        PACKS("gtnhclienttweaks.migration.cat.packs", 0xffdb91),
        SHADERS("gtnhclienttweaks.migration.cat.shaders", 0xffdb91),
        WORLD("gtnhclienttweaks.migration.group.singleplayer", 0x82dcff),
        SHOTS("gtnhclienttweaks.migration.cat.shots", 0xffdb91);

        public boolean personal() {
            return this == GAME || this == KEYS || this == TWEAKS || this == NEI_PREFS || this == MAP_PREFS;
        }

        public boolean extra() {
            return this == PLANS || this == PACKS || this == SHADERS || this == SHOTS;
        }

        private final String tagKey;
        public final int color;

        Category(String tagKey, int color) {
            this.tagKey = tagKey;
            this.color = color;
        }

        public String tag() {
            return L10n.tr(tagKey);
        }
    }

    public interface ProgressListener {
        void onProgress(String message);

        default void onProgress(String message, int current, int total) {
            onProgress(message);
        }
    }

    public static final class DiscoveredSource {
        public final Path path;
        public final boolean isZip;
        public final String displayName;
        public final String subtitle;
        public final String sourceInstance;
        public final String modpackVersion;
        public final String exportedAt;
        public final String note;
        public final String modVersion;
        public final long fileSize;
        public final long lastModified;
        public final int personalCount;
        public final int multiplayerCount;
        public final int worldCount;
        public final int extraCount;
        public final int fileCount;
        public final List<String> worldNames;

        public DiscoveredSource(Path path, boolean isZip, String displayName, String subtitle) {
            this(path, isZip, displayName, subtitle, "", "", "", "", "", 0L, 0L);
        }

        public DiscoveredSource(
            Path path,
            boolean isZip,
            String displayName,
            String subtitle,
            String sourceInstance,
            String modpackVersion,
            String exportedAt,
            String note,
            long fileSize,
            long lastModified
        ) {
            this(path, isZip, displayName, subtitle, sourceInstance, modpackVersion, exportedAt, note, "", fileSize, lastModified);
        }

        public DiscoveredSource(
            Path path,
            boolean isZip,
            String displayName,
            String subtitle,
            String sourceInstance,
            String modpackVersion,
            String exportedAt,
            String note,
            String modVersion,
            long fileSize,
            long lastModified
        ) {
            this(path, isZip, displayName, subtitle, sourceInstance, modpackVersion, exportedAt, note, modVersion,
                fileSize, lastModified, 0, 0, 0, 0, 0, Collections.<String>emptyList());
        }

        public DiscoveredSource(
            Path path,
            boolean isZip,
            String displayName,
            String subtitle,
            String sourceInstance,
            String modpackVersion,
            String exportedAt,
            String note,
            String modVersion,
            long fileSize,
            long lastModified,
            int personalCount,
            int multiplayerCount,
            int worldCount,
            int extraCount,
            int fileCount,
            List<String> worldNames
        ) {
            this.path = path;
            this.isZip = isZip;
            this.displayName = displayName;
            this.subtitle = subtitle;
            this.sourceInstance = sourceInstance == null ? "" : sourceInstance;
            this.modpackVersion = modpackVersion == null ? "" : modpackVersion;
            this.exportedAt = exportedAt == null ? "" : exportedAt;
            this.note = note == null ? "" : note;
            this.modVersion = modVersion == null ? "" : modVersion;
            this.fileSize = fileSize;
            this.lastModified = lastModified;
            this.personalCount = personalCount;
            this.multiplayerCount = multiplayerCount;
            this.worldCount = worldCount;
            this.extraCount = extraCount;
            this.fileCount = fileCount;
            this.worldNames = worldNames == null || worldNames.isEmpty()
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(worldNames));
        }
    }

    public static final class Report {
        public final int itemsProcessed;
        public final int filesWritten;
        public final int settingsFiles, extraFiles;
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

        public Report(
            int itemsProcessed,
            int filesWritten, int settingsFiles, int extraFiles,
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
            this.settingsFiles = settingsFiles;
            this.extraFiles = extraFiles;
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
                return L10n.tr("gtnhclienttweaks.migration.report.export", outputZip.getFileName(), filesWritten);
            }
            List<String> parts = new ArrayList<>();
            if (settingsFiles > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.settings", settingsFiles));
            if (extraFiles > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.extra", extraFiles));
            if (addedVeins > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.veins", addedVeins));
            if (addedFluids > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.fluids", addedFluids));
            if (addedWaypoints > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.waypoints", addedWaypoints));
            if (mergedTiles > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.tiles", mergedTiles));
            if (addedNodes > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.nodes", addedNodes));
            if (addedNeiLines > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.neiLines", addedNeiLines));
            if (addedServers > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.servers", addedServers));
            String delta = parts.isEmpty()
                ? L10n.tr(filesWritten == 0 ? "gtnhclienttweaks.migration.report.noChange" : "gtnhclienttweaks.migration.report.written")
                : String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), parts);
            String backupNote = backupDir != null ? L10n.tr("gtnhclienttweaks.migration.report.backup", backupDir.getFileName()) : "";
            String warnNote = warnings.isEmpty() ? "" : L10n.tr("gtnhclienttweaks.migration.report.warnings", warnings.size());
            return L10n.tr("gtnhclienttweaks.migration.report.import", filesWritten, delta, backupNote, warnNote);
        }
    }

    public final Category category;
    public final String sourceRelDir;
    public final String sourceKey;
    public final String playerUuid;
    public final String displayName;
    public final String detailSummary;
    public final boolean empty;
    public boolean selected;
    public final List<String> files = new ArrayList<>();
    public long bytes;
    public long lastModified;
    public String importSummary;
    public final Map<String,FilePreview> filePreviews = new LinkedHashMap<>();

    public static final class FilePreview {
        public int same, skipped;
        public final Map<String,String> changes = new LinkedHashMap<>();
    }
    public String importedWorld;
    public String worldId;
    public String serverLabel;
    public int packOrder = -1;
    public final List<String> activePacks = new ArrayList<>();
    public final Set<String> targetExistingPacks = new HashSet<>();
    public final List<String> targetActivePacks = new ArrayList<>();
    public enum Companion { MAP, PROSPECTING, NODES }

    public static String packName(String sourceKey) {
        return sourceKey != null && sourceKey.startsWith("resourcepacks/")
            ? sourceKey.substring("resourcepacks/".length()) : sourceKey;
    }

    static final class WorldSnapshot {
        final String folder, root, label, id;
        final long played;
        final byte[] session;
        final Map<String, List<Long>> stamps;
        final Map<String, Companion> parts = new LinkedHashMap<>();
        final EnumSet<Companion> selected = EnumSet.of(Companion.MAP, Companion.PROSPECTING);

        WorldSnapshot(String folder, String label, String id, long played, byte[] session,
                      Map<String, List<Long>> stamps) {
            this.folder = folder;
            this.root = "saves/" + folder;
            this.label = label;
            this.id = id;
            this.played = played;
            this.session = session;
            this.stamps = stamps;
        }

        List<String> roots() {
            List<String> roots = new ArrayList<>();
            for (Map.Entry<String, Companion> part : parts.entrySet())
                if (selected.contains(part.getValue())) roots.add(part.getKey());
            roots.add(root); // Publish level.dat and the entire save last.
            return roots;
        }

        List<String> files(String dir) {
            List<String> files = new ArrayList<>();
            for (String path : stamps.keySet()) {
                if (path.startsWith(dir + "/") && !path.equalsIgnoreCase(root + "/session.lock")) files.add(path);
            }
            return files;
        }

        List<String> payload() {
            List<String> result = new ArrayList<>();
            for (String dir : roots()) result.addAll(files(dir));
            return result;
        }
    }

    WorldSnapshot world;

    public boolean available(Companion part) {
        return world != null && world.parts.containsValue(part);
    }

    public boolean includes(Companion part) {
        return available(part) && world.selected.contains(part);
    }

    public void include(Companion part, boolean enabled) {
        if (!available(part)) return;
        if (enabled) world.selected.add(part);
        else world.selected.remove(part);
        files.clear();
        files.addAll(world.payload());
        bytes = 0;
        for (String path : files) bytes += world.stamps.get(path).get(0);
    }

    int serverIndex = -1;
    private String risk;
    private boolean accepted;

    public boolean recommended() {
        return !empty && category != Category.WORLD && !category.extra() && category != Category.PACK_ORDER
            && category != Category.TC_NODES && risk == null;
    }

    public String risk() { return risk; }

    void assess(String warning) {
        risk = warning;
        choose(recommended());
    }

    public void choose(boolean value) {
        accepted = false;
        selected = value && !empty && risk == null;
    }

    public void acceptRisk() {
        accepted = risk != null;
        selected = !empty;
    }

    boolean approved(String warning) {
        return warning == null || (accepted && warning.equals(risk));
    }

    static MigrationItem simple(Category cat, String key, String detail) {
        return new MigrationItem(cat, key, key, null, detail, false);
    }

    MigrationItem(Category category, String dir, String key, String player, String summary, boolean empty) {
        this.category = category;
        sourceRelDir = dir;
        sourceKey = key;
        playerUuid = player;
        displayName = key;
        detailSummary = summary;
        this.empty = empty;
    }
}
