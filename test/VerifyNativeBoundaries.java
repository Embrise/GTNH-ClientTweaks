import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.merge.Prospecting;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Stream;

/** Source inspection and real reviewed imports must agree with native-file semantics. */
public final class VerifyNativeBoundaries {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void run() throws Exception {
        Path root = Files.createTempDirectory("native-boundaries");
        try {
            verifyProspecting(root.resolve("vp"));
            verifyForge(root.resolve("forge"));
        } finally {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator)
                    Files.deleteIfExists(file);
            }
        }
    }

    private static NbtIo.Compound vp(int version, int dim, int cx, String vein) {
        NbtIo.Compound root = new NbtIo.Compound();
        root.putInt("version", version);
        root.putInt("dim", dim);
        NbtIo.Compound ores = new NbtIo.Compound();
        NbtIo.ListTag names = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        names.add(new NbtIo.StringTag(vein));
        ores.put(version >= 3 ? "palette" : "veinTypeNames", names);
        ores.putIntArray("chunkX", new int[]{cx});
        ores.putIntArray("chunkZ", new int[]{0});
        ores.putByteArray("depleted", new byte[]{0});
        if (version >= 3) {
            ores.putIntArray("veinTypeIndex", new int[]{0});
            ores.putByteArray("source", new byte[]{1});
        }
        root.put("ores", ores);
        return root;
    }

    private static byte[] encoded(int version, int dim, int cx) throws IOException {
        return NbtIo.writeCompressed(vp(version, dim, cx, "ore.mix.iron"));
    }

    private static byte[] badStride(int dim) throws IOException {
        NbtIo.Compound root = vp(3, dim, 1, "ore.mix.iron");
        NbtIo.Compound fluid = new NbtIo.Compound();
        NbtIo.ListTag palette = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        palette.add(new NbtIo.StringTag("oil"));
        fluid.put("palette", palette);
        fluid.putIntArray("chunkX", new int[]{1, 2, 3});
        fluid.putIntArray("chunkZ", new int[]{1, 2, 3});
        fluid.putIntArray("fluidTypeIndex", new int[]{0, 0, 0});
        fluid.putIntArray("chunkData", new int[64]);
        fluid.putInt("chunkDataSize", Integer.MAX_VALUE); // Old int offset can wrap negative.
        root.put("fluids", fluid);
        return NbtIo.writeCompressed(root);
    }

    private static void put(Path path, byte[] bytes) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    private static void verifyProspecting(Path base) throws Exception {
        Path source = Files.createDirectories(base.resolve("source"));
        Path target = Files.createDirectories(base.resolve("target"));
        String uuid = "11111111111141118111111111111111";
        String dir = "visualprospecting/client/" + uuid + "/Example";
        byte[] bad = badStride(2);
        try { Prospecting.inspectVpDim(bad); throw new AssertionError("Malformed stride offered as source"); }
        catch (IOException expected) { }
        MergeResult badSource = Prospecting.mergeVpDim(bad, null);
        check(!badSource.changed && badSource.warning != null, "Malformed source must not be copied");

        byte[] valid = encoded(3, 0, 1), invalidTarget = badStride(0);
        MergeResult skipped = Prospecting.mergeVpDim(valid, invalidTarget);
        check(!skipped.changed && Arrays.equals(skipped.data, invalidTarget) && skipped.warning != null,
            "Invalid target fluids must not be rewritten or discarded");
        NbtIo.Compound malformedOres = vp(3, 0, 2, "ore.mix.gold");
        malformedOres.getCompound("ores").putIntArray("veinTypeIndex", new int[]{99});
        byte[] badOre = NbtIo.writeCompressed(malformedOres);
        skipped = Prospecting.mergeVpDim(valid, badOre);
        check(!skipped.changed && Arrays.equals(skipped.data, badOre) && skipped.warning != null,
            "Invalid target palette must not lose its records");
        byte[] unsupported = encoded(1, 3, 9);
        skipped = Prospecting.mergeVpDim(encoded(3, 3, 1), unsupported);
        check(!skipped.changed && Arrays.equals(skipped.data, unsupported)
            && L10n.tr("gtnhclienttweaks.migration.warn.vpVersion", 1).equals(skipped.warning),
            "Actual unsupported target version is reported");
        skipped = Prospecting.mergeVpDim(unsupported, null);
        check(!skipped.changed && L10n.tr("gtnhclienttweaks.migration.warn.vpVersion", 1).equals(skipped.warning),
            "Unsupported missing-target source is not copied");
        check(Prospecting.mergeVpDim(encoded(3, -1, 1), encoded(2, -1, 2)).changed,
            "Supported old destination format still merges");

        put(source.resolve("options.txt"), "fullscreen:false\n".getBytes(StandardCharsets.UTF_8));
        put(target.resolve("options.txt"), "fullscreen:false\n".getBytes(StandardCharsets.UTF_8));
        put(source.resolve(dir).resolve("DIM0.dat"), valid);
        put(target.resolve(dir).resolve("DIM0.dat"), invalidTarget);
        put(source.resolve(dir).resolve("DIM1.dat"), encoded(3, 1, 1));
        put(target.resolve(dir).resolve("DIM1.dat"), encoded(2, 1, 2));
        put(source.resolve(dir).resolve("DIM2.dat"), bad);
        put(source.resolve(dir).resolve("DIM3.dat"), encoded(3, 3, 1));
        put(target.resolve(dir).resolve("DIM3.dat"), unsupported);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, uuid, "", m -> {});
        MigrationItem item = preview.items.stream().filter(i -> i.category == MigrationItem.Category.VP_CLIENT)
            .findFirst().orElseThrow(() -> new AssertionError("Healthy DIMs should survive source scan"));
        check(item.files.size() == 3 && !item.files.contains(dir + "/DIM2.dat")
            && preview.coverage.fileErrors(MigrationItem.Category.VP_CLIENT).containsKey(dir + "/DIM2.dat"),
            "Source scan isolates malformed DIM");
        if (item.hasRisk()) item.acceptRisk(); else item.choose(true);
        MigrationReport report = preview.importInto(target, uuid, "", new MigrationPlan(preview.items, false), m -> {});
        check(Arrays.equals(Files.readAllBytes(target.resolve(dir).resolve("DIM0.dat")), invalidTarget)
            && Arrays.equals(Files.readAllBytes(target.resolve(dir).resolve("DIM3.dat")), unsupported)
            && !Files.exists(target.resolve(dir).resolve("DIM2.dat"))
            && Prospecting.inspectVpDim(Files.readAllBytes(target.resolve(dir).resolve("DIM1.dat"))).oreVeins == 2,
            "Reviewed import preserves bad targets and merges a healthy neighbor");
        check(report.addedVeins == 1 && report.warnings.stream().anyMatch(w -> w.contains("DIM0.dat"))
            && report.warnings.stream().anyMatch(w -> w.contains("DIM3.dat")), "DIM-level skip warnings and actual counts");
    }

    private static void verifyForge(Path root) throws Exception {
        Path source = Files.createDirectories(root.resolve("GTNH_2.9.0"));
        Path target = Files.createDirectories(root.resolve("GTNH_2.9.3"));
        String config = "config/lwjgl3ify.cfg";
        String original = "# Keep spelling and CRLF\r\ninput {\r\n    S:scrollSpeedMultiplier=2\r\n    B:rawMouseInput=false\r\n}\r\n";
        put(source.resolve("options.txt"), "fullscreen:false\n".getBytes(StandardCharsets.UTF_8));
        put(target.resolve("options.txt"), "fullscreen:false\n".getBytes(StandardCharsets.UTF_8));
        put(source.resolve(config), original.replace("Multiplier=2", "Multiplier=2.0")
            .replace("rawMouseInput=false", "rawMouseInput=true").getBytes(StandardCharsets.UTF_8));
        put(target.resolve(config), original.getBytes(StandardCharsets.UTF_8));
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "2.9.3", m -> {});
        MigrationItem item = preview.items.stream().filter(i -> i.category == MigrationItem.Category.GAME)
            .findFirst().orElseThrow(() -> new AssertionError("Actual Forge change should remain selectable"));
        MigrationItem.FilePreview file = item.filePreviews.get(config);
        check(file.same == 1 && file.skipped() == 0 && file.changes.size() == 1
            && file.changes.containsKey("input.B:rawMouseInput"), "Equivalent native number is same, not a failed write");
        item.choose(true);
        preview.importInto(target, "", "2.9.3", new MigrationPlan(preview.items, false), m -> {});
        check(Arrays.equals(Files.readAllBytes(target.resolve(config)), original.replace("rawMouseInput=false", "rawMouseInput=true")
            .getBytes(StandardCharsets.UTF_8)), "Equivalent numeric spelling remains byte-for-byte with actual sibling change");
    }
}
