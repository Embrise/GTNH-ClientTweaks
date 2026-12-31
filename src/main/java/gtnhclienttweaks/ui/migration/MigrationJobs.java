package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupRestore;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;

/** Captures the selected inputs before starting background work. Completion runs on the client tick. */
final class MigrationJobs {
    private MigrationJobs() {}

    sealed interface Outcome permits Exported, Imported, Restored {
        Path directory();
        boolean restart();
    }

    record Exported(DiscoveredSource archive) implements Outcome {
        public Path directory() { return archive.path.getParent(); }
        public boolean restart() { return false; }
    }

    record Imported(MigrationReport report) implements Outcome {
        public Path directory() { return report.backupDir(); }
        public boolean restart() { return report.backupDir() != null; }
    }

    record Restored(Path source, BackupRestore.Result result) implements Outcome {
        public Path directory() { return result.undoBackup() == null ? source : result.undoBackup(); }
        public boolean restart() { return result.undoBackup() != null; }
    }

    static BackgroundJob.Work restore(Path game, Path backup, Consumer<Outcome> done) {
        return listener -> {
            var restored = BackupRestore.restore(game, backup, listener);
            return () -> done.accept(new Restored(backup, restored));
        };
    }

    static BackgroundJob.Work importData(MigrationPreview preview, MigrationPlan plan, Path game, String uuid,
            String targetVersion, Consumer<Outcome> done) {
        return listener -> {
            var report = preview.importInto(game, uuid, targetVersion, plan, listener);
            return () -> done.accept(new Imported(report));
        };
    }

    static BackgroundJob.Work export(MigrationPreview preview, MigrationPlan plan, Path game, String instance,
            Path target, String windowTitle, ExportDestination.Replacement approved, String noteText, Consumer<Outcome> done) {
        String note = SourceInfo.normalizeNote(noteText);
        return listener -> {
            String issue = ExportDestination.validatePicked(target, approved);
            if (issue != null) throw new IOException(issue);
            String pack = SourceInfo.detectModpackVersion(game, windowTitle);
            DiscoveredSource archive = preview.exportTo(game, target, approved, instance, pack, note, plan, listener);
            return () -> done.accept(new Exported(archive));
        };
    }
}
