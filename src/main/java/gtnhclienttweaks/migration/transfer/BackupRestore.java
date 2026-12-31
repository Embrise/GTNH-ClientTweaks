package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.MigrationProgress;

import gtnhclienttweaks.common.L10n;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static gtnhclienttweaks.migration.transfer.BackupCatalog.*;

/** Restores only unchanged targets and journals the inverse operation. */
public final class BackupRestore {
    private BackupRestore() {}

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
        verifyTerminalMarkers(backup);
        try (BackupTransaction undo = new BackupTransaction(game, "restore")) {
            undo.begin();
            if (!contains(game, backup)) throw invalid();
            verifyTerminalMarkers(backup);
            if (isLegacy(backup)) {
                String summary = restoreLegacy(game, backup, undo, progress);
                return new RestoreResult(summary, undo.dir);
            }
            int restored = 0, removed = 0, kept = 0;
            List<Change> original = undo.readChanges(backup);
            for (Change c : original) {
                int done = kept + restored + removed;
                if (progress != null && done % 32 == 0)
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.worker.restoring"), done, original.size());
                if (protectedSave(c.rel) || !undo.stageInverse(backup, c)) {
                    undo.verifyKeptOriginal(backup, c);
                    kept++;
                } else if (ABSENT.equals(c.before)) removed++;
                else restored++;
            }
            boolean recovery = interrupted(backup);
            undo.commit(progress);
            if (recovery) Files.createFile(undo.checkTarget(backup.resolve("complete")));
            String result = L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
            List<String> treeNotes = BackupInspection.treeNotes(backup);
            return new RestoreResult(treeNotes.isEmpty() ? result : result + " " + String.join(" ", treeNotes), undo.dir);
        }
    }

    private static String restoreLegacy(Path game, Path backup, BackupTransaction undo,
            MigrationProgress.Listener progress) throws IOException {
        int restored = 0, removed = 0, kept = 0;
        Path journal = backup.resolve(JOURNAL);
        for (Path from : ownedFiles(game, backup, Integer.MAX_VALUE)) {
            if (from.equals(journal)) continue;
            Path rel = backup.relativize(from);
            if (protectedSave(rel)) {
                kept++;
                continue;
            }
            Path dest = game.resolve(rel);
            undo.validateTarget(dest);
            try (InputStream in = Files.newInputStream(undo.checkTarget(from))) {
                if (Files.notExists(dest, LinkOption.NOFOLLOW_LINKS)) undo.writeNew(dest, in);
                else undo.write(dest, in);
            }
            restored++;
        }
        undo.checkTarget(journal);
        if (Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int sep = line.indexOf('\t');
                    if (sep < 1) continue;
                    String name = line.substring(sep+1).replace((char) 92, '/');
                    Path rel = manifestPath(name);
                    Path path = game.resolve(rel);
                    undo.validateTarget(path);
                    if (!Files.isRegularFile(path)) continue;
                    // A played save can have both changed and unchanged regions. Never split it on undo.
                    if (protectedSave(rel)) {
                        kept++;
                        continue;
                    }
                    if (!BackupTransaction.digest(path).equals(line.substring(0, sep))) { kept++; continue; }
                    undo.remove(path);
                    removed++;
                }
            }
        }
        undo.commit(progress);
        return L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
    }
}
