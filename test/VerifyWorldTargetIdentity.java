import gtnhclienttweaks.testing.LinkFixtures;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.WindowsVolume;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual import boundary for incomplete destination world identities. */
public final class VerifyWorldTargetIdentity {
    private static final String VP = "data/visualprospecting.dat";
    private static final String WARNING = "gtnhclienttweaks.migration.world.unknownTargetIdentity";

    public static void main(String[] args) throws Exception { run(); }

    public static void run() throws Exception {
        gtnhclienttweaks.migration.transfer.VerifyStagedDate.run();
        Path root = Files.createTempDirectory("world-target-identity");
        try {
            unknownTargets(root.resolve("unknown"));
            longPathVolumes(root);
            knownTargets(root.resolve("known"));
            lateIdentityChanges(root.resolve("late"));
            ordinaryCompanionCoexists(root.resolve("coexists"));
            invalidSources(root.resolve("invalid"));
            unreadableDirectory(root.resolve("directory"));
            cancelled(root.resolve("cancelled"));
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }

    private static void longPathVolumes(Path root) throws Exception {
        if (java.io.File.separatorChar != '\\' || !"NTFS".equalsIgnoreCase(Files.getFileStore(root).type())) return;
        Path shortParent = root.resolve("volume");
        Files.createDirectories(shortParent);
        int padding = 247-shortParent.toString().length()-1;
        if (padding>0 && padding<255) {
            char[] name = new char[padding];
            Arrays.fill(name, 'v');
            shortParent = Files.createDirectory(shortParent.resolve(new String(name)));
            Path longParent = Files.createDirectory(shortParent.resolve("long"));
            Path file = Files.write(shortParent.resolve("fixture.txt"), new byte[]{7});
            boolean raw = Files.getFileStore(shortParent).equals(Files.getFileStore(longParent));
            check(WindowsVolume.same(longParent, shortParent) && WindowsVolume.same(shortParent, file),
                "Canonical directories and ordinary files on the same NTFS volume must permit safe moves");
            check(Arrays.equals(Files.readAllBytes(file), new byte[]{7}), "Volume proof touched fixture data");
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(shortParent)) {
                for (Path entry : entries) check(entry.equals(longParent) || entry.equals(file), "Volume probe left a public file");
            }
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(longParent)) {
                check(!entries.iterator().hasNext(), "Volume probe left a private file");
            }
            System.out.println("Windows volume boundary: "+shortParent.toString().length()+"/"
                +longParent.toString().length()+" raw equals="+raw+"; safe proof passed");
        }
        // The transaction workspace is deeper than its target parents. Execute
        // the actual world/companion publication with that real length mismatch.
        Path deep = root.resolve("deep");
        while (deep.toString().length()<218) deep=deep.resolve("xxxxxxxx");
        unknownTargets(deep);
        System.out.println("Deep-path world/companion publication passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void put(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static Path world(Path game, String folder, String id) throws IOException {
        Path world = Files.createDirectories(game.resolve("saves/" + folder));
        NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("LevelName", folder);
        level.put("Data", data);
        Files.write(world.resolve("level.dat"), NbtIo.writeCompressed(level));
        put(world.resolve("DIM1/region/a.mca"), "fixture " + folder);
        if (id != null) {
            NbtIo.Compound vp = new NbtIo.Compound(), fields = new NbtIo.Compound();
            fields.putString("wId", id);
            vp.put("data", fields);
            Files.createDirectories(world.resolve("data"));
            Files.write(world.resolve(VP), NbtIo.writeCompressed(vp));
        }
        return world;
    }

    private static void malformed(Path world, String mode) throws IOException {
        Path path = world.resolve(VP);
        Files.createDirectories(path.getParent());
        if (mode.equals("corrupt")) { Files.write(path, new byte[]{1, 2, 3}); return; }
        if (mode.equals("unreadable")) { Files.deleteIfExists(path); Files.createDirectory(path); return; }
        NbtIo.Compound root = new NbtIo.Compound(), fields = new NbtIo.Compound();
        if (!mode.equals("no-data")) {
            if (mode.equals("wrong-type")) fields.putInt("wId", 1);
            else if (mode.equals("unsafe")) fields.putString("wId", "../outside");
            root.put("data", fields);
        }
        Files.write(path, NbtIo.writeCompressed(root));
    }

