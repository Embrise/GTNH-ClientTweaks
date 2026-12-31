package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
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
import java.util.List;
import java.util.Set;
import static gtnhclienttweaks.migration.transfer.PreviewFiles.stale;

/** One selection session. Only a completed worker can supply a comparison for this preview. */
public final class MigrationPreview {
    public enum Mode { INSTANCE, ZIP, EXPORT }

    public final DiscoveredSource source;
    public final List<MigrationItem> items;
    public final ScanCoverage coverage;
    /** Null until requested. A checked ZIP without a usable manifest has an unavailable result. */
    public final ModCheck mods;
    private final PreviewFiles files;

    private MigrationPreview(PreviewFiles files, DiscoveredSource source, List<MigrationItem> items,
                             ScanCoverage coverage, ModCheck mods) {
        this.files = files;
        this.source = source;
        // Plans identify their exact review by this list. A second comparison must not inherit
        // a prior confirmation, but the editable records still belong to the same selection.
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        this.coverage = coverage;
        this.mods = mods;
    }

    public Mode mode() { return files.mode; }

    /** Worker only. Return a new view without mutating the selection or publishing a cancelled scan. */
    public MigrationPreview compareMods(MigrationProgress.Listener listener) throws IOException {
        if (!files.importing()) throw new IllegalStateException("Export has no comparison target");
        if (mods != null) return this;
        MigrationProgress.checkCancelled();
        try (DataSource src = DataSource.openResolved(source.path)) {
            files.verifySource(src);
            MigrationProgress.report(listener, L10n.tr("gtnhclienttweaks.mods.scanning"));
            ModCheck result = ModCheck.compare(src, source.path, files.game, files.baseline, listener);
            MigrationProgress.checkCancelled();
            return new MigrationPreview(files, source, items, coverage, result);
        }
    }

    public boolean isComparisonOf(MigrationPreview original) {
        return mods != null && original.files == files && original.mods == null;
    }

    public boolean needsModCheck() {
        return files.importing() && mods == null
            && items.stream().anyMatch(item -> item.world() != null && item.selected());
    }

    public boolean requiresClosedSource(MigrationPlan plan) {
        return mode() == Mode.INSTANCE && plan.hasWorlds();
    }

    public boolean requiresModRisk(MigrationPlan plan) {
        return files.importing() && plan.hasWorlds() && (mods == null || mods.requiresWorldConfirmation());
    }

    public MigrationPlan.PendingConfirmation pendingConfirmation(MigrationPlan plan) {
        return plan.pendingConfirmation(requiresClosedSource(plan), requiresModRisk(plan));
    }

    private void verifyPlan(Path game, MigrationPlan plan, boolean exporting) throws IOException {
        if (plan == null || !plan.belongsTo(items) || exporting != (mode() == Mode.EXPORT)
                || !files.game.equals(game.toAbsolutePath().normalize())
                || (!exporting && plan.hasWorlds() && mods == null)) throw stale();
        MigrationPlan.PendingConfirmation pending = pendingConfirmation(plan);
        if (pending != null) throw new IOException(L10n.tr(pending.messageKey));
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

    private void verifyBeforeExecution(DataSource src, String version, MigrationProgress.Listener listener,
                                       MigrationPlan plan) throws IOException {
        try {
            files.verifySource(src);
            if (files.importing() && plan.hasWorlds()) {
                ModCheck current = ModCheck.compare(src, source.path, files.game, files.version(version), listener);
                if (!mods.sameInventory(current)) throw stale();
            }
            files.verify(src, plan.selection());
        } catch (IOException e) { throw new PreflightFailure(e); }
    }

    public MigrationReport importInto(Path game, String uuid, String version, MigrationPlan plan,
                               MigrationProgress.Listener listener) throws IOException {
        MigrationProgress.importProgress(listener, L10n.tr("gtnhclienttweaks.migration.worker.checkingImport"), 0);
        try (DataSource src = executionSource(game, plan, false, source.path)) {
            List<MigrationItem> records = plan.selection();
            verifyBeforeExecution(src, version, listener, plan);
            MigrationProgress.importProgress(listener, null, 5);
            if (src.isArchive()) {
                MigrationProgress.report(listener, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
                src.verifyContents(listener);
            }
            Set<String> identicalTiles = ConflictPolicy.verify(src, records, files.game, uuid);
            WorldTargets.space(records, files.game);
            String backupSource = SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance());
            if (backupSource.isEmpty()) backupSource = src.displayName();
            try (BackupTransaction backup = new BackupTransaction(files.game, "import", backupSource, src.localRoot() != null)) {
                MigrationProgress.importProgress(listener, L10n.tr("gtnhclienttweaks.migration.worker.preparingImport"), 10);
                return new ImportSession(src, records, listener, backup, files).run(uuid, identicalTiles);
            }
        }
    }

    public MigrationReport exportTo(Path game, Path zip, boolean overwrite, String instance, String version,
                             String note, MigrationPlan plan, MigrationProgress.Listener listener) throws IOException {
        try (DataSource src = executionSource(game, plan, true, game)) {
            List<MigrationItem> records = plan.selection();
            verifyBeforeExecution(src, version, listener, plan);
            return ArchiveWriter.write(src, records, zip, instance, version, note,
                overwrite, listener, plan.shareMods, files);
        }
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
            PreviewFiles files = new PreviewFiles(task, src, game, targetVersion);
            List<MigrationItem> list = SourceScanner.scan(src, files.game, uuid, listener, coverage, files.settings, files.baseline);
            // Keep read-only observations out of presets, totals and the execution plan.
            list.removeIf(item -> {
                if (coverage.selectable(item)) return false;
                coverage.retainReadOnly(item);
                return true;
            });
            files.seal(src, list);
            list.forEach(MigrationItem::sealObservation);
            return new MigrationPreview(files, source, list, coverage, null);
        }
    }
}
