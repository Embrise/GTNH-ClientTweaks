package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.source.DataSource;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** A corrupt actual stored ZIP entry must not publish a partial addition or replace an existing target. */
public final class VerifyObservedAddition {
    public static void checkCorrupt(DataSource source, String path, Path game) throws IOException {
        Files.createDirectory(game);
        Path target = game.resolve(path);
        Files.createDirectories(target.getParent());
        byte[] foreign = {9, 8}, replacement = {1, 2, 3};
        Files.write(target, foreign);
        Path recovery;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            if (tx.copyNewIfAbsent(target, source, path) || !Arrays.equals(Files.readAllBytes(target), foreign))
                throw new AssertionError("Existing target must not open corrupt source or be changed");
            Files.delete(target); // A separate, synthetic caller clears its own original.
            try {
                tx.copyNewIfAbsent(target, source, path);
                throw new AssertionError("Actual source CRC failure accepted by addition staging");
            } catch (IOException expected) { }
            if (Files.exists(target)) throw new AssertionError("Partial addition escaped staging");
            // Prove the partial private anchor was actually removed and not registered.
            tx.writeNew(target, new ByteArrayInputStream(replacement));
            tx.commit(null);
            if (!Arrays.equals(Files.readAllBytes(target), replacement))
                throw new AssertionError("Safe retry after observed transfer failure did not publish");
            recovery = tx.dir;
        }
        BackupTransaction.restore(game, recovery);
        if (Files.exists(target)) throw new AssertionError("Normal owner restore failed after retry");
    }
}
