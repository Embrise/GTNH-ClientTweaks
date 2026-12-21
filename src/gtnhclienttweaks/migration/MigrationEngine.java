package gtnhclienttweaks.migration;

import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.L10n;
import java.io.IOException;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Public entry points for source discovery, previews and transactional migration.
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
        return MigrationScanner.scan(src, targetGameDir, currentPlayerUuid, progress, coverage);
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
            return new MigrationImport(src, items, targetRoot, progress, backup).run(MigrationPlan.categories(items));
        }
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
        return MigrationExport.write(sourceGameDir, items, outputZip, instanceLabel, modpackVersion,
            note, overwrite, progress, includeMods);
    }

}