    private static String id(Path world) throws IOException {
        return NbtIo.readAuto(Files.readAllBytes(world.resolve(VP))).getCompound("data").getString("wId", "");
    }

    private static void companion(Path source, String id, String value) throws IOException {
        put(source.resolve("visualprospecting/server/" + id + "/dim.dat"), value);
        put(source.resolve("visualprospecting/client/fixture-player/" + id + "/dim.dat"), value);
    }

    private static MigrationReport importWorlds(Path source, Path target) throws IOException {
        try (DataSource ds = DataSource.open(source)) {
            List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "");
            for (MigrationItem item : items) item.choose(item.world() != null);
            return MigrationEngine.executeImport(ds, items, target, "", null);
        }
    }

    private static void unknownTargets(Path base) throws IOException {
        Path source = base.resolve("source"), target = base.resolve("target");
        world(source, "Fresh", "fresh-id");
        world(source, "Collision", "known-id");
        world(source, "NoId", null);
        world(source, "EmptyId", "");
        companion(source, "fresh-id", "fresh cache");
        companion(source, "known-id", "new cache");
        Path known = world(target, "Existing", "known-id");
        companion(target, "known-id", "old cache");
        Map<Path, byte[]> originals = new LinkedHashMap<>();
        originals.put(known.resolve(VP), Files.readAllBytes(known.resolve(VP)));
        for (String mode : Arrays.asList("corrupt", "no-data", "missing-id", "wrong-type", "unsafe", "unreadable")) {
            Path broken = world(target, "old-" + mode, "unused");
            malformed(broken, mode);
            if (Files.isRegularFile(broken.resolve(VP))) originals.put(broken.resolve(VP), Files.readAllBytes(broken.resolve(VP)));
            originals.put(broken.resolve("level.dat"), Files.readAllBytes(broken.resolve("level.dat")));
        }

        MigrationReport report = importWorlds(source, target);
        check(report.importedWorlds.size() == 4, "An unrelated malformed target identity blocked a healthy world");
        check(report.warnings.stream().filter(w -> w.equals(L10n.tr(WARNING))).count() == 1,
            "Unknown destination identity must produce one warning");
        String fresh = id(target.resolve("saves/Fresh")), collision = id(target.resolve("saves/Collision"));
        check(!fresh.isEmpty() && !fresh.equals("fresh-id") && !collision.isEmpty() && !collision.equals("known-id")
                && !fresh.equals(collision), "Unknown target identity requires distinct reassigned IDs");
        for (String prefix : Arrays.asList("visualprospecting/server/", "visualprospecting/client/fixture-player/")) {
            check(new String(Files.readAllBytes(target.resolve(prefix + fresh + "/dim.dat")), StandardCharsets.UTF_8).equals("fresh cache")
                    && new String(Files.readAllBytes(target.resolve(prefix + collision + "/dim.dat")), StandardCharsets.UTF_8).equals("new cache")
                    && new String(Files.readAllBytes(target.resolve(prefix + "known-id/dim.dat")), StandardCharsets.UTF_8).equals("old cache"),
                "Companion IDs must match new world metadata without modifying the existing cache");
            check(!Files.exists(target.resolve(prefix + "fresh-id")), "Unknown identity reused the original cache ID");
        }
        check(!Files.exists(target.resolve("saves/NoId/" + VP)) && id(target.resolve("saves/EmptyId")).isEmpty(),
            "Actual missing VP and explicit empty ID remain valid without inventing an identity");
        for (Map.Entry<Path, byte[]> old : originals.entrySet())
            check(Arrays.equals(old.getValue(), Files.readAllBytes(old.getKey())), "Destination original changed");
        check(Files.isDirectory(target.resolve("saves/old-unreadable/" + VP)), "Unreadable metadata was changed or removed");
        check(id(source.resolve("saves/Fresh")).equals("fresh-id"), "Source identity changed");
    }

    private static void knownTargets(Path base) throws IOException {
        Path source = base.resolve("source"), target = base.resolve("target");
        world(source, "Fresh", "fresh-id");
        world(source, "Collision", "external-id");
        companion(source, "external-id", "new cache");
        world(target, "NoVp", null);
        world(target, "EmptyVp", "");
        companion(target, "external-id", "old cache");
        MigrationReport report = importWorlds(source, target);
        check(report.importedWorlds.size() == 2 && id(target.resolve("saves/Fresh")).equals("fresh-id"),
            "Known absence and explicit empty target ID do not force an unnecessary reassignment");
        check(!id(target.resolve("saves/Collision")).equals("external-id"),
            "Existing external companion ID remains reserved");
        check(report.warnings.stream().noneMatch(w -> w.equals(L10n.tr(WARNING))), "Known target produced an unknown warning");
    }

    private static void lateIdentityChanges(Path base) throws IOException {
        for (String mode : Arrays.asList("collision", "unknown", "cache", "independent")) {
            Path source = base.resolve(mode + "/source"), target = base.resolve(mode + "/target");
            world(source, "Fresh", "fresh-id");
            Path old = world(target, "Existing", "old-id");
            put(source.resolve("screenshots/fixture.png"), "new screenshot");
            if (mode.equals("independent")) malformed(old, "corrupt");
            boolean[] changed = {false};
            Path shot = target.resolve("screenshots/fixture.png"), imported = target.resolve("saves/Fresh");
            try (DataSource ds = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "");
                for (MigrationItem item : items) item.choose(item.world() != null || item.category == MigrationItem.Category.SHOTS);
                MigrationItem.ProgressListener progress = new MigrationItem.ProgressListener() {
                    public void onProgress(String message) { }
                    @Override public void onCommitProgress(String message, int current, int total) {
                        if (current != 2 || changed[0] || !Files.isRegularFile(shot)) return;
                        try {
                            if (mode.equals("collision")) world(target, "Existing", "fresh-id");
                            else if (mode.equals("cache")) companion(target, "fresh-id", "late cache");
                            else malformed(old, "corrupt");
                            changed[0] = true;
                        } catch (IOException failure) { throw new RuntimeException(failure); }
                    }
                };
                if (mode.equals("independent")) {
                    MigrationEngine.executeImport(ds, items, target, "", progress);
                    check(changed[0] && !id(imported).equals("fresh-id") && Files.isRegularFile(shot),
                        "Already reassigned ID cannot be rejected merely for a still-unknown target");
                } else {
                    try {
                        MigrationEngine.executeImport(ds, items, target, "", progress);
                        throw new AssertionError("Late target identity conflict was accepted: " + mode);
                    } catch (IOException expected) {}
                    check(changed[0] && !Files.exists(imported) && !Files.exists(shot),
                        "Identity validation did not roll back the already-published ordinary file: " + mode);
                    if (mode.equals("collision")) check(id(old).equals("fresh-id"), "External world identity was changed");
                    if (mode.equals("unknown")) check(Arrays.equals(Files.readAllBytes(old.resolve(VP)), new byte[]{1, 2, 3}),
                        "External invalid target metadata was changed");
                    if (mode.equals("cache")) check(Files.isRegularFile(target.resolve("visualprospecting/server/fresh-id/dim.dat")),
                        "External cache disappeared");
                }
            }
        }
    }

    private static byte[] ordinaryVein() throws IOException {
        NbtIo.Compound root = new NbtIo.Compound(), ores = new NbtIo.Compound();
        NbtIo.ListTag names = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        names.add(new NbtIo.StringTag("ore.mix.copper"));
        ores.put("veinTypeNames", names);
        ores.putIntArray("chunkX", new int[]{1});
        ores.putIntArray("chunkZ", new int[]{2});
        ores.putByteArray("depleted", new byte[]{0});
        root.put("ores", ores);
        return NbtIo.writeCompressed(root);
    }

    private static void ordinaryCompanionCoexists(Path base) throws IOException {
        for (boolean conflict : new boolean[]{false, true}) {
            Path source = base.resolve(conflict + "/source"), target = Files.createDirectories(base.resolve(conflict + "/target"));
            world(source, "Fresh", "fresh-id");
            String multiplayer = "visualprospecting/client/fixture-player/" + (conflict ? "fresh-id" : "unrelated-id") + "/DIM0.dat";
            Path dim = source.resolve(multiplayer);
            Files.createDirectories(dim.getParent());
            Files.write(dim, ordinaryVein());
            try (DataSource ds = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "fixture-player");
                for (MigrationItem item : items) item.choose(item.world() != null || item.category == MigrationItem.Category.VP_CLIENT);
                // A shared native payload can already be suppressed by the ordinary selection model.
                boolean ordinary = items.stream().anyMatch(i -> i.category == MigrationItem.Category.VP_CLIENT && i.selected());
                if (!conflict) check(ordinary, "Fixture needs an actual ordinary VP import");
                if (conflict && ordinary) {
                    try {
                        MigrationEngine.executeImport(ds, items, target, "fixture-player", null);
                        throw new AssertionError("Ordinary VP import claimed the staged world's reserved identity");
                    } catch (IOException expected) {}
                    check(!Files.exists(target.resolve("saves/Fresh")) && !Files.exists(target.resolve(multiplayer)),
                        "A conflicting same-transaction companion was partly published");
                } else {
                    MigrationEngine.executeImport(ds, items, target, "fixture-player", null);
                    check(id(target.resolve("saves/Fresh")).equals("fresh-id") && Files.isRegularFile(target.resolve(multiplayer)),
                        "A nonconflicting selection should publish the world and cache together");
                }
            }
        }
    }

    private static void invalidSources(Path base) throws IOException {
        Path source = base.resolve("source"), target = Files.createDirectories(base.resolve("target"));
        world(source, "Good", "good-id");
        for (String mode : Arrays.asList("corrupt", "no-data", "missing-id", "wrong-type", "unsafe"))
            malformed(world(source, "bad-" + mode, "unused"), mode);
        try (DataSource ds = DataSource.open(source)) {
            List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "");
            List<MigrationItem> worlds = new ArrayList<>();
            for (MigrationItem item : items) if (item.world() != null) worlds.add(item);
            check(worlds.size() == 1 && worlds.get(0).world().folder.equals("Good"),
                "Malformed source identity was silently accepted as no ID");
            for (MigrationItem item : items) item.choose(item.world() != null);
            malformed(source.resolve("saves/Good"), "wrong-type");
            try {
                MigrationEngine.executeImport(ds, items, target, "", null);
                throw new AssertionError("Selected source with an identity changed to invalid was imported");
            } catch (IOException expected) { }
            check(!Files.exists(target.resolve("saves/Good")), "Invalid selected source exposed partial world");
        }
    }

    private static boolean linkedDirectory(Path link, Path target) throws Exception {
        return LinkFixtures.create(link, target);
    }

    private static void unreadableDirectory(Path base) throws Exception {
        Path source = base.resolve("source"), target = base.resolve("target");
        world(source, "Good", null);
        Path outside = Files.createDirectories(base.resolve("different"));
        put(outside.resolve("keep.txt"), "outside");
        Path linked = target.resolve("journeymap/data/sp");
        Files.createDirectories(linked.getParent());
        if (!linkedDirectory(linked, outside)) {
            System.out.println("Target directory-link fixture skipped: unavailable");
            return;
        }
        try {
            try {
                importWorlds(source, target);
                throw new AssertionError("Unsafe destination directory enumeration was ignored");
            } catch (IOException expected) { }
            check(!Files.exists(target.resolve("saves/Good"))
                    && new String(Files.readAllBytes(outside.resolve("keep.txt")), StandardCharsets.UTF_8).equals("outside"),
                "Directory enumeration failure exposed a world or touched external data");
        } finally { Files.delete(linked); }
    }

    private static void cancelled(Path base) throws IOException {
        Path source = base.resolve("source"), target = base.resolve("target");
        world(source, "Good", "good-id");
        malformed(world(target, "Old", "unused"), "corrupt");
        try (DataSource ds = DataSource.open(source)) {
            List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "");
            for (MigrationItem item : items) item.choose(item.world() != null);
            MigrationItem.ProgressListener progress = new MigrationItem.ProgressListener() {
                public void onProgress(String message) {}
                @Override public void onImportProgress(String message, int percent) {
                    if (percent == 10) Thread.currentThread().interrupt();
                }
            };
            try {
                MigrationEngine.executeImport(ds, items, target, "", progress);
                throw new AssertionError("Cancelled import continued into world publication");
            } catch (gtnhclienttweaks.migration.MigrationProgress.CancelledException expected) {}
            finally { Thread.interrupted(); }
            check(!Files.exists(target.resolve("saves/Good")), "Cancelled world import wrote data");
        }
    }
}
