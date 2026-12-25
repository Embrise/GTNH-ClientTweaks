package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Preview metadata may be cheaper, but never publish observations from a failed subtree. */
public final class VerifyPreviewWalkSafety {
    private interface Action { void run() throws IOException; }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static void reject(Action action, String message) throws IOException {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError(message);
    }
    private static void put(Path file, byte... bytes) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }
    private static BasicFileAttributes attrs(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }
    private static boolean link(Path alias, Path target) throws Exception {
        try { Files.createSymbolicLink(alias, target); return true; }
        catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            // Windows supports directory junctions without the symlink privilege.
            if (Files.isDirectory(target) && System.getProperty("os.name", "").startsWith("Windows")) {
                Process process = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                    alias.toString(), target.toString()).redirectErrorStream(true).start();
                try (java.io.InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[1024]; while (in.read(buffer) != -1) { }
                }
                if (process.waitFor() == 0) return true;
            }
            System.out.println("Preview walk fixture skipped: link unavailable for " + alias.getFileName());
            return false;
        }
    }
    private static void world(Path source, String name) throws IOException {
        NbtIo.Compound root = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("LevelName", name); root.put("Data", data);
        put(source.resolve("saves/" + name + "/level.dat"), NbtIo.writeCompressed(root));
    }
    private static void existingLinks(Path temp) throws Exception {
        Path source = Files.createDirectories(temp.resolve("source")), target = Files.createDirectories(temp.resolve("target"));
        Path outside = Files.createDirectories(temp.resolve("outside")), inside = Files.createDirectories(source.resolve("stash"));
        put(inside.resolve("secret.png"), (byte) 11); put(outside.resolve("secret.png"), (byte) 12);
        put(source.resolve("resourcepacks/healthy/pack.mcmeta"), (byte) 1);
        put(source.resolve("resourcepacks/incomplete/pack.mcmeta"), (byte) 2);
        world(source, "Healthy"); world(source, "Incomplete");
        Path inAlias = source.resolve("resourcepacks/incomplete/linked"), outAlias = source.resolve("saves/Incomplete/linked");
        Path leaf = source.resolve("resourcepacks/leaf/linked.png"), explicit = temp.resolve("explicit-root");
        Files.createDirectories(leaf.getParent());
        put(leaf.resolveSibling("pack.mcmeta"), (byte) 3);
        boolean inCreated = false, outCreated = false, leafCreated = false, explicitCreated = false;
        try {
            inCreated = link(inAlias, inside);
            outCreated = link(outAlias, outside);
            leafCreated = link(leaf, outside.resolve("secret.png"));
            explicitCreated = link(explicit, source);
            if (System.getProperty("os.name", "").startsWith("Windows"))
                check(inCreated && outCreated && explicitCreated, "Windows directory junction fixture must be available");
            try (DataSource.DirDataSource src = new DataSource.DirDataSource(source, "source", "")) {
                List<String> errors = new ArrayList<>();
                List<String> files = src.listFilesRecursive("resourcepacks", errors::add);
                check(files.contains("resourcepacks/healthy/pack.mcmeta"), "Healthy sibling remains visible");
                check(files.stream().noneMatch(p -> p.contains("/linked/")), "Walk must not enumerate linked payload");
                if (inCreated) {
                    check(errors.contains("resourcepacks/incomplete/linked"), "Same-root directory junction cannot masquerade as a subtree");
                    reject(() -> src.previewTreeStamps("resourcepacks/incomplete"), "Strict preview must reject incomplete pack");
                }
                if (outCreated) {
                    reject(() -> src.previewTreeStamps("saves/Incomplete"), "Strict preview must reject external world attachment");
                    reject(() -> src.completeTreeStamps("saves/Incomplete"), "Execution must reject external world attachment");
                }
                if (leafCreated) {
                    check(!files.contains("resourcepacks/leaf/linked.png") && errors.contains("resourcepacks/leaf/linked.png"),
                        "NOFOLLOW leaf attributes reject file symlink");
                    reject(() -> src.previewTreeStamps("resourcepacks/leaf"), "Complete preview must reject file symlink");
                }
                check(src.previewTreeStamps("saves/Healthy").containsKey("saves/Healthy/level.dat"), "Healthy world still inspectable");
                Path plain = source.resolve("resourcepacks/healthy"), plainFile = plain.resolve("pack.mcmeta");
                long leafChecks = src.previewLeafChecks;
                DataSource.DirDataSource.PreviewWalk fallback = src.new PreviewWalk(source, source.toRealPath(), false, false);
                fallback.preVisitDirectory(plain, attrs(plain));
                fallback.visitFile(plainFile, attrs(plainFile));
                fallback.postVisitDirectory(plain, null);
                Map<String,List<Long>> result = new LinkedHashMap<>();
                fallback.finish(path -> { throw new AssertionError("Fallback rejected an ordinary file"); }, result);
                check(result.containsKey("resourcepacks/healthy/pack.mcmeta") && src.previewLeafChecks == leafChecks + 1,
                    "Unverified provider branch keeps a fresh real-path check for each leaf");
                if (inCreated) {
                    DataSource.DirDataSource.PreviewWalk stale = src.new PreviewWalk(source, source.toRealPath(), false, true);
                    check(stale.preVisitDirectory(plain, attrs(inAlias)) == FileVisitResult.SKIP_SUBTREE,
                        "Already observed reparse directory is rejected even if the current path appears plain");
                }
            }
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "2.9.3", m -> {});
            check(preview.items.stream().anyMatch(i -> i.world() != null && i.world().folder.equals("Healthy")), "Actual preview retains healthy world");
            check(preview.items.stream().anyMatch(i -> i.category == MigrationItem.Category.PACKS && i.sourceKey.contains("healthy")), "Actual preview retains healthy pack");
            if (outCreated) check(preview.items.stream().noneMatch(i -> i.world() != null && i.world().folder.equals("Incomplete")), "Incomplete world cannot be selected");
            if (inCreated) check(preview.items.stream().noneMatch(i -> i.category == MigrationItem.Category.PACKS && i.sourceKey.contains("incomplete")), "Incomplete pack cannot be selected");
            if (leafCreated) check(preview.items.stream().noneMatch(i -> i.category == MigrationItem.Category.PACKS && i.sourceKey.contains("leaf")), "Linked pack leaf cannot be selected");
            if (explicitCreated) try (DataSource.DirDataSource src = new DataSource.DirDataSource(explicit, "alias", "")) {
                check(src.previewTreeStamps("saves/Healthy").containsKey("saves/Healthy/level.dat"), "Explicit root alias remains supported");
                check(src.listFilesRecursive("").contains("saves/Healthy/level.dat"), "Explicit root walk permits only root alias");
            }
            System.out.println("Preview walk: same-root/external directory links, healthy siblings, explicit-root walk checked");
        } finally {
            if (explicitCreated) Files.delete(explicit);
            if (leafCreated) Files.delete(leaf);
            if (outCreated) Files.delete(outAlias);
            if (inCreated) Files.delete(inAlias);
        }
    }
    private static void replacedDuringVisit(Path temp, boolean outside) throws Exception {
        Path source = Files.createDirectories(temp.resolve("source")), target = Files.createDirectories(temp.resolve("target"));
        world(source, "Home");
        Path world = source.resolve("saves/Home"), branch = world.resolve("region"), healthy = world.resolve("healthy.dat");
        Path leaf = branch.resolve("r.0.0.mca"), moved = outside ? temp.resolve("outside") : source.resolve("moved");
        String rel = "saves/Home/region/r.0.0.mca";
        put(leaf, (byte) 7, (byte) 8); put(healthy, (byte) 9);
        MigrationPreview reviewed = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "2.9.3", m -> {});
        MigrationItem item = reviewed.items.stream().filter(i -> i.world() != null && i.world().folder.equals("Home")).findFirst().get();
        item.choose(true);
        MigrationPlan plan = new MigrationPlan(reviewed.items, false).withConfirmations(true, true);
        try (DataSource.DirDataSource src = new DataSource.DirDataSource(source, "source", "")) {
            // Call the actual production visitor with existing native attributes. This freezes ordering
            // and substitutes the directory precisely after its first observed file, before postVisit.
            DataSource.DirDataSource.PreviewWalk walker = src.new PreviewWalk(source, source.toRealPath(), false, true);
            walker.preVisitDirectory(world, attrs(world));
            walker.visitFile(healthy, attrs(healthy));
            walker.preVisitDirectory(branch, attrs(branch));
            walker.visitFile(leaf, attrs(leaf));
            Files.move(branch, moved);
            boolean created = link(branch, moved);
            if (!created) {
                Files.move(moved, branch);
                check(!System.getProperty("os.name", "").startsWith("Windows"), "Windows junction substitution fixture must run");
                return;
            }
            try {
                walker.postVisitDirectory(branch, null);
                walker.postVisitDirectory(world, null);
                Map<String,List<Long>> result = new LinkedHashMap<>(); List<String> errors = new ArrayList<>();
                walker.finish(errors::add, result);
                check(!result.containsKey(rel) && result.containsKey("saves/Home/healthy.dat"), "Post-boundary check discards previously observed substituted subtree only");
                check(errors.equals(Collections.singletonList("saves/Home/region")), "Substitution surfaced at exact failed directory");
                reject(() -> src.readFile(rel), "Strict read must not trust preview observation");
                reject(() -> { try (java.io.InputStream in = src.stream(rel)) {} }, "Strict stream must not trust preview observation");
                reject(() -> { try (DataSource.OpenedFile file = src.openObserved(rel)) {} }, "Strict guarded open must not trust preview observation");
                reject(() -> src.freshStamps(Collections.singletonList(rel)), "Fresh stamps must reject persistent substitution");
                reject(() -> src.completeTreeStamps("saves/Home"), "Strict world verification rejects substituted directory");
                reject(() -> src.previewTreeStamps("saves/Home"), "Complete preview cannot return partial world tree");
                reject(() -> reviewed.importInto(target, "", "2.9.3", plan, m -> {}), "Actual reviewed world import must reject persistent substitution");
                check(!Files.exists(target.resolve("saves/Home")), "No world published through substituted directory");
                check(Arrays.equals(Files.readAllBytes(moved.resolve("r.0.0.mca")), new byte[]{7,8}), "Original bytes untouched");
                System.out.println("Preview walk: deterministic " + (outside ? "external" : "same-root") + " post-visit substitution rejected");
            } finally { Files.delete(branch); }
        }
    }
    public static void run() throws Exception {
        Path root = Files.createTempDirectory("ct-preview-walk-safety");
        try {
            existingLinks(Files.createDirectory(root.resolve("existing")));
            replacedDuringVisit(Files.createDirectory(root.resolve("inside")), false);
            replacedDuringVisit(Files.createDirectory(root.resolve("outside")), true);
        } finally {
            // Fixtures unlink all junctions explicitly before recursive cleanup of only this temporary tree.
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }
}
