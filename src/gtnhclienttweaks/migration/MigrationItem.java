package gtnhclienttweaks.migration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Value types and summary reports used by migration scanning, UI selection, and import/export.
 */
public final class MigrationItem {
    public enum Category {
        GAME("游戏设置", 0x82dcff),
        KEYS("按键绑定", 0x82dcff),
        TWEAKS("界面缩放与合成站", 0x82dcff),
        NEI_PREFS("NEI 物品栏设置", 0x82dcff),
        MAP_PREFS("地图显示设置", 0x82dcff),
        VP_CLIENT("矿脉与地下流体", 0x55FFFF),
        JM_MP("地图与路标", 0xFFAA00),
        TC_NODES("神秘时代灵气节点", 0xDD77FF),
        NEI_GLOBAL("NEI 书签和收藏", 0xFF77AA),
        SERVERS_DAT("服务器列表", 0xAAAAAA),
        PLANS("建筑投影和蓝图", 0xffdb91),
        PACKS("资源包", 0xffdb91),
        SHADERS("光影包", 0xffdb91),
        SHOTS("游戏截图", 0xffdb91);

        public boolean personal() {
            return this == GAME || this == KEYS || this == TWEAKS || this == NEI_PREFS || this == MAP_PREFS;
        }

        public boolean extra() {
            return this == PLANS || this == PACKS || this == SHADERS || this == SHOTS;
        }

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
                return "导出完成: " + outputZip.getFileName() + " (" + filesWritten + " 个文件)";
            }
            List<String> parts = new ArrayList<>();
            if (settingsFiles > 0) parts.add("更新 " + settingsFiles + " 个设置文件");
            if (extraFiles > 0) parts.add("补充 " + extraFiles + " 个资源文件");
            if (addedVeins > 0) parts.add("+" + addedVeins + " 条矿脉");
            if (addedFluids > 0) parts.add("+" + addedFluids + " 处流体");
            if (addedWaypoints > 0) parts.add("+" + addedWaypoints + " 个路标");
            if (mergedTiles > 0) parts.add("+" + mergedTiles + " 张地图");
            if (addedNodes > 0) parts.add("+" + addedNodes + "灵气节点");
            if (addedNeiLines > 0) parts.add("+" + addedNeiLines + " 条书签与收藏");
            if (addedServers > 0) parts.add("+" + addedServers + " 个服务器");
            String delta = parts.isEmpty() ? (filesWritten == 0 ? "未改动文件" : "已写入所选数据") : String.join(" · ", parts);
            String backupNote = backupDir != null ? " | 已备份至 " + backupDir.getFileName() : "";
            String warnNote = warnings.isEmpty() ? "" : " | " + warnings.size() + "条警告";
            return "导入完成 (" + filesWritten + "文件): " + delta + backupNote + warnNote;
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
    public int dataScore;
    public String worldId;
    public String serverLabel;
    int serverIndex = -1;
    private String risk;
    private boolean accepted;

    public boolean recommended() {
        return !empty && !category.extra() && category != Category.TC_NODES && risk == null;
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
