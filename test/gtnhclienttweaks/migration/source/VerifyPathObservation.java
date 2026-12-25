package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Metadata work must scale with the actual entries, not repeated ancestor walks. */
public final class VerifyPathObservation {
    private static final String MAP = "journeymap/data/mp/example/DIM0/day";
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void run() throws Exception {
        Path temp = Files.createTempDirectory("ct-metadata-regression");
        try {
            Path source = Files.createDirectory(temp.resolve("source"));
            Path target = Files.createDirectory(temp.resolve("target"));
            for (int n : new int[]{2800, 20000}) {
                for (int i = n == 2800 ? 0 : 2800; i < n; i++) {
                    Path file = source.resolve(MAP + "/region/" + i / 40 + "/" + i + ".png");
                    Files.createDirectories(file.getParent());
                    Files.write(file, new byte[]{1});
                }
                try (DataSource.DirDataSource src = new DataSource.DirDataSource(source, "source", "")) {
                    long begin = System.nanoTime();
                    List<String> files = src.listFilesRecursive(MAP);
                    check(files.size() == n, "All files observed");
                    long enumerated = src.metadataChecks;
                    boolean trusted = src.trustedPlainFiles();
                    long leafChecks = src.previewLeafChecks;
                    long directoryBudget = 2L * (n / 40 + 2);
                    check(leafChecks == (trusted ? 0 : n), "Only verified providers may elide regular leaf real-path checks");
                    check(enumerated <= directoryBudget + leafChecks, "Bounded pre/post directory verification: " + enumerated);
                    for (String path : files) {
                        check(src.observedFileStamp(path).get(0) == 1, "Observed size");
                        src.observedCurrentStamp(path);
                    }
                    check(src.metadataChecks == enumerated, "Statistics and initial stamps must not repeat real-path checks");
                    long previewNanos = System.nanoTime() - begin;
                    String first = files.get(0);
                    String original = src.observedCurrentStamp(first);
                    Files.write(source.resolve(first), new byte[]{1, 2});
                    long beforeFresh = src.metadataChecks;
                    begin = System.nanoTime();
                    Map<String,String> fresh = src.freshStamps(files);
                    long freshChecks = src.metadataChecks - beforeFresh;
                    check(!fresh.get(first).equals(original), "Execution must see actual changed attributes in the same DataSource");
                    check(src.observedCurrentStamp(first).equals(original), "Preview observation remains frozen");
                    check(fresh.size() == n && freshChecks <= n + n / 40 + 12, "Fresh sweep checks each leaf and ancestor once");
                    long freshNanos = System.nanoTime() - begin;
                    Files.write(source.resolve(first), new byte[]{1});
                    System.out.printf(Locale.ROOT, "Path observations %,d files: preview %,d checks (leaf %,d) %.3fs; fresh %,d checks %.3fs%n",
                        n, enumerated, leafChecks, previewNanos / 1e9, freshChecks, freshNanos / 1e9);
                    if (n == 2800) {
                        long beforeTree = src.metadataChecks;
                        Map<String,List<Long>> previewTree = src.previewTreeStamps(MAP);
                        check(previewTree.size() == n && previewTree.get(first).get(0) == 1
                            && src.metadataChecks - beforeTree <= directoryBudget + leafChecks,
                            "Complete world preview takes the same bounded metadata-only path");
                        beforeTree = src.metadataChecks;
                        Map<String,List<Long>> tree = src.completeTreeStamps(MAP);
                        check(tree.equals(previewTree) && src.metadataChecks - beforeTree >= n,
                            "Actual complete-tree verification independently checks every leaf");
                        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target,
                            "", "2.9.3", message -> {});
                        check(preview.items.stream().anyMatch(item -> item.category == MigrationItem.Category.JM_MP
                            && item.files.size() == n && item.bytes == n), "Actual preview retains all files and correct size");
                    }
                    Thread.currentThread().interrupt();
                    try {
                        src.freshStamps(files);
                        throw new AssertionError("Cancellation must interrupt a metadata sweep");
                    } catch (MigrationProgress.CancelledException expected) {
                        // Intentional cancellation, restore the test thread before cleanup.
                    } finally { Thread.interrupted(); }
                }
            }
            verifyLinks(temp.resolve("links"));
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }

