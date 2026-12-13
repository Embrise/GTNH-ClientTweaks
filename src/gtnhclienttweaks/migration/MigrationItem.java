package gtnhclienttweaks.migration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Value types and summary reports used by migration scanning, UI selection, and import/export.
 */
public final class MigrationItem {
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
