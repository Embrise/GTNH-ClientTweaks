package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.model.MigrationData;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.MigrationProgress;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One worker result. Labels, selectable data and mod differences come from the same opened source. */
public final class MigrationPreview {
    public enum Mode { INSTANCE, ZIP, EXPORT }

    public final DiscoveredSource source;
    public final List<MigrationItem> items;
    public final ModCheck mods;
    public final ScanCoverage coverage;

    private final SettingsSnapshot snapshot;
    private final String diskVersion;
    private final Mode mode;
    private final Path targetRoot;
    private final Map<String,List<Long>> stamps = new HashMap<>();

    // WorldSave verifies its own trees and session locks. Compare actual setting bytes even on coarse timestamp filesystems.
    private void checkFiles(DataSource src, Path game, List<MigrationItem> records, boolean verify) throws IOException {
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<String> ordinary = new ArrayList<>();
        for (MigrationItem item : records) {
            if ((verify && !item.selected()) || item.category == MigrationItem.Category.WORLD) continue;
            boolean settings = item.data() instanceof MigrationData.Settings
                || item.data() instanceof MigrationData.PackSequence || item.data() instanceof MigrationData.Server;
            for (String path : verify ? item.selectedFiles() : item.files()) {
                if (!seen.add(path)) continue;
                MigrationProgress.checkCancelled();
                if (settings) {
                    if (verify) snapshot.verify(src, game, path, mods != null);
                    else if (mods != null) snapshot.target(game, path);
                    continue;
                }
                if (verify) ordinary.add(path);
                else stamps.put(path, src.observedFileStamp(path));
            }
        }
        if (verify && !ordinary.isEmpty()) verifyFreshStamps(src, ordinary);
    }

    private void verifyFreshStamps(DataSource src, Iterable<String> paths) throws IOException {
        for (Map.Entry<String,List<Long>> entry : src.freshStamps(paths).entrySet())
            if (!entry.getValue().equals(stamps.get(entry.getKey()))) throw stale();
    }

    interface SourceCheck { void verify(DataSource src) throws IOException; }
    private void verifyStamps(DataSource src, List<MigrationItem> records) throws IOException {
        java.util.Set<String> paths = new java.util.LinkedHashSet<>();
        for (MigrationItem item : records) if (item.selected() && item.world() == null)
            for (String path : item.selectedFiles()) {
                MigrationProgress.checkCancelled();
                if (stamps.containsKey(path)) paths.add(path);
            }
        if (!paths.isEmpty()) verifyFreshStamps(src, paths);
    }