    private static boolean link(Path alias, Path target) throws Exception {
        try {
            Files.createSymbolicLink(alias, target);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            if (System.getProperty("os.name", "").startsWith("Windows")) {
                Process process = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                    alias.toString(), target.toString()).redirectErrorStream(true).start();
                try (java.io.InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[1024];
                    while (in.read(buffer) >= 0) { }
                }
                if (process.waitFor() == 0) return true;
            }
            System.out.println("Path observation junction/link fixture unavailable");
            return false;
        }
    }

    private static void verifyLinks(Path temp) throws Exception {
        Path source = Files.createDirectories(temp.resolve("source"));
        Path target = Files.createDirectories(temp.resolve("target"));
        String parent = MAP + "/inside", path = parent + "/tile.png";
        Path original = Files.createDirectories(source.resolve(parent));
        Path moved = source.resolve("same-root-sibling");
        Files.write(source.resolve(path), new byte[]{1});
        Path alias = temp.resolve("selected-root-alias");
        if (link(alias, source)) try {
            try (DataSource.DirDataSource linked = new DataSource.DirDataSource(alias, "alias", "")) {
                check(linked.listFilesRecursive("").contains(path), "Explicit selected root alias may be traversed");
                check(linked.freshStamps(Collections.singletonList(path)).size() == 1, "Explicit root alias fresh stamp");
            }
        } finally { Files.delete(alias); }

        DataSource.PathObservation missing = new DataSource.PathObservation(target);
        Path appeared = target.resolve("absent/a.png");
        check(missing.attributes(appeared) == null, "Missing target ancestor is absent");
        Files.createDirectories(appeared.getParent());
        Files.write(appeared, new byte[]{7});
        check(new DataSource.PathObservation(target).attributes(appeared).size() == 1,
            "A different execution observation must not cache prior absence");

        try (DataSource.DirDataSource src = new DataSource.DirDataSource(source, "source", "")) {
            check(src.listFilesRecursive(MAP).contains(path), "Initial observation includes original leaf");
            String stamp = src.observedCurrentStamp(path);
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target,
                "", "2.9.3", message -> {});
            MigrationItem map = preview.items.stream().filter(item -> item.category == MigrationItem.Category.JM_MP).findFirst().get();
            if (map.hasRisk()) map.acceptRisk(); else map.choose(true);
            Files.move(original, moved);
            if (link(original, moved)) try {
                // Same bytes, size and mtime, but the old directory is now a junction/link to another directory.
                check(src.observedCurrentStamp(path).equals(stamp), "Initial observation is a snapshot, not a permission");
                try {
                    src.freshStamps(Collections.singletonList(path));
                    throw new AssertionError("Fresh metadata must reject a substituted same-root link");
                } catch (IOException expected) { }
                List<String> errors = new ArrayList<>();
                check(src.listFilesRecursive(MAP, errors::add).isEmpty() && !errors.isEmpty(),
                    "Walker must reject the substituted subtree and report the failure");
                try {
                    src.completeTreeStamps(MAP);
                    throw new AssertionError("Complete-tree verification cannot ignore that subtree");
                } catch (IOException expected) { }
                try {
                    preview.importInto(target, "", "2.9.3", new MigrationPlan(preview.items, false), message -> {});
                    throw new AssertionError("Reviewed import accepted a changed source path");
                } catch (IOException expected) { }
                check(!Files.exists(target.resolve(path)), "No file was imported through a substituted source path");
                check(Files.readAllBytes(moved.resolve("tile.png"))[0] == 1, "Source data unchanged");
                System.out.println("Path observation: selected root alias and same-root substitution checked");
            } finally { Files.delete(original); }
        }
    }

}
