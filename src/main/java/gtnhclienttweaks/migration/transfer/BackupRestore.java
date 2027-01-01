package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import static gtnhclienttweaks.migration.transfer.BackupCatalog.*;

/** Restores only unchanged targets and journals the inverse operation. */
public final class BackupRestore {
    private BackupRestore() {}

    static boolean protectedSave(Path relative) {
        return relative.startsWith("saves") && !relative.startsWith(Paths.get("saves/NEI/global"));
    }

    public record Result(int restored, int removed, int kept, List<String> notes, Path undoBackup) {
        public Result { notes = List.copyOf(notes); }

        public String summary() {
            String text = L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
            return notes.isEmpty() ? text : text + " " + String.join(" ", notes);
        }
    }

    public static Result restore(Path game, Path backup, MigrationProgress.Listener progress) throws IOException {
        game = game.toAbsolutePath().normalize();
        backup = backup.toAbsolutePath().normalize();
        if (LegacyBackups.recognizes(backup)) return LegacyBackups.restore(game, backup, progress);
        if (!contains(game, backup)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.missing"));
        try (BackupTransaction undo = new BackupTransaction(game, "restore")) {
            undo.begin();
            Journal journal = load(game, backup);
            int restored = 0, removed = 0, kept = 0;
            for (Change change : journal.changes()) {
                MigrationProgress.checkCancelled();
                if (change.number() % 32 == 0)
                    MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.restoring"),
                        change.number(), journal.changes().size());
                if (protectedSave(change.path()) || !undo.stageInverse(backup, change)) {
                    undo.verifyOriginal(backup, change);
                    kept++;
                } else if (change.addition()) removed++;
                else restored++;
            }
            // Recheck the selected point after staging. No intervening replacement
            // can authorize a different set of operations.
            if (!contains(game, backup)) throw invalid();
            Observation reviewed = observe(backup, true);
            if (!journal.equals(reviewed.journal())) throw invalid();
            List<String> notes = reviewed.treeNotes();
            undo.commit(progress);
            if (reviewed.interrupted()) Files.createFile(undo.checkTarget(backup.resolve("complete")));
            return new Result(restored, removed, kept, notes, undo.dir);
        }
    }
}
