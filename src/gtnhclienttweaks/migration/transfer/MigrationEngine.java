package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.source.ArchiveDiscovery;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Public entry points for source discovery, previews and transactional migration.
 */
public final class MigrationEngine {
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
        List<DiscoveredSource> result = new ArrayList<>();
        if (includeInstances) {
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingInstances"));
            result.addAll(InstanceDiscovery.find(current, null).sources);
        }

        if (includeZips) result.addAll(ArchiveDiscovery.find(current, progress));
        return result;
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
        return SourceScanner.scan(src, targetGameDir, currentPlayerUuid, progress, coverage, new SettingsSnapshot());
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

    public static MigrationReport executeImport(
        DataSource src,
        List<MigrationItem> items,
        Path targetGameDir,
        String currentPlayerUuid,
        MigrationItem.ProgressListener progress
    ) throws IOException {
        return executeImport(src, items, targetGameDir, currentPlayerUuid, progress, new SettingsSnapshot());
    }

    static MigrationReport executeImport(DataSource src, List<MigrationItem> items, Path targetGameDir,
            String currentPlayerUuid, MigrationItem.ProgressListener progress, SettingsSnapshot snapshot) throws IOException {
        Path targetRoot = targetGameDir.toAbsolutePath().normalize();
        if (src instanceof DataSource.ZipDataSource) {
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
            ((DataSource.ZipDataSource) src).verifyContents(progress);
        }
        ConflictPolicy.verify(src, items, targetRoot, currentPlayerUuid);
        WorldTargets.space(items, targetRoot);
        String backupSource = SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance());
        if (backupSource.isEmpty()) backupSource = src.displayName();
        try (BackupTransaction backup = new BackupTransaction(targetRoot, "import", backupSource)) {
            return new ImportSession(src, items, targetRoot, progress, backup, snapshot).run(MigrationPlan.categories(items));
        }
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
        return ArchiveWriter.write(sourceGameDir, items, outputZip, instanceLabel, modpackVersion,
            note, overwrite, progress, includeMods, new SettingsSnapshot());
    }

}
