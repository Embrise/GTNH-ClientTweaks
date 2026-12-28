import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual transaction progress: one denominator, confirmed actions only, non-critical observer. */
public final class VerifyCommitProgress {
    public static void run() throws Exception {
        Path temp = Files.createTempDirectory("commit-progress");
        try {
            successful(temp.resolve("mixed"), true);
            successful(temp.resolve("world-only"), false);
            noChanges(temp.resolve("no-changes"));
            if (java.io.File.separatorChar == '\\') {
                windowsLockedBackup(temp.resolve("released-lock"), "release");
                windowsLockedBackup(temp.resolve("persistent-lock"), "permanent");
                windowsLockedBackup(temp.resolve("interrupted-lock"), "interrupt");
            }
            failed(temp.resolve("rollback"), false);
            failed(temp.resolve("partial-world"), true);
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static BackupTransaction transaction(Path game) throws Exception {
        Files.createDirectories(game);
        Constructor<BackupTransaction> c = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        c.setAccessible(true);
        return c.newInstance(game, "commit-progress-test");
    }

    private static Method method(String name, Class<?>... types) throws Exception {
        Method m = BackupTransaction.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m;
    }

    private static void write(BackupTransaction tx, Path file, String data) throws Exception {
        method("write", Path.class, byte[].class).invoke(tx, file, data.getBytes(StandardCharsets.UTF_8));
    }

    private static void add(BackupTransaction tx, Path file) throws Exception {
        method("writeNew", Path.class, java.io.InputStream.class).invoke(tx, file,
            new ByteArrayInputStream(new byte[]{7}));
    }

    private static void tree(BackupTransaction tx) throws Exception {
        Path staged = (Path) method("newTree", String.class).invoke(tx, "saves/ProgressWorld");
        Files.write(staged.resolve("level.dat"), new byte[]{9});
    }

    private static void commit(BackupTransaction tx, MigrationItem.ProgressListener progress) throws Exception {
        method("commit", MigrationItem.ProgressListener.class).invoke(tx, progress);
    }

    private static Path published(BackupTransaction tx) {
        try {
            Field field = BackupTransaction.class.getDeclaredField("dir");
            field.setAccessible(true);
            return (Path) field.get(tx);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static String read(Path file) {
        try { return new String(Files.readAllBytes(file), StandardCharsets.UTF_8); }
        catch (IOException failure) { throw new AssertionError(failure); }
    }

    private static void successful(Path game, boolean mixed) throws Exception {
        List<String> events = new ArrayList<>();
        Path option = game.resolve("options.txt"), shot = game.resolve("screenshots/new.png");
        Path world = game.resolve("saves/ProgressWorld/level.dat");
        try (BackupTransaction tx = transaction(game)) {
            if (mixed) {
                Files.write(option, "gamma:0.1".getBytes(StandardCharsets.UTF_8));
                write(tx, option, "gamma:0.2");
                add(tx, shot);
            }
            tree(tx);
            final int expectedTotal = mixed ? 5 : 3;
            commit(tx, new MigrationItem.ProgressListener() {
                @Override public void onProgress(String message) { throw new AssertionError("Expected counted legacy callback"); }
                @Override public void onProgress(String message, int current, int total) {
                    events.add("L" + current + "/" + total);
                }
                @Override public void onCommitProgress(String message, int current, int total) {
                    events.add("T" + current + "/" + total);
                    check(message != null && !message.isEmpty() && total == expectedTotal && current < total,
                        "Typed progress must not invent the final success action");
                    Path backup = published(tx);
                    check(current == 0 ? backup == null : backup != null && Files.isRegularFile(backup.resolve("manifest.json")),
                        "Backup count must follow actual publication");
                    if (backup != null) check(!Files.exists(backup.resolve("complete")), "Completion must await whole worker success");
                    if (mixed) {
                        check(read(option).equals(current >= 2 ? "gamma:0.2" : "gamma:0.1"), "File count preceded actual write");
                        check(Files.exists(shot) == (current >= 3), "Addition count preceded actual publication");
                    }
                    check(Files.isRegularFile(world) == (current == total - 1), "World count preceded actual move");
                    if (current == total - 1) check(Files.isRegularFile(backup.resolve("tree-0.moved")), "World marker not committed yet");
                    // This is a deliberately failing optional observer, not a legacy fault injection.
                    throw new IllegalStateException("non-critical observer failure");
                }
            });
            check(Files.isRegularFile(published(tx).resolve("complete")), "Successful transaction never marked complete");
        }
        List<String> expected = mixed
            ? Arrays.asList("T0/5", "T1/5", "L0/2", "T2/5", "L1/2", "T3/5", "L2/2", "T4/5", "L1/1")
            : Arrays.asList("T0/3", "T1/3", "T2/3", "L1/1");
        check(events.equals(expected), "Typed/legacy progress order changed: " + events);
    }

    // Actual Windows sharing violation on a file within the unpublished directory,
    // not an injected exception or simulated filesystem. All data is synthetic.
    private static void windowsLockedBackup(Path game, String scenario) throws Exception {
        Files.createDirectories(game);
        Path option = game.resolve("options.txt");
        Files.write(option, "gamma:0.1".getBytes(StandardCharsets.UTF_8));
        OpenOption noDelete = (OpenOption) Class.forName("com.sun.nio.file.ExtendedOpenOption")
            .getField("NOSHARE_DELETE").get(null);
        Path recovery;
        try (BackupTransaction tx = transaction(game)) {
            write(tx, option, "gamma:0.2");
            Field work = BackupTransaction.class.getDeclaredField("work");
            work.setAccessible(true);
            Path staged = ((Path) work.get(tx)).resolve("backup/files/options.txt");
            java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicBoolean interrupted = new java.util.concurrent.atomic.AtomicBoolean();
            Thread worker = new Thread(() -> {
                try { commit(tx, null); }
                catch (Throwable e) {
                    failure.set(e instanceof InvocationTargetException ? e.getCause() : e);
                    interrupted.set(Thread.currentThread().isInterrupted());
                }
            });
            try (java.nio.channels.FileChannel lock = java.nio.channels.FileChannel.open(staged,
                    StandardOpenOption.READ, noDelete)) {
                worker.start();
                try {
                    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
                    while (worker.isAlive() && worker.getState() != Thread.State.TIMED_WAITING
                            && System.nanoTime() < deadline) Thread.sleep(5);
                    if (worker.getState() != Thread.State.TIMED_WAITING)
                        throw new AssertionError("Windows backup publication did not wait on sharing violation", failure.get());
                    check(read(option).equals("gamma:0.1") && published(tx) == null,
                        "Game data changed before backup publication");
                    if ("interrupt".equals(scenario)) worker.interrupt();
                    if (!"release".equals(scenario)) {
                        worker.join(5000);
                        check(!worker.isAlive(), "Locked publication did not terminate");
                    }
                } finally {
                    if (Thread.currentThread().isInterrupted()) worker.interrupt();
                }
            } finally {
                worker.join(5000);
                if (worker.isAlive()) {
                    worker.interrupt();
                    worker.join();
                    throw new AssertionError("Publication worker did not terminate");
                }
            }
            recovery = published(tx);
            if ("release".equals(scenario)) {
                if (failure.get() != null) throw new AssertionError("Released backup lock not recovered", failure.get());
                check(read(option).equals("gamma:0.2") && recovery != null
                    && Files.isRegularFile(recovery.resolve("complete")), "Released backup lock lost recovery data");
            } else {
                check(failure.get() instanceof IOException && recovery == null
                    && read(option).equals("gamma:0.1") && BackupTransaction.list(game).isEmpty(),
                    "Failed backup publication touched target or claimed success");
                if ("interrupt".equals(scenario)) check(failure.get() instanceof java.io.InterruptedIOException
                    && interrupted.get(), "Interrupted publication did not preserve interrupt");
                else check(failure.get() instanceof AccessDeniedException, "Persistent lock concealed access failure");
            }
        }
        if (recovery != null) {
            BackupTransaction.restore(game, recovery);
            check(read(option).equals("gamma:0.1"), "Restoration after released backup lock failed");
        }
        System.out.println("Windows backup directory sharing violation: " + scenario);
    }

    private static void noChanges(Path game) throws Exception {
        try (BackupTransaction tx = transaction(game)) {
            commit(tx, new MigrationItem.ProgressListener() {
                @Override public void onProgress(String message) { throw new AssertionError("Empty transaction reported file work"); }
                @Override public void onCommitProgress(String m, int c, int t) { throw new AssertionError("Empty transaction reported commit work"); }
            });
            check(published(tx) == null && !Files.exists(game.resolve("clienttweaks")), "Empty transaction wrote data");
        }
    }

    private static void failed(Path game, boolean partialWorld) throws Exception {
        Path option = game.resolve("options.txt"), shot = game.resolve("screenshots/blocked.png");
        List<String> typed = new ArrayList<>();
        int[] legacy = {0};
        try (BackupTransaction tx = transaction(game)) {
            Files.write(option, "gamma:0.1".getBytes(StandardCharsets.UTF_8));
            write(tx, option, "gamma:0.2");
            if (partialWorld) tree(tx); else add(tx, shot);
            try {
                commit(tx, new MigrationItem.ProgressListener() {
                    @Override public void onProgress(String message) { throw new AssertionError("Expected counted legacy callback"); }
                    @Override public void onProgress(String message, int current, int total) {
                        if (++legacy[0] == (partialWorld ? 3 : 2)) throw new IllegalStateException("legacy injected fault");
                    }
                    @Override public void onCommitProgress(String message, int current, int total) {
                        typed.add(current + "/" + total);
                        if (current < 0) {
                            check(total == 0 && read(option).equals("gamma:0.2"), "Recovery notification must precede rollback");
                            throw new IllegalStateException("recovery observer fault");
                        }
                    }
                });
                throw new AssertionError("Legacy callback fault did not propagate");
            } catch (InvocationTargetException expected) {
                check(expected.getCause() instanceof IOException, "Unexpected failure " + expected.getCause());
            }
            check(read(option).equals("gamma:0.1") && !Files.exists(shot), "Rollback did not preserve original bytes");
            Path backup = published(tx);
            check(backup != null && !Files.exists(backup.resolve("complete")), "Failed transaction reported complete");
            check(Files.exists(game.resolve("saves/ProgressWorld/level.dat")) == partialWorld, "Partial-world recovery semantics changed");
            check(Files.exists(backup.resolve("rolled-back")) != partialWorld, "Rollback publication state changed");
        }
        List<String> expected = partialWorld ? Arrays.asList("0/4", "1/4", "2/4", "3/4", "-1/0")
            : Arrays.asList("0/4", "1/4", "2/4", "-1/0");
        check(typed.equals(expected), "Failure showed false advancement or failed to reset: " + typed);
    }
}