    private static IOException stale() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
    }

    private void verify(DataSource src, Path game, String version, MigrationProgress.Listener listener,
                        List<MigrationItem> records) throws IOException {
        if (!source.modpackVersion.equals(src.modpackVersion())) throw stale();
        if (mods != null && !diskVersion.equals(SourceInfo.detectModpackVersion(game, null)))
            throw stale();
        if (mods != null && records.stream().anyMatch(i -> i.selected() && i.category == MigrationItem.Category.WORLD)
                && !mods.sameInventory(ModCheck.compare(src, source.path, game, diskVersion.isEmpty() ? version : diskVersion, listener))) throw stale();
        checkFiles(src, game, records, true);
        if (mods != null) ExtraFiles.verifyPackOrder(records, game);
    }

    public Mode mode() { return mode; }

    public boolean requiresClosedSource(MigrationPlan plan) {
        return mode == Mode.INSTANCE && plan.worlds > 0;
    }

    public boolean requiresModRisk(MigrationPlan plan) {
        return mode != Mode.EXPORT && plan.worlds > 0 && mods != null && mods.requiresWorldConfirmation();
    }

    public MigrationPlan.PendingConfirmation pendingConfirmation(MigrationPlan plan) {
        return plan.pendingConfirmation(requiresClosedSource(plan), requiresModRisk(plan));
    }

    private void verifyPlan(Path game, MigrationPlan plan, boolean exporting) throws IOException {
        if (plan == null || !plan.belongsTo(items) || exporting != (mode == Mode.EXPORT)
                || !targetRoot.equals(game.toAbsolutePath().normalize())) throw stale();
        MigrationPlan.PendingConfirmation pending = pendingConfirmation(plan);
        if (pending != null) throw new IOException(L10n.tr(pending == MigrationPlan.PendingConfirmation.SOURCE_CLOSED
            ? "gtnhclienttweaks.migration.status.closeSource" : "gtnhclienttweaks.migration.status.modRisk"));
    }

    /** The execution boundary has not been crossed; no import/export writes have begun. */
    public static final class PreflightFailure extends IOException {
        PreflightFailure(IOException cause) { super(cause.getMessage(), cause); }
    }

    private DataSource executionSource(Path game, MigrationPlan plan, boolean exporting, Path path) throws IOException {
        try {
            verifyPlan(game, plan, exporting);
            return DataSource.openResolved(path);
        } catch (IOException e) { throw new PreflightFailure(e); }
    }

    private void verifyBeforeExecution(DataSource src, Path game, String version,
            MigrationProgress.Listener listener, List<MigrationItem> records) throws IOException {
        try { verify(src, game, version, listener, records); }
        catch (IOException e) { throw new PreflightFailure(e); }
    }

    public MigrationReport importInto(Path game, String uuid, String version, MigrationPlan plan,
                               MigrationProgress.Listener listener) throws IOException {
        MigrationProgress.importProgress(listener, L10n.tr("gtnhclienttweaks.migration.worker.checkingImport"), 0);
        try (DataSource src = executionSource(game, plan, false, source.path)) {
            List<MigrationItem> records = plan.selection();
            verifyBeforeExecution(src, game, version, listener, records);
            MigrationProgress.importProgress(listener, null, 5);
            if (src.isArchive()) {
                MigrationProgress.report(listener, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
                src.verifyContents(listener);
            }
            Set<String> identicalTiles = ConflictPolicy.verify(src, records, targetRoot, uuid);
            WorldTargets.space(records, targetRoot);
            String backupSource = SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance());
            if (backupSource.isEmpty()) backupSource = src.displayName();
            try (BackupTransaction backup = new BackupTransaction(targetRoot, "import", backupSource, src.localRoot() != null)) {
                MigrationProgress.importProgress(listener, L10n.tr("gtnhclienttweaks.migration.worker.preparingImport"), 10);
                return new ImportSession(src, records, targetRoot, listener, backup, snapshot)
                    .run(uuid, s -> verifyStamps(s, records), identicalTiles);
            }
        }
    }

    public MigrationReport exportTo(Path game, Path zip, boolean overwrite, String instance, String version,
                             String note, MigrationPlan plan, MigrationProgress.Listener listener) throws IOException {
        try (DataSource src = executionSource(game, plan, true, game)) {
            List<MigrationItem> records = plan.selection();
            verifyBeforeExecution(src, game, version, listener, records);
            return ArchiveWriter.write(src, game, records, zip, instance, version, note,
                overwrite, listener, plan.shareMods, snapshot, s -> verifyStamps(s, records));
        }
    }

    private MigrationPreview(Mode mode, Path game, DiscoveredSource source, List<MigrationItem> items, ModCheck mods,
                             ScanCoverage coverage, SettingsSnapshot snapshot, String diskVersion) {
        this.mode = mode;
        this.targetRoot = game.toAbsolutePath().normalize();
        this.diskVersion = diskVersion;
        this.snapshot = snapshot;
        this.coverage = coverage;
        this.source = source;
        // The scanned set of records is fixed for this preview; only each record's selection may change.
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        this.mods = mods;
    }

    public static MigrationPreview read(Mode task, Path path, Path game, String uuid, String targetVersion,
                                 MigrationProgress.Listener listener) throws IOException {
        // The running game is already resolved. Only user-selected inputs can be launcher folders.
        Path actual = task == Mode.EXPORT ? game.toAbsolutePath().normalize() : DataSource.resolveSourcePath(path);
        if (!Files.exists(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notFound"));
        if (task != Mode.EXPORT && Files.isSameFile(game, actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.sameDir"));
        if (task == Mode.ZIP && !Files.isRegularFile(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notZip"));
        if (task == Mode.INSTANCE && !Files.isDirectory(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notDir"));
        try (DataSource src = DataSource.openResolved(actual)) {
            DiscoveredSource source = new DiscoveredSource(actual, task == Mode.ZIP, src.displayName(),
                src.subtitle(), src.sourceInstance(), src.modpackVersion(), src.exportedAt(), src.sourceNote(),
                src.sourceModVersion(), task == Mode.ZIP ? Files.size(actual) : 0L, 0L);
            ScanCoverage coverage = new ScanCoverage();
            SettingsSnapshot snapshot = new SettingsSnapshot();
            String diskVersion = task == Mode.EXPORT ? src.modpackVersion() : SourceInfo.detectModpackVersion(game, null);
            String baseline = diskVersion.isEmpty() ? targetVersion : diskVersion;
            List<MigrationItem> list = SourceScanner.scan(src, game, uuid, listener, coverage, snapshot, baseline);
            // Keep read-only observations out of presets, totals and the execution plan.
            list.removeIf(item -> {
                if (coverage.selectable(item)) return false;
                coverage.retainReadOnly(item);
                return true;
            });
            ModCheck check = null;
            if (task != Mode.EXPORT) {
                MigrationProgress.report(listener, L10n.tr("gtnhclienttweaks.mods.scanning"));
                check = ModCheck.compare(src, actual, game, baseline, listener);
            }
            MigrationPreview result = new MigrationPreview(task, game, source, list, check, coverage, snapshot, diskVersion);
            result.checkFiles(src, game, list, false);
            list.forEach(MigrationItem::sealObservation);
            snapshot.seal();
            return result;
        }
    }
}
