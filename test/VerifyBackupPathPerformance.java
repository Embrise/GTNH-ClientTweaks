import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.DataSource;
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
            verifyBatch(game.resolve("batch"), ctor, commit);
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(game)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
    /** Exercise actual owned-add publication and the same format-2 removal/commit routines
     * used by public restore; no elapsed-time assertion or product instrumentation. */
    private static void verifyBatch(Path game, Constructor<BackupTransaction> ctor, Method commit) throws Exception {
        Files.createDirectories(game);
        game = game.toRealPath();
        int count = 64;
        List<Path> files = new ArrayList<>();
        Field boundaryField = BackupTransaction.class.getDeclaredField("boundary");
        Field directoryField = BackupTransaction.class.getDeclaredField("dir");
        Field plain = DataSource.RootBoundary.class.getDeclaredField("plainChecks");
        Field strict = DataSource.RootBoundary.class.getDeclaredField("strictChecks");
        for (Field field : Arrays.asList(boundaryField, directoryField, plain, strict)) field.setAccessible(true);
        Method add = BackupTransaction.class.getDeclaredMethod("writeNew", Path.class, java.io.InputStream.class);
        Method remove = BackupTransaction.class.getDeclaredMethod("stageRestoreRemoval", Path.class, Path.class);
        add.setAccessible(true);
        remove.setAccessible(true);
        boolean ordinary = DataSource.nativeWindows(game, game) && game.getRoot() != null
            && game.getRoot().toString().matches("[A-Za-z]:\\\\") && game.toString().indexOf('~') < 0;
        for (Path part : game) ordinary &= DataSource.portablePathSegment(part.toString());
        Path original;
        try (BackupTransaction tx = ctor.newInstance(game, "batch-import")) {
            Object guard = boundaryField.get(tx);
            for (int i = 0; i < count; i++) {
                Path file = game.resolve("journeymap/data/mp/Example/DIM0/day/region-" + i / 16 + "/tile-" + i + ".png");
                files.add(file);
                add.invoke(tx, file, new java.io.ByteArrayInputStream(new byte[]{(byte) i}));
            }
            if (ordinary) budget("stage", guard, plain, strict, 0, 0, count, 2, 4);
            long beforePlain = plain.getLong(guard), beforeStrict = strict.getLong(guard);
            commit.invoke(tx, (Object) null);
            if (ordinary) budget("publish", guard, plain, strict, beforePlain, beforeStrict, count, 3, 4);
            original = (Path) directoryField.get(tx);
        }
        for (int i = 0; i < count; i++) {
            Path file = files.get(i);
            if (Files.readAllBytes(file)[0] != (byte) i
                    || !Files.isSameFile(file, original.resolve("added").resolve(game.relativize(file))))
                throw new AssertionError("Batch publication lost bytes or recovery ownership");
        }
        // The public restore constructs a private undo transaction; exercising its real
        // stageRestoreRemoval + commit on a subset allows reading the existing instance counters.
        int half = count / 2;
        try (BackupTransaction undo = ctor.newInstance(game, "batch-restore")) {
            Object guard = boundaryField.get(undo);
            for (int i = 0; i < half; i++) {
                Path file = files.get(i), owner = original.resolve("added").resolve(game.relativize(file));
                if (!Boolean.TRUE.equals(remove.invoke(undo, file, owner)))
                    throw new AssertionError("Actual restore removal refused an owned addition");
            }
            if (ordinary) budget("restore stage", guard, plain, strict, 0, 0, half, 3, 4);
            long beforePlain = plain.getLong(guard), beforeStrict = strict.getLong(guard);
            commit.invoke(undo, (Object) null);
            if (ordinary) budget("restore publish", guard, plain, strict, beforePlain, beforeStrict, half, 4, 5);
        }
        for (int i = 0; i < count; i++) {
            if (Files.exists(files.get(i)) != (i >= half)) throw new AssertionError("Batch removal touched the wrong file");
        }
        // Also exercise the complete public format-2 restore entry, not just its internal batch.
        BackupTransaction.restore(game, original);
        for (Path file : files) if (Files.exists(file)) throw new AssertionError("Public restore did not remove remaining addition");

        // Existing-file replacements retain a private original inode; they still require only
        // a bounded number of cheap plain checks per changed file, never a deep strict walk.
        Method write = BackupTransaction.class.getDeclaredMethod("write", Path.class, byte[].class);
        write.setAccessible(true);
        int replacements = 32;
        Path folder = Files.createDirectories(game.resolve("screenshots/replacements"));
        try (BackupTransaction tx = ctor.newInstance(game, "batch-replace")) {
            Object guard = boundaryField.get(tx);
            for (int i = 0; i < replacements; i++) {
                Path file = folder.resolve("tile-" + i + ".png");
                Files.write(file, new byte[]{1});
                write.invoke(tx, file, new byte[]{2});
            }
            long beforePlain = plain.getLong(guard), beforeStrict = strict.getLong(guard);
            commit.invoke(tx, (Object) null);
            if (ordinary) budget("replace publish", guard, plain, strict, beforePlain, beforeStrict, replacements, 6, 9);
        }
        for (int i = 0; i < replacements; i++)
            if (Files.readAllBytes(folder.resolve("tile-" + i + ".png"))[0] != 2)
                throw new AssertionError("Ordinary batch replacement lost data");
    }

    private static void budget(String phase, Object guard, Field plain, Field strict, long beforePlain,
            long beforeStrict, int files, int minimumPerFile, int maximumPerFile) throws Exception {
        long p = plain.getLong(guard) - beforePlain, s = strict.getLong(guard) - beforeStrict;
        if (p < (long) files * minimumPerFile || p > (long) files * maximumPerFile + 12 || s > 4)
            throw new AssertionError(phase + " must not reintroduce per-file strict real-path walks: plain=" + p + " strict=" + s);
        System.out.printf(Locale.ROOT, "Batch path budget %s: %d files, %,d plain checks, %,d strict checks%n", phase, files, p, s);
    }

}
