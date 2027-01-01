package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.MigrationProgress.ImportStage;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static gtnhclienttweaks.migration.transfer.PreviewFiles.stale;

/** One selection session. Only a completed worker can supply a comparison for this preview. */
public final class MigrationPreview {
    public final DiscoveredSource source;
    public final MigrationSelection choices;
    public final List<MigrationItem> items;
    public final ScanCoverage coverage;
    /** Null until requested. A checked ZIP without a usable manifest has an unavailable result. */
    public final ModCheck mods;
    private final PreviewFiles files;

    private MigrationPreview(PreviewFiles files, DiscoveredSource source, MigrationSelection choices,
                             ScanCoverage coverage, ModCheck mods) {
        this.files = files;
        this.source = source;
        this.choices = choices;
        this.items = choices.items();
        this.coverage = coverage;
        this.mods = mods;
    }

    public MigrationPlan freeze() {
        return choices.freeze(mods);
    }

    public boolean owns(MigrationPlan plan) {
        return plan != null && plan.belongsTo(choices, mods);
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
            return new MigrationPreview(files, source, choices, coverage, result);
        }
    }

    public boolean isComparisonOf(MigrationPreview original) {
        return mods != null && original.choices == choices && original.mods == null;
    }

    public boolean needsModCheck() {
        return files.importing() && mods == null && choices.summary().worlds > 0;
    }

    private void verifyPlan(Path game, MigrationPlan plan, boolean exporting) throws IOException {
        if (!owns(plan) || exporting != (mode() == Mode.EXPORT)
                || !files.game.equals(game.toAbsolutePath().normalize())) throw stale();
        MigrationPlan.Confirmation pending = plan.pendingConfirmation();
        if (pending != null) throw new IOException(L10n.tr(pending.messageKey));
    }

    /** The execution boundary has not been crossed; no import/export writes have begun. */
    public static final class PreflightFailure extends IOException {
        PreflightFailure(IOException cause) { super(cause.getMessage(), cause); }
    }

    private DataSource executionSource(Path game, MigrationPlan plan, boolean exporting) throws IOException {
        try {
            verifyPlan(game, plan, exporting);
            return DataSource.openResolved(exporting ? files.game : source.path);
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
        if (!files.player.equals(SourceInfo.normalizeUuid(uuid))) throw new PreflightFailure(stale());
        ImportStage.CHECK_PLAN.report(listener, L10n.tr("gtnhclienttweaks.migration.worker.checkingImport"));
        try (DataSource src = executionSource(game, plan, false)) {
            List<MigrationItem> records = plan.selection();
            verifyBeforeExecution(src, version, listener, plan);
            ImportStage.CHECK_CONTENTS.report(listener, null);
            if (src.isArchive()) {
                MigrationProgress.report(listener, L10n.tr("gtnhclienttweaks.migration.ds.checking"));
                src.verifyContents(listener);
            }
            Set<String> unchanged = ConflictPolicy.verify(src, records, files.game, files.player);
            WorldTargets.space(records, files.game);
            String backupSource = SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance());
            if (backupSource.isEmpty()) backupSource = src.displayName();
            try (BackupTransaction backup = new BackupTransaction(files.game, "import", backupSource, src.localRoot() != null)) {
                ImportStage.PREPARE.report(listener, L10n.tr("gtnhclienttweaks.migration.worker.preparingImport"));
                return new ImportSession(src, records, listener, backup, files, unchanged).run();
            }
        }
    }

    public DiscoveredSource exportTo(Path game, Path zip, ExportDestination.Replacement approved, String instance, String version,
                             String note, MigrationPlan plan, MigrationProgress.Listener listener) throws IOException {
        try (DataSource src = executionSource(game, plan, true)) {
            verifyBeforeExecution(src, version, listener, plan);
            return ArchiveWriter.write(src, plan, new ArchiveWriter.Destination(zip, approved, instance, version, note),
                files, listener);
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
            DiscoveredSource source = src.description();
            ScanCoverage coverage = new ScanCoverage();
            PreviewFiles files = new PreviewFiles(task, src, game, targetVersion, uuid);
            List<MigrationItem> list = SourceScanner.scan(src, files.game, uuid, listener, coverage, files.settings, files.baseline);
            // Keep read-only observations out of presets, totals and the execution plan.
            list.removeIf(item -> {
                if (coverage.selectable(item)) return false;
                coverage.retainReadOnly(item);
                return true;
            });
            files.seal(src, list);
            list.forEach(MigrationItem::sealObservation);
            return new MigrationPreview(files, source, new MigrationSelection(task, list), coverage, null);
        }
    }
}
