package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import java.io.*;
import java.nio.file.*;
import java.util.List;

import static gtnhclienttweaks.migration.transfer.BackupCatalog.*;
import static gtnhclienttweaks.migration.transfer.BackupManifest.*;

/** Restores backed-up files and journals the inverse operation. */
public final class BackupRestore {
    private BackupRestore() {}

    private static final class Counts {
        int restored, removed, kept;

        String summary() {
            return L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
        }
    }

    private static boolean protectedSave(Path relative) {
        return relative.startsWith("saves") && !relative.startsWith(Paths.get("saves/NEI/global"));
    }

    public static String restore(Path game, Path backup) throws IOException {
        return restore(game, backup, null);
    }

    public static String restore(Path game, Path backup, MigrationProgress.Listener progress) throws IOException {
        return restoreResult(game, backup, progress).summary;
    }

    /** A completion describes the actual transaction, not the historic selected backup. */
    public static final class RestoreResult {
        public final String summary;
        public final Path undoBackup;

        private RestoreResult(String summary, Path undoBackup) {
            this.summary = summary;
            this.undoBackup = undoBackup;
        }
    }

    public static RestoreResult restoreResult(Path game, Path backup, MigrationProgress.Listener progress) throws IOException {
        game = game.toAbsolutePath().normalize();
        backup = backup.toAbsolutePath().normalize();
        if (!contains(game, backup)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.missing"));
        try (BackupTransaction undo = new BackupTransaction(game, "restore")) {
            undo.begin();
            if (!contains(game, backup)) throw invalid();
            boolean recovery = needsRecovery(backup);
            Counts counts = new Counts();
            BackupManifest manifest = undo.readManifest(backup);
            stageChanges(backup, manifest.changes, undo, counts, progress);
            if (needsRecovery(backup) != recovery) throw invalid();
            undo.commit(progress);
            if (recovery) Files.createFile(undo.checkTarget(backup.resolve("complete")));
            String result = counts.summary();
            List<String> treeNotes = BackupInspection.treeNotes(backup, manifest);
            return new RestoreResult(treeNotes.isEmpty() ? result : result + " " + String.join(" ", treeNotes), undo.dir);
        }
    }

    private static void stageChanges(Path backup, List<Change> original, BackupTransaction undo, Counts counts,
            MigrationProgress.Listener progress) throws IOException {
        for (int i = 0; i < original.size(); i++) {
            if (progress != null && i % 32 == 0)
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.worker.restoring"), i, original.size());
            Change c = original.get(i);
            if (protectedSave(c.rel) || !undo.stageInverse(backup, c)) {
                undo.verifyOriginal(backup, c);
                counts.kept++;
            } else if (c.added()) counts.removed++;
            else counts.restored++;
        }
    }
}
