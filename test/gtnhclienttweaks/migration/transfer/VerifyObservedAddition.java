package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.source.DataSource;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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
                throw new AssertionError("Actual source transfer failure accepted by addition staging");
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

    public static void checkStreamFailures(Path root) throws IOException {
        for (String mode : Arrays.asList("short", "interrupted", "close")) {
            DataSource source = new DataSource() {
                public String displayName() { return "Fixture"; }
                public String subtitle() { return ""; }
                public boolean exists(String path) { return true; }
                public List<String> listChildren(String path) { return Collections.emptyList(); }
                public List<String> listFilesRecursive(String path) { return Collections.emptyList(); }
                public byte[] readFile(String path) { throw new AssertionError("Must stream"); }
                public long size(String path) { return "short".equals(mode) ? 4 : 3; }
                public long lastModified(String path) { return 1; }
                public InputStream stream(String path) {
                    if ("interrupted".equals(mode)) return new InputStream() {
                        public int read() throws IOException { throw new InterruptedIOException("Fixture read"); }
                    };
                    return new ByteArrayInputStream(new byte[]{1, 2, 3}) {
                        public void close() throws IOException {
                            if ("close".equals(mode)) throw new IOException("Fixture close");
                        }
                    };
                }
                public void close() {}
            };
            checkCorrupt(source, "screenshots/a.png", root.resolve("addition-" + mode));
        }
    }

}
