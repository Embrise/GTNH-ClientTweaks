package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.PersonalSettings.PackOrderResult;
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

    public static PackOrderResult packOrderResult(MigrationItem order, List<MigrationItem> items) {
        return PersonalSettings.resolvePackOrder(order.activePacks, ExtraFiles.availablePacks(order.targetExistingPacks, items));
    }

    public static String previewPackOrder(MigrationItem order, List<MigrationItem> items) {
        PackOrderResult result = packOrderResult(order, items);
        if (!result.canApply()) return L10n.tr("gtnhclienttweaks.migration.packOrder.previewNone", result.missing);
        if (result.missing == 0 && result.matchesTarget(order.targetActivePacks)) {
            return L10n.tr("gtnhclienttweaks.migration.packOrder.previewSame", result.kept.size());
        }
        if (result.missing == 0) return L10n.tr("gtnhclienttweaks.migration.packOrder.previewAll", result.kept.size());
        return L10n.tr("gtnhclienttweaks.migration.packOrder.previewPartial", result.kept.size(), result.requested(), result.missing);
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
        MigrationProgress.importProgress(progress, L10n.tr("gtnhclienttweaks.migration.worker.checkingImport"), 0);
        return executeImport(src, items, targetGameDir, currentPlayerUuid, progress, snapshot, s -> {});
    }

    static MigrationReport executeImport(DataSource src, List<MigrationItem> items, Path targetGameDir,
            String currentPlayerUuid, MigrationItem.ProgressListener progress, SettingsSnapshot snapshot,
            MigrationPreview.SourceCheck sourceCheck) throws IOException {
        Path targetRoot = targetGameDir.toAbsolutePath().normalize();
        if (src instanceof DataSource.ZipDataSource) {
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
            ((DataSource.ZipDataSource) src).verifyContents(progress);
        }
        Set<String> identicalTiles = ConflictPolicy.verify(src, items, targetRoot, currentPlayerUuid);
        WorldTargets.space(items, targetRoot);
        String backupSource = SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance());
        if (backupSource.isEmpty()) backupSource = src.displayName();
        try (BackupTransaction backup = new BackupTransaction(targetRoot, "import", backupSource, src instanceof DataSource.DirDataSource)) {
            MigrationProgress.importProgress(progress, L10n.tr("gtnhclienttweaks.migration.worker.preparingImport"), 10);
            return new ImportSession(src, items, targetRoot, progress, backup, snapshot)
                .run(MigrationPlan.categories(items), currentPlayerUuid, sourceCheck, identicalTiles);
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
