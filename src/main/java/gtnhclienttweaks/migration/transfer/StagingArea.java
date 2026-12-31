package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/** One writer per instance. Only owned, unpublished staging directories may be reclaimed. */
final class StagingArea implements AutoCloseable {
    private static final String OWNER = ".clienttweaks-staging-v1";
    private final FileChannel lock;
    final Path dir;
    private final Path ownedRealDirectory;

    static void managed(Path root, Path folder) throws IOException {
        Files.createDirectories(root);
        Path base = root.toRealPath();
        for (Path p : new Path[]{folder.getParent(), folder}) {
            if (Files.isSymbolicLink(p)) throw invalid();
            Files.createDirectories(p);
            if (!p.toRealPath().equals(base.resolve(root.relativize(p)))) throw invalid();
        }
    }

    private static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidTarget"));
    }

    StagingArea(Path root) throws IOException {
        Path temp = ClientTweaksPaths.temp(root);
        managed(root, temp);
        lock = FileChannel.open(temp.resolve("writer.lock"), StandardOpenOption.CREATE,
            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            try {
                if (lock.tryLock() == null) throw busy();
            } catch (OverlappingFileLockException e) { throw busy(); }
            try (DirectoryStream<Path> abandoned = Files.newDirectoryStream(temp, "txn-*")) {
                for (Path p : abandoned) {
                    if (!p.getFileName().toString().matches("txn-[0-9]+")
                            || !Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                            || !Files.isRegularFile(p.resolve(OWNER), LinkOption.NOFOLLOW_LINKS)) continue;
                    clean(p);
                }
            }
            dir = Files.createTempDirectory(temp, "txn-");
            Files.createFile(dir.resolve(OWNER));
            ownedRealDirectory = dir.toRealPath();
        } catch (IOException | RuntimeException e) {
            lock.close();
            throw e;
        }
    }

    private static IOException busy() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.busy"));
    }

    private static void clean(Path folder) {
        try {
            Path parent = folder.getParent().toRealPath();
            Files.walkFileTree(folder, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    if (!dir.toRealPath().equals(parent.resolve(folder.getParent().relativize(dir)))) throw invalid();
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (!file.equals(folder.resolve(OWNER))) Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                    if (error != null) throw error;
                    if (dir.equals(folder)) Files.deleteIfExists(folder.resolve(OWNER));
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) {
            System.err.println("[GTNH-ClientTweaks] Staging cleanup deferred: " + ex);
        }
    }

    @Override public void close() throws IOException {
        try {
            // The root or an intermediate directory may have been durably redirected while
            // the transaction was running. Never guess which other staging folder to clean.
            if (dir.toRealPath().equals(ownedRealDirectory)
                    && Files.isRegularFile(dir.resolve(OWNER), LinkOption.NOFOLLOW_LINKS)) clean(dir);
            else System.err.println("[GTNH-ClientTweaks] Staging cleanup deferred: ownership path changed");
        } catch (IOException unavailable) {
            System.err.println("[GTNH-ClientTweaks] Staging cleanup deferred: " + unavailable);
        } finally { lock.close(); }
    }
}
