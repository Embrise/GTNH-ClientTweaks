import gtnhclienttweaks.migration.model.*;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Exercise actual reviewed execution boundaries, using only temporary synthetic instances. */
public final class VerifyTransferGuards {
    public static void run() throws Exception {
        Path root = Files.createTempDirectory("transfer-guards");
        try {
            Path source = Files.createDirectory(root.resolve("source"));
            Path target = Files.createDirectory(root.resolve("target"));
            Path photo = source.resolve("screenshots/example.png");
            put(photo, "old");
            for (boolean export : new boolean[]{false, true}) {
                put(photo, "old");
                MigrationPreview preview = MigrationPreview.read(export ? MigrationPreview.Mode.EXPORT :
                    MigrationPreview.Mode.INSTANCE, source, export ? source : target, "", "", m -> {});
                MigrationPlan.apply(preview.items, MigrationPlan.Preset.ALL);
                MigrationPlan plan = new MigrationPlan(preview.items, false);
                AtomicBoolean changed = new AtomicBoolean();
                MigrationItem.ProgressListener progress = m -> {
                    if (changed.compareAndSet(false, true)) try { put(photo, "changed after preview"); }
                    catch (IOException e) { throw new RuntimeException(e); }
                };
                try {
                    if (export) preview.exportTo(source, root.resolve("out.zip"), false, "", "", "", plan, progress);
                    else preview.importInto(target, "", "", plan, progress);
                    throw new AssertionError("Source stamp drift accepted");
                } catch (IOException expected) { }
                if (!changed.get() || Files.exists(target.resolve("screenshots/example.png")) ||
                        Files.exists(root.resolve("out.zip"))) throw new AssertionError("Drift published");
            }
            Path nei = source.resolve("saves/NEI/global/favorites.ini"), dst = target.resolve("saves/NEI/global/favorites.ini");
            put(nei, "{\"item\":{\"strId\":\"minecraft:diamond\"}}\n");
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            MigrationItem item = preview.items.stream().filter(i -> i.category == MigrationItem.Category.NEI_GLOBAL).findFirst().get();
            item.choose(true);
            MigrationPlan plan = new MigrationPlan(preview.items, false);
            AtomicBoolean changed = new AtomicBoolean();
            String other = "{\"item\":{\"strId\":\"minecraft:iron_ingot\"}}\n";
            try {
                preview.importInto(target, "", "", plan, m -> {
                    if (changed.compareAndSet(false, true)) try { put(dst, other); }
                    catch (IOException e) { throw new RuntimeException(e); }
                });
                throw new AssertionError("New risk accepted");
            } catch (IOException expected) { }
            if (!changed.get() || !new String(Files.readAllBytes(dst), java.nio.charset.StandardCharsets.UTF_8).equals(other))
                throw new AssertionError("Concurrent conflict overwritten");
            MigrationPreview approved = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            MigrationItem approvedItem = approved.items.stream().filter(i -> i.category == MigrationItem.Category.NEI_GLOBAL).findFirst().get();
            approvedItem.acceptRisk();
            approved.importInto(target, "", "", new MigrationPlan(approved.items, false), m -> {});
            if (!new String(Files.readAllBytes(dst), java.nio.charset.StandardCharsets.UTF_8).contains("minecraft:diamond"))
                throw new AssertionError("Authorized merge not applied");
            Path external = Files.createDirectory(root.resolve("outside"));
            put(external.resolve("options.txt"), "external");
            Path alias = source.resolve("linked");
            if (link(alias, external, true)) try {
                try (DataSource src = new DataSource.DirDataSource(source, "source", "")) {
                    List<String> errors = new ArrayList<>();
                    if (!src.listFilesRecursive("linked", errors::add).isEmpty() || errors.isEmpty())
                        throw new AssertionError("Linked directory was traversed");
                    try { src.readFile("linked/options.txt"); throw new AssertionError("External file read"); }
                    catch (IOException expected) { }
                }
                try (DataSource src = new DataSource.DirDataSource(alias, "alias", "")) {
                    if (!src.exists("options.txt")) throw new AssertionError("Selected root alias rejected");
                }
            } finally { Files.delete(alias); }
            attachmentLinks(root, source, target, external);

        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }
    private static boolean link(Path alias, Path outside, boolean directory) throws Exception {
        Files.createDirectories(alias.getParent());
        try {
            Files.createSymbolicLink(alias, outside);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            // Windows permits directory junctions without a symbolic-link developer privilege.
            if (directory && System.getProperty("os.name", "").startsWith("Windows")) {
                Process process = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                    alias.toString(), outside.toString()).redirectErrorStream(true).start();
                try (java.io.InputStream input = process.getInputStream()) {
                    byte[] buffer = new byte[1024];
                    while (input.read(buffer) != -1) { }
                }
                if (process.waitFor() == 0) return true;
            }
            System.out.println("Transfer guard fixture skipped: link creation unavailable");
            return false;
        }
    }

