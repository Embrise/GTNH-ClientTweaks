import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.model.MigrationItem;
import java.io.IOException;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BiConsumer;

/** Synthetic deep backup enumeration, exact fresh metadata and transaction revalidation. */
public final class VerifyBackupPathPerformance {
    public static void run() throws Exception {
        Path game = Files.createTempDirectory("backup-path-walk");
        try {
            Path backup = Files.createDirectories(game.resolve("clienttweaks/backups/20250101-000001"));
            Path deep = Files.createDirectories(backup.resolve("journeymap/data/mp/Server/day/0/0/0/0"));
            int count = 256;
            long expected = 0;
            for (int i = 0; i < count; i++) {
                Files.write(deep.resolve("tile-" + i + ".png"), new byte[i + 1]);
                expected += i + 1;
            }
            Method walk = BackupTransaction.class.getDeclaredMethod("walkOwnedFiles", Path.class, Path.class,
                int.class, BiConsumer.class);
            walk.setAccessible(true);
            int[] seen = {0};
            long[] bytes = {0};
            BiConsumer<Path,BasicFileAttributes> visitor = (p, attrs) -> {
                if (!attrs.isRegularFile()) throw new AssertionError("Walk emitted nonfile");
                seen[0]++;
                bytes[0] += attrs.size();
            };
            walk.invoke(null, backup.getParent(), backup, 16, visitor);
            if (seen[0] != count || bytes[0] != expected) throw new AssertionError("Walk lost attributes");
            BackupTransaction.BackupInfo info = BackupTransaction.inspect(backup);
            if (!info.readable || info.overwrittenCount != count || info.backupBytes != expected)
                throw new AssertionError("Summary differs from walk attributes");
            Files.write(deep.resolve("tile-0.png"), new byte[13]);
            if (BackupTransaction.inspect(backup).backupBytes != expected + 12)
                throw new AssertionError("Summary used stale metadata");
            Path file = game.resolve("options.txt");
            Files.write(file, new byte[]{1});
            Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
            ctor.setAccessible(true);
            Method write = BackupTransaction.class.getDeclaredMethod("write", Path.class, byte[].class);
            Method commit = BackupTransaction.class.getDeclaredMethod("commit", MigrationItem.ProgressListener.class);
            write.setAccessible(true);
            commit.setAccessible(true);
            try (BackupTransaction tx = ctor.newInstance(game, "performance-test")) {
                write.invoke(tx, file, new byte[]{2});
                MigrationItem.ProgressListener listener = message -> {
                    try { Files.write(file, new byte[]{3}); }
                    catch (IOException e) { throw new RuntimeException(e); }
                };
                try {
                    commit.invoke(tx, listener);
                    throw new AssertionError("Commit reused old destination authorization");
                } catch (InvocationTargetException expectedFailure) {
                    if (!(expectedFailure.getCause() instanceof IOException)) throw expectedFailure;
                }
            }
            if (!Arrays.equals(Files.readAllBytes(file), new byte[]{3}))
                throw new AssertionError("Concurrent original overwritten");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(game)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
