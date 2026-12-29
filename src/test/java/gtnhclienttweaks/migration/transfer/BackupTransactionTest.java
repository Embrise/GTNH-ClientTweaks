package gtnhclienttweaks.migration.transfer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BackupTransactionTest {
    @Test void restoreKeepsLaterEditsAndCanItselfBeUndone(@TempDir Path game) throws IOException {
        Path first = Files.write(game.resolve("servers.dat"), new byte[]{1});
        Path second = Files.write(game.resolve("options.txt"), new byte[]{2});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(first, new byte[]{3});
            tx.write(second, new byte[]{4});
            tx.commit(null);
            backup = tx.dir;
        }
        assertTrue(BackupCatalog.list(game).contains(backup));
        assertFalse(BackupCatalog.inspect(backup).invalid);
        Files.write(second, new byte[]{5});
        BackupRestore.RestoreResult restored = BackupRestore.restoreResult(game, backup, null);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
        BackupRestore.restore(game, restored.undoBackup);
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
    }

    @Test void changedSecondTargetRollsBackFirstWrite(@TempDir Path game) throws IOException {
        Path first = Files.write(game.resolve("servers.dat"), new byte[]{1});
        Path second = Files.write(game.resolve("options.txt"), new byte[]{2});
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(first, new byte[]{3});
            tx.write(second, new byte[]{4});
            Files.write(second, new byte[]{5});
            assertThrows(IOException.class, () -> tx.commit(null));
            assertTrue(Files.exists(tx.dir.resolve("rolled-back")));
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
            assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
        }
    }
}
