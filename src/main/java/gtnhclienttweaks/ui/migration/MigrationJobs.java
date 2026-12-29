package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupRestore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** Captures the selected inputs before starting background work. Completion runs on the client tick. */
final class MigrationJobs {
    private MigrationJobs() {}

    static final class Outcome {
        final String title;
        final List<String> notes;
        final Path directory, source, undo;
        final boolean warnings;

        Outcome(String title, List<String> notes, Path directory, Path source, Path undo, boolean warnings) {
            this.title = title;
            this.notes = notes;
            this.directory = directory;
            this.source = source;
            this.undo = undo;
            this.warnings = warnings;
        }
    }

    static BackgroundJob.Work restore(Path game, Path backup, Consumer<Outcome> done) {
        return listener -> {
            BackupRestore.RestoreResult restored = BackupRestore.restoreResult(game, backup, listener);
            Path undo = restored.undoBackup;
            return () -> done.accept(new Outcome(L10n.tr("gtnhclienttweaks.migration.done.restoredTitle"),
                Collections.singletonList(restored.summary), undo == null ? backup : undo, backup, undo, false));
        };
    }

    static BackgroundJob.Work importData(MigrationPreview preview, MigrationPlan plan, Path game, String uuid,
            String targetVersion, Consumer<Outcome> done) {
        return listener -> {
            MigrationReport report = preview.importInto(game, uuid, targetVersion, plan, listener);
            return () -> {
                boolean warnings = !report.warnings.isEmpty();
                String titleKey = warnings ? "gtnhclienttweaks.migration.done.importWarnTitle"
                    : report.filesWritten == 0 ? "gtnhclienttweaks.migration.done.noChangeTitle"
                    : "gtnhclienttweaks.migration.done.importTitle";
                List<String> notes = new ArrayList<>();
                notes.add(report.toSummaryText());
                notes.addAll(report.importedWorlds);
                notes.addAll(report.warnings);
                done.accept(new Outcome(L10n.tr(titleKey, report.filesWritten), notes, report.backupDir,
                    null, null, warnings));
            };
        };
    }

    static BackgroundJob.Work export(MigrationPreview preview, MigrationPlan plan, Path game, String instance,
            Path target, String windowTitle, ExportForm form, Consumer<Outcome> done) {
        boolean overwrite = target.equals(form.approvedOverwrite);
        String note = SourceInfo.normalizeNote(form.exportNote);
        return listener -> {
            String issue = ExportDestination.validatePicked(target, overwrite ? target : null);
            if (issue != null) throw new IOException(issue);
            String pack = SourceInfo.detectModpackVersion(game, windowTitle);
            MigrationReport report = preview.exportTo(game, target, overwrite, instance, pack, note, plan, listener);
            long bytes = ExportDestination.size(target);
            return () -> {
                form.recordDone(target, bytes, pack, instance, note, plan.selection());
                done.accept(new Outcome(L10n.tr("gtnhclienttweaks.migration.done.exportTitle", report.filesWritten),
                    Collections.emptyList(), target.getParent(), null, null, false));
            };
        };
    }
}