    private static void attachmentLinks(Path root, Path source, Path target, Path external) throws Exception {
        put(external.resolve("nodes.json"), "{}");
        put(external.resolve("pack.mcmeta"), "{}");
        for (String name : Arrays.asList("Bad", "Healthy", "sp_world")) {
            gtnhclienttweaks.codec.NbtIo.Compound level = new gtnhclienttweaks.codec.NbtIo.Compound();
            gtnhclienttweaks.codec.NbtIo.Compound data = new gtnhclienttweaks.codec.NbtIo.Compound();
            data.putString("LevelName", name);
            level.put("Data", data);
            Path world = Files.createDirectories(source.resolve("saves/" + name));
            Files.write(world.resolve("level.dat"), gtnhclienttweaks.codec.NbtIo.writeCompressed(level));
        }
        Path bad = source.resolve("TCNodeTracker/Bad"), excluded = source.resolve("TCNodeTracker/sp_world");
        if (link(bad, external, true)) try {
            boolean excludedLinked = link(excluded, external, true);
            try {
                MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
                List<String> worlds = new ArrayList<>();
                for (MigrationItem item : preview.items) if (item.world() != null) worlds.add(item.world().folder);
                if (worlds.contains("Bad") || !worlds.contains("Healthy") || !worlds.contains("sp_world")
                        || !preview.coverage.fileErrors(MigrationItem.Category.WORLD).containsKey("saves/Bad"))
                    throw new AssertionError("Unreadable node attachment not isolated");
            } finally { if (excludedLinked) Files.delete(excluded); }
        } finally { Files.delete(bad); }

        put(source.resolve("journeymap/data/mp/Example/waypoints/source.json"), "{\"x\":1}");
        Path outsideWaypoint = external.resolve("external.json");
        put(outsideWaypoint, "{\"x\":1}");
        Path waypoint = target.resolve("journeymap/data/mp/Example/waypoints/foreign.json");
        if (link(waypoint, outsideWaypoint, false)) try {
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            MigrationItem map = preview.items.stream().filter(i -> i.category == MigrationItem.Category.JM_MP).findFirst().get();
            if (map.hasRisk()) map.acceptRisk(); else map.choose(true);
            try {
                preview.importInto(target, "", "", new MigrationPlan(preview.items, false), m -> {});
                throw new AssertionError("External waypoint used for deduplication");
            } catch (IOException expected) { }
            if (Files.exists(waypoint.resolveSibling("source.json"))) throw new AssertionError("Waypoint import published");
        } finally { Files.delete(waypoint); }

        put(source.resolve("options.txt"), "resourcePacks:[\"outside\",\"healthy.zip\"]\n");
        put(target.resolve("options.txt"), "resourcePacks:[]\n");
        Path packRoot = target.resolve("resourcepacks");
        if (link(packRoot, external, true)) try {
            packPreview(source, target, "resourcepacks", false);
        } finally { Files.delete(packRoot); }
        Files.createDirectories(packRoot);
        put(packRoot.resolve("healthy.zip"), "fixture");
        Path pack = packRoot.resolve("outside");
        if (link(pack, external, true)) try {
            packPreview(source, target, "resourcepacks/outside", true);
        } finally { Files.delete(pack); }
    }

    private static void packPreview(Path source, Path target, String error, boolean healthy) throws Exception {
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
        MigrationItem order = preview.items.stream().filter(i -> i.category == MigrationItem.Category.PACK_ORDER).findFirst().get();
        if (order.targetExistingPacks.contains("outside") ||
                order.targetExistingPacks.contains("healthy.zip") != healthy ||
                !preview.coverage.fileErrors(MigrationItem.Category.PACKS).containsKey(error))
            throw new AssertionError("Pack target root/child incorrectly offered");
    }

    private static void put(Path path, String value) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
