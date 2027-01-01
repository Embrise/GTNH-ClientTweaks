package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.ResourcePackOrder;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Collect source records, compute previews and apply conflict policies before sorting. */
final class SourceScanner {
    private SourceScanner() {}

    static List<MigrationItem> scan(DataSource src, Path targetGameDir, String currentPlayerUuid,
            MigrationProgress.Listener progress, ScanCoverage coverage, SettingsSnapshot snapshot, String targetVersion) {
        List<MigrationItem> items = new ArrayList<>();
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanWorlds"));
        Set<String> vpServerDirs = new HashSet<>(children(src, "visualprospecting/server", Category.VP_CLIENT, coverage));
        Set<String> saveNames = new HashSet<>();
        for (String name : children(src, "saves", Category.WORLD, coverage)) {
            MigrationProgress.checkCancelled();
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/" + name + "/level.dat", p -> {
                saveNames.add(name);
                coverage.fileError(Category.WORLD, p, Status.WORLD_READ);
            })) {
                saveNames.add(name);
                WorldSave.scan(src, name, items, vpServerDirs, coverage);
            }
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanMp"));
        var nativeScan = new NativeFeature.Scan(src, items, saveNames, vpServerDirs, coverage, snapshot);
        for (NativeFeature feature : NativeFeature.MULTIPLAYER) feature.scan(nativeScan);

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanSettings"));
        for (NativeFeature feature : NativeFeature.SETTINGS) feature.scan(nativeScan);
        boolean exporting = src.isSameRoot(targetGameDir);
        if (targetVersion == null) targetVersion = exporting ? src.modpackVersion() : SourceInfo.detectModpackVersion(targetGameDir, null);
        PersonalSettings.scan(src, targetGameDir, items, coverage, snapshot, targetVersion, exporting);
        CustomConfigs.scan(src, targetGameDir, items, coverage, snapshot, targetVersion, exporting);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanExtras"));
        ExtraFiles.scan(src, items, coverage);
        if (src.exists(PersonalSettings.OPTIONS, p -> coverage.fileError(Category.PACKS, p, Status.READ)))
            ExtraFiles.scanPackOrder(src, items, targetGameDir, snapshot, coverage);
        if (!exporting && items.stream().anyMatch(item -> item.category == Category.PACK_ORDER)
                && !ResourcePackOrder.previewPackOrder(targetGameDir, snapshot, coverage))
            items.removeIf(item -> item.category == Category.PACK_ORDER);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanStats"));
        // Finalize observation conflicts before measuring files or assessing execution risks.
        coverage.summarize(items, exporting);
        for (MigrationItem item : items) {
            MigrationProgress.checkCancelled();
            // WorldSnapshot already indexed its fully verified source tree and companion stamps.
            if (item.world() != null) continue;
            for (String path : item.files()) {
                MigrationProgress.checkCancelled();
                try {
                    List<Long> stamp = src.observedFileStamp(path);
                    long size = stamp.get(0);
                    item.recordFileMetric(size, stamp.get(1), PersonalSettings.OPTIONS.equals(path));
                } catch (IOException failure) {
                    coverage.fileError(item.category, path, Status.READ);
                }
            }
        }
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanConflicts"));
        ConflictPolicy.prepare(src, items, targetGameDir, currentPlayerUuid);
        MigrationProgress.checkCancelled();
        items.sort(SourceScanner::compare);
        return items;
    }

    private static List<String> children(DataSource src, String dir, Category cat, ScanCoverage coverage) {
        return src.listDirectories(dir, path -> coverage.fileError(cat, path, Status.READ));
    }

    private static int compare(MigrationItem a, MigrationItem b) {
        if (a.empty != b.empty) return a.empty ? 1 : -1;
        int catCmp = Integer.compare(a.category.ordinal(), b.category.ordinal());
        if (catCmp != 0) return catCmp;
        if (a.category == Category.PACKS) {
            boolean aActive = a.resourcePack().rank() > 0, bActive = b.resourcePack().rank() > 0;
            if (aActive != bActive) return aActive ? -1 : 1;
            if (aActive) {
                int rankCmp = Integer.compare(a.resourcePack().rank(), b.resourcePack().rank());
                if (rankCmp != 0) return rankCmp;
            }
        }
        return a.sourceKey.compareToIgnoreCase(b.sourceKey);
    }

}
