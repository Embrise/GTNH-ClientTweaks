import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Count work at the import entry point, not machine-dependent wall-clock time. */
public final class VerifyTransferMetadataPerformance {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void run() throws Exception {
        Path root = Files.createTempDirectory("transfer-observed");
        try {
            Path source = Files.createDirectory(root.resolve("source"));
            Path target = Files.createDirectory(root.resolve("target"));
            String dir = "journeymap/data/mp/Example";
            String same = dir + "/same.png", added = dir + "/added.png";
            byte[] existing = {1, 2, 3}, newlyCopied = {4, 5, 6};
            Files.createDirectories(source.resolve(dir));
            Files.createDirectories(target.resolve(dir));
            Files.write(source.resolve(same), existing);
            Files.write(target.resolve(same), existing);
            Files.write(source.resolve(added), newlyCopied);
            long modified = 1700000000000L;
            Files.setLastModifiedTime(source.resolve(added), FileTime.fromMillis(modified));
            MigrationItem item = new MigrationItem(MigrationItem.Category.JM_MP, dir, "Example", null, "Example", false);
            item.worldId = "known-world";
            item.files.addAll(Arrays.asList(same, added));
            item.choose(true);
            int[] opened = {0, 0}, redundant = {0};
            try (DataSource src = counted(source, same, added, opened, redundant)) {
                MigrationReport report = MigrationEngine.executeImport(src, Collections.singletonList(item), target, "", m -> {});
                check(report.filesWritten == 1 && Arrays.equals(Files.readAllBytes(target.resolve(added)), newlyCopied)
                    && Files.getLastModifiedTime(target.resolve(added)).toMillis() == modified, "Real copy and source date preserved");
                check(opened[0] == 3 && opened[1] == 1 && redundant[0] == 0,
                    "Existing file checked before and after staging, then read once; missing file read once without separate metadata requests: "
                    + Arrays.toString(opened) + "/" + redundant[0]);
            }
            String existingShot = "screenshots/same.png", newShot = "screenshots/new.png";
            Files.createDirectories(source.resolve("screenshots"));
            Files.createDirectories(target.resolve("screenshots"));
            Files.write(source.resolve(existingShot), newlyCopied);
            Files.write(target.resolve(existingShot), existing);
            Files.write(source.resolve(newShot), newlyCopied);
            MigrationItem extra = MigrationItem.simple(MigrationItem.Category.SHOTS, "screenshots", "Screenshots");
            extra.files.addAll(Arrays.asList(existingShot, newShot));
            extra.choose(true);
            opened[0] = opened[1] = redundant[0] = 0;
            try (DataSource src = counted(source, existingShot, newShot, opened, redundant)) {
                MigrationReport report = MigrationEngine.executeImport(src, Collections.singletonList(extra), target, "", m -> {});
                check(report.filesWritten == 1 && Arrays.equals(Files.readAllBytes(target.resolve(newShot)), newlyCopied)
                    && Arrays.equals(Files.readAllBytes(target.resolve(existingShot)), existing), "Actual extra-file addition and no overwrite");
                check(opened[0] == 0 && opened[1] == 1 && redundant[0] == 0,
                    "Extra-file copy must observe once and never open occupied target's source: "
                    + Arrays.toString(opened) + "/" + redundant[0]);
            }
        } finally {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path p : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }

    private static DataSource counted(Path root, String same, String added, int[] opened, int[] redundant) {
        DataSource delegate = new DataSource.DirDataSource(root, "Test", "Test");
        return new DataSource() {
            public String displayName() { return delegate.displayName(); }
            public String subtitle() { return delegate.subtitle(); }
            public boolean exists(String path) { return delegate.exists(path); }
            public List<String> listChildren(String path) { return delegate.listChildren(path); }
            public List<String> listFilesRecursive(String path) { return delegate.listFilesRecursive(path); }
            public byte[] readFile(String path) throws IOException { redundant[0]++; return delegate.readFile(path); }
            public InputStream stream(String path) throws IOException { redundant[0]++; return delegate.stream(path); }
            public long size(String path) { redundant[0]++; return delegate.size(path); }
            public long lastModified(String path) { redundant[0]++; return delegate.lastModified(path); }
            public OpenedFile openObserved(String path) throws IOException {
                if (path.equals(same)) opened[0]++;
                else if (path.equals(added)) opened[1]++;
                return delegate.openObserved(path);
            }
            public void close() throws IOException { delegate.close(); }
        };
    }
}
