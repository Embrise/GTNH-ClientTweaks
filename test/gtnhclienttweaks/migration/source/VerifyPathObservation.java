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
                    long beforeFresh = src.metadataChecks, beforeFreshLeaves = src.freshLeafChecks;
                    begin = System.nanoTime();
                    Map<String,String> fresh = src.freshStamps(files);
                    long freshChecks = src.metadataChecks - beforeFresh;
                    check(!fresh.get(first).equals(original), "Execution must see actual changed attributes in the same DataSource");
                    check(src.observedCurrentStamp(first).equals(original), "Preview observation remains frozen");
                    long freshLeafChecks = src.freshLeafChecks - beforeFreshLeaves;
                    check(fresh.size() == n && freshChecks <= n + 2L * (n / 40 + 12),
                        "Fresh sweep observes every leaf and revalidates directories before publishing");
                    check(freshLeafChecks == (trusted ? 0 : n), "Ordinary metadata leaves may omit only redundant real-path resolution");
                    long freshNanos = System.nanoTime() - begin;
                    Files.write(source.resolve(first), new byte[]{1});
                    System.out.printf(Locale.ROOT, "Path observations %,d files: preview %,d checks (leaf %,d) %.3fs; fresh %,d observations (leaf real paths %,d) %.3fs%n",
                        n, enumerated, leafChecks, previewNanos / 1e9, freshChecks, freshLeafChecks, freshNanos / 1e9);
                    if (n == 2800) {
                        long beforeTree = src.metadataChecks;
                        Map<String,List<Long>> previewTree = src.previewTreeStamps(MAP);
                        check(previewTree.size() == n && previewTree.get(first).get(0) == 1
                            && src.metadataChecks - beforeTree <= directoryBudget + leafChecks,
                            "Complete world preview takes the same bounded metadata-only path");
                        beforeTree = src.metadataChecks;
                        long beforeLeaves = src.previewLeafChecks;
                        Map<String,List<Long>> tree = src.completeTreeStamps(MAP);
                        check(tree.equals(previewTree) && src.metadataChecks - beforeTree <= directoryBudget + leafChecks
                            && src.previewLeafChecks - beforeLeaves == leafChecks,
                            "Actual complete-tree verification makes a new complete metadata traversal");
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
            verifyOrdinaryBoundary(temp.resolve("ordinary-boundary"));
            verifySweepEnd(temp.resolve("sweep-end"));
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

    /** Actual local provider: ordinary paths take the fresh attribute route; a persistent
     * substitution even above the selected root and Windows short aliases retain strict checking. */
    private static void verifyOrdinaryBoundary(Path temp) throws Exception {
        if (!DataSource.nativeWindows(temp, temp)) return;
        Path parent = Files.createDirectories(temp.resolve("normal-parent"));
        Path source = Files.createDirectory(parent.resolve("game"));
        Path real = Files.createDirectories(source.resolve("ShortNameFixtureLong"));
        Path leaf = Files.write(real.resolve("tile.png"), new byte[]{4});
        DataSource.RootBoundary boundary = new DataSource.RootBoundary(source);
        check(boundary.check(leaf).equals(leaf) && boundary.plainChecks == 1 && boundary.strictChecks == 0,
            "Ordinary real native path should not duplicate canonical resolution");
        check(boundary.check(source.resolve("not-created/next.png")).equals(source.resolve("not-created/next.png"))
            && boundary.plainChecks == 2, "A missing ordinary target is checked without creating it");
        Path shortAlias = source.resolve("SHORTN~1/tile.png");
        if (Files.isRegularFile(shortAlias) && !shortAlias.toRealPath().equals(shortAlias)) {
            try { boundary.check(shortAlias); throw new AssertionError("8.3 alias was accepted as the exact path"); }
            catch (IOException expected) { }
            check(boundary.plainChecks == 2 && boundary.strictChecks > 0, "Short alias must use real-path validation");
        } else System.out.println("Short-name alias fixture unavailable on this volume");

        Path foreign = Files.createDirectories(temp.resolve("foreign-parent/game/ShortNameFixtureLong"));
        Files.write(foreign.resolve("tile.png"), new byte[]{9});
        try (DataSource.DirDataSource ds = new DataSource.DirDataSource(source, "ordinary", "")) {
            Path moved = temp.resolve("original-parent");
            Files.move(parent, moved);
            if (link(parent, temp.resolve("foreign-parent"))) try {
                try { ds.readFile("ShortNameFixtureLong/tile.png"); throw new AssertionError("Redirected root ancestor was read"); }
                catch (IOException expected) { }
                try { boundary.check(source.resolve("new.png")); throw new AssertionError("Redirected root ancestor accepted a new target"); }
                catch (IOException expected) { }
                check(Files.readAllBytes(foreign.resolve("tile.png"))[0] == 9
                    && Files.readAllBytes(moved.resolve("game/ShortNameFixtureLong/tile.png"))[0] == 4,
                    "Redirected native root must not change either instance");
            } finally { Files.delete(parent); }
        }
        System.out.println("Ordinary native guard: short-name fallback and root-ancestor substitution checked");
    }

    private static void verifySweepEnd(Path temp) throws Exception {
        Path source = Files.createDirectories(temp.resolve("source"));
        Path parent = Files.createDirectories(source.resolve("region"));
        Path destination = temp.resolve("moved-region");
        Files.write(parent.resolve("a.png"), new byte[]{1});
        Files.write(parent.resolve("b.png"), new byte[]{2});
        Path probe = temp.resolve("probe");
        if (!link(probe, parent)) return;
        Files.delete(probe);
        boolean[] changed = {false};
        try (DataSource.DirDataSource ds = new DataSource.DirDataSource(source, "fresh", "")) {
            Iterable<String> paths = () -> new Iterator<String>() {
                int i;
                public boolean hasNext() { return i < 2; }
                public String next() {
                    if (i++ == 0) return "region/a.png";
                    try {
                        Files.move(parent, destination);
                        if (!link(parent, destination)) throw new IOException("Previously supported link failed");
                        changed[0] = true;
                    } catch (Exception failure) { throw new AssertionError(failure); }
                    return "region/b.png";
                }
            };
            try { ds.freshStamps(paths); throw new AssertionError("Fresh sweep published a redirected cached directory"); }
            catch (IOException expected) { }
            check(changed[0] && Files.readAllBytes(destination.resolve("b.png"))[0] == 2,
                "Final sweep checks a directory observed earlier, not stale authorization");
        } finally { if (changed[0]) Files.delete(parent); }
    }

}
