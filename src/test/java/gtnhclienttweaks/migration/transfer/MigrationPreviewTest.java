package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.model.SettingsReview;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationData;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.WorldSnapshot;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MigrationPreviewTest {
    private static final String VERSION = "2.9.3";
    private static final String SOURCE_OPTIONS = "resourcePacks:[\"shared.zip\",\"new.zip\",\"missing.zip\"]\n";
    private static final String TARGET_OPTIONS = "resourcePacks:[\"shared.zip\"]\n";

    @Test void nativeValuesAndExplicitOldDefaultsAreExactlyTheReviewedImport(@TempDir Path root) throws IOException {
        Path source = Files.createDirectory(root.resolve("GTNH 2.9.0"));
        Path target = Files.createDirectory(root.resolve("GTNH 2.9.3"));
        String radial = "key_key.gt.open_radial_menu";
        String book = "key_key.openCompendium";
        String keys = "options.txt", config = "config/AppliedEnergistics2/AppliedEnergistics2.cfg";
        Files.write(source.resolve(keys), ("fullscreen:true\nkey_key.forward:42\n" + radial + ":24\n" + book + ":25\n")
            .getBytes(StandardCharsets.UTF_8));
        Files.write(target.resolve(keys), ("fullscreen:false\nkey_key.forward:17\n" + radial + ":0\n" + book + ":0\nunknown:keep\n")
            .getBytes(StandardCharsets.UTF_8));
        String rule = "features {\n    networkfeatures {\n        B:Channels=%s\n    }\n}\n";
        Files.createDirectories(source.resolve(config).getParent());
        Files.createDirectories(target.resolve(config).getParent());
        Files.write(source.resolve(config), String.format(rule, "false").getBytes(StandardCharsets.UTF_8));
        Files.write(target.resolve(config), String.format(rule, "true").getBytes(StandardCharsets.UTF_8));

        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
        assertEquals("GTNH 2.9.0", preview.source.modpackVersion);
        boolean ordinary = false, legacy = false, ruleSelected = false;
        for (MigrationItem item : preview.items) {
            item.choose(item.category == MigrationItem.Category.GAME || item.category == MigrationItem.Category.KEYS
                || item.category == MigrationItem.Category.CUSTOM_CFG);
            if (item.category == MigrationItem.Category.GAME) {
                ordinary = "true".equals(item.settings().selectedValues(keys).get("fullscreen"));
            } else if (item.category == MigrationItem.Category.KEYS) {
                assertTrue(item.settings().comparisons().get(keys).legacyDefaults.containsKey(radial));
                assertFalse(item.settings().includesSetting(keys, radial));
                assertFalse(item.settings().includesSetting(keys, book));
                item.toggleSetting(keys, radial);
                legacy = "24".equals(item.settings().selectedValues(keys).get(radial));
            } else if (item.category == MigrationItem.Category.CUSTOM_CFG) {
                ruleSelected = "false".equals(item.settings().selectedValues(config).get("features.networkfeatures.B:Channels"));
            }
        }
        assertTrue(ordinary && legacy && ruleSelected);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
        MigrationReport result = preview.importInto(target, "", VERSION, plan, null);
        assertEquals(2, result.settingsFiles);
        assertEquals("fullscreen:true\nkey_key.forward:42\n" + radial + ":24\n" + book + ":0\nunknown:keep\n",
            text(target.resolve(keys)));
        assertEquals(String.format(rule, "false"), text(target.resolve(config)));
    }
    @Test void reviewFreezesExactFieldsAndWorldCompanionsWithoutRecopyingFacts() {
        MigrationItem row = MigrationItem.simple(MigrationItem.Category.GAME, "options.txt", "Fixture");
        row.choose(true);
        assertFalse(row.selected(), "Unobserved native settings cannot authorize a write");
        assertFalse(row.settings().includesSetting("options.txt", "unobserved"));
        row.files().add("options.txt");
        var diff = new SettingsReview.FilePreview();
        for (String key : new String[]{"a", "b", "c"}) diff.changes.put(key, new SettingsReview.SettingChange("old", "new"));
        diff.legacyDefaults.put("b", new SettingsReview.DefaultChange("old", "new"));
        row.settings().comparisons().put("options.txt", diff);
        row.sealObservation();
        row.choose(true);
        assertEquals(2, row.settings().selectedSettingCount());
        assertFalse(row.settings().includesSetting("options.txt", "b"));
        row.toggleSetting("options.txt", "b");
        assertEquals(3, row.settings().selectedSettingCount());
        row.chooseOrdinary(false);
        assertEquals(1, row.settings().selectedSettingCount());

        Map<String, List<Long>> stamps = new LinkedHashMap<>();
        stamps.put("saves/Foo/level.dat", Arrays.asList(5L, 1L));
        stamps.put("journeymap/data/sp/Foo/DIM0/tile.png", Arrays.asList(7L, 1L));
        var save = new WorldSnapshot("Foo", "World", "", 1L, null, stamps,
            Collections.singletonMap("journeymap/data/sp/Foo", MigrationItem.Companion.MAP));
        MigrationItem world = MigrationItem.world(save);
        world.sealObservation();
        world.choose(true);
        var plan = new MigrationPlan(Arrays.asList(row, world), false);
        MigrationItem exact = plan.selection().get(0), exactWorld = plan.selection().get(1);
        assertSame(row.settings().comparisons(), exact.settings().comparisons());
        assertSame(plan.selection(), plan.selection());
        row.choose(true);
        world.include(MigrationItem.Companion.MAP, false);
        assertTrue(exact.settings().includesSetting("options.txt", "b"));
        assertFalse(exact.settings().includesSetting("options.txt", "a"));
        assertTrue(exactWorld.includes(MigrationItem.Companion.MAP));
        assertEquals(12L, exactWorld.bytes());
        assertEquals(5L, world.bytes());
        assertThrows(IllegalStateException.class, () -> exact.choose(false));
        assertThrows(UnsupportedOperationException.class, () -> exact.files().clear());
        assertThrows(UnsupportedOperationException.class, () -> exact.settings().comparisons().get("options.txt").changes.clear());
    }
    @Test void importUsesReviewedPackOrderAndCopiesSelectedPack(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        preview.items.forEach(item -> item.choose(false));
        assertTrue(plan.selection().stream().allMatch(MigrationItem::selected));
        MigrationReport result = preview.importInto(target, "", VERSION, plan, null);

        String options = text(target.resolve("options.txt"));
        assertTrue(options.contains("resourcePacks:[\"shared.zip\",\"new.zip\"]"), options);
        assertFalse(options.contains("missing.zip"));
        assertArrayEquals(Files.readAllBytes(source.resolve("resourcepacks/new.zip")),
            Files.readAllBytes(target.resolve("resourcepacks/new.zip")));
        assertEquals(1, result.extraFiles);
        assertEquals(1, result.settingsFiles);
        assertNotNull(result.backupDir);
    }

    @Test void changedTargetPackAvailabilityRejectsReviewedImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        Files.delete(target.resolve("resourcepacks/shared.zip"));

        assertThrows(MigrationPreview.PreflightFailure.class,
            () -> preview.importInto(target, "", VERSION, plan, null));
        assertEquals(TARGET_OPTIONS, text(target.resolve("options.txt")));
        assertFalse(Files.exists(target.resolve("resourcepacks/new.zip")));
        assertTrue(BackupCatalog.list(target).isEmpty());
    }

    @Test void exportUsesReviewedSelectionAndProducesVerifiedArchive(@TempDir Path root) throws IOException {
        Path source = source(root);
        String combined = SOURCE_OPTIONS + "fov:0.35\nfullscreen:true\nkey_key.forward:42\nkey_key.back:31\n";
        Files.write(source.resolve("options.txt"), combined.getBytes(StandardCharsets.UTF_8));
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.EXPORT, source, source, "", VERSION, null);
        selectPacks(preview);
        boolean keys = false, game = false;
        for (MigrationItem item : preview.items) {
            if (item.category == MigrationItem.Category.GAME) {
                item.choose(true);
                game = item.settings().includesSetting("options.txt", "fov");
            } else if (item.category == MigrationItem.Category.KEYS) {
                item.choose(true);
                item.toggleSetting("options.txt", "key_key.back");
                keys = item.settings().includesSetting("options.txt", "key_key.forward") && !item.settings().includesSetting("options.txt", "key_key.back");
            }
        }
        assertTrue(keys && game);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
        Path destination = root.resolve("migration.zip");
        MigrationReport result = preview.exportTo(source, destination, false, "Fixture", VERSION, "", plan, null);

        assertEquals(destination, result.outputZip);
        try (DataSource exported = DataSource.openResolved(destination)) {
            exported.verifyContents(null);
            assertArrayEquals(Files.readAllBytes(source.resolve("resourcepacks/new.zip")),
                exported.readFile("resourcepacks/new.zip"));
            String options = new String(exported.readFile("options.txt"), StandardCharsets.UTF_8);
            assertTrue(options.contains("resourcePacks:[\"shared.zip\",\"new.zip\",\"missing.zip\"]"), options);
            assertTrue(options.contains("fov:0.35"), options);
            assertTrue(options.contains("fullscreen:true"), options);
            assertTrue(options.contains("key_key.forward:42"), options);
            assertFalse(options.contains("key_key.back"), options);
        }
        assertEquals(2, result.filesWritten);
        assertEquals(combined, text(source.resolve("options.txt")));
    }

    @Test void corruptedUnselectedArchivePayloadRejectsImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        byte[] options = SOURCE_OPTIONS.getBytes(StandardCharsets.UTF_8);
        byte[] pack = Files.readAllBytes(source.resolve("resourcepacks/new.zip"));
        String manifest = "{\"formatVersion\":1,\"items\":[],\"sha256\":{"
            + "\"options.txt\":\"" + Sha256.toHex(Sha256.sha256Digest().digest(options)) + "\","
            + "\"resourcepacks/new.zip\":\"" + Sha256.toHex(Sha256.sha256Digest().digest(pack)) + "\","
            + "\"screenshots/damaged.png\":\"0000000000000000000000000000000000000000000000000000000000000000\"}}";
        Path archive = root.resolve("damaged.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
            zip.write(manifest.getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("options.txt"));
            zip.write(options);
            zip.putNextEntry(new ZipEntry("resourcepacks/new.zip"));
            zip.write(pack);
            zip.putNextEntry(new ZipEntry("screenshots/damaged.png"));
            zip.write(new byte[]{1, 2, 3});
        }
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.ZIP, archive, target, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        assertTrue(preview.items.stream().anyMatch(item -> item.category == MigrationItem.Category.SHOTS && !item.selected()));
        IOException invalid = assertThrows(IOException.class, () -> preview.importInto(target, "", VERSION, plan, null));
        assertEquals(DataSource.invalid().getMessage(), invalid.getMessage());
        assertEquals(TARGET_OPTIONS, text(target.resolve("options.txt")));
        assertFalse(Files.exists(target.resolve("resourcepacks/new.zip")));
        assertTrue(BackupCatalog.list(target).isEmpty());
    }

    @Test void nativeFeaturesOwnObservationRiskTransferAndServerExport(@TempDir Path root) throws IOException {
        Path source = Files.createDirectory(root.resolve("GTNH 2.9.0"));
        Path target = Files.createDirectory(root.resolve("GTNH 2.9.3"));
        String player = "12345678-1234-1234-1234-123456789abc";
        String vp = "visualprospecting/client/" + player + "/server/DIM0.dat";
        String map = "journeymap/data/mp/server_12345678~1234~1234~1234~123456789abc/waypoints/home.json";
        String nodes = "TCNodeTracker/server/nodes.json";
        String favorites = "saves/NEI/global/favorites.ini";
        var dimension = new NbtIo.Compound();
        dimension.putInt("version", 2);
        dimension.putInt("dim", 0);
        var ores = new NbtIo.Compound();
        ores.putIntArray("chunkX", new int[]{1});
        ores.putIntArray("chunkZ", new int[]{2});
        var names = new NbtIo.ListTag();
        names.add(new NbtIo.StringTag("fixtureVein"));
        ores.put("veinTypeNames", names);
        dimension.put("ores", ores);
        byte[] vein = NbtIo.writeUncompressed(dimension);
        fixture(source, vp, vein);
        byte[] waypoint = "{\"name\":\"home\",\"x\":1,\"y\":64,\"z\":2,\"dimensions\":[0]}".getBytes(StandardCharsets.UTF_8);
        fixture(source, map, waypoint);
        byte[] node = "[{\"dimID\":0,\"x\":1,\"y\":64,\"z\":2}]".getBytes(StandardCharsets.UTF_8);
        fixture(source, nodes, node);
        byte[] favorite = "fixture\n".getBytes(StandardCharsets.UTF_8);
        fixture(source, favorites, favorite);
        fixture(source, "servers.dat", serverList("chosen.invalid", "not-chosen.invalid"));
        byte[] oldServers = serverList("existing.invalid");
        fixture(target, "servers.dat", oldServers);
        fixture(target, "options.txt", new byte[0]);

        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, player, VERSION, null);
        for (MigrationItem item : preview.items) {
            if (item.category == MigrationItem.Category.TC_NODES) {
                assertEquals(MigrationItem.Risk.TC_NODES, item.riskKind());
                item.acceptRisk();
            } else if (item.data() instanceof MigrationData.Server) item.choose(item.sourceKey.equals("chosen.invalid"));
            else item.choose(NativeFeature.forCategory(item.category) != null);
        }
        MigrationPlan plan = new MigrationPlan(preview.items, false);
        assertEquals(5, plan.selection().size());

        // A newly appeared, unapproved native conflict must still abort before any writes.
        fixture(target, favorites, "external\n".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> preview.importInto(target, player, VERSION, plan, null));
        assertFalse(Files.exists(target.resolve(vp)));
        assertArrayEquals(oldServers, Files.readAllBytes(target.resolve("servers.dat")));
        Files.delete(target.resolve(favorites));

        MigrationReport result = preview.importInto(target, player, VERSION, plan, null);
        assertEquals(1, result.addedVeins);
        assertEquals(1, result.addedWaypoints);
        assertEquals(1, result.addedNodes);
        assertEquals(1, result.addedNeiLines);
        assertEquals(1, result.addedServers);
        assertArrayEquals(vein, Files.readAllBytes(target.resolve(vp)));
        assertArrayEquals(waypoint, Files.readAllBytes(target.resolve(map)));
        assertArrayEquals(node, Files.readAllBytes(target.resolve(nodes)));
        assertArrayEquals(favorite, Files.readAllBytes(target.resolve(favorites)));
        assertEquals(2, NbtIo.readAuto(Files.readAllBytes(target.resolve("servers.dat"))).getList("servers").size());
        BackupRestore.restore(target, result.backupDir);
        assertArrayEquals(oldServers, Files.readAllBytes(target.resolve("servers.dat")));
        for (String path : List.of(vp, map, nodes, favorites)) assertFalse(Files.exists(target.resolve(path)));

        MigrationPreview export = MigrationPreview.read(MigrationPreview.Mode.EXPORT, source, source, player, VERSION, null);
        for (MigrationItem item : export.items)
            item.choose(item.data() instanceof MigrationData.Server && item.sourceKey.equals("chosen.invalid"));
        Path archive = root.resolve("selected-servers.zip");
        export.exportTo(source, archive, false, "Fixture", VERSION, "", new MigrationPlan(export.items, false), null);
        try (DataSource data = DataSource.openResolved(archive)) {
            var list = NbtIo.readAuto(data.readFile("servers.dat")).getList("servers");
            assertEquals(1, list.size());
            assertEquals("chosen.invalid", ((NbtIo.Compound) list.items.get(0)).getString("ip", ""));
        }
    }

    private static void fixture(Path root, String path, byte[] bytes) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private static byte[] serverList(String... addresses) throws IOException {
        var root = new NbtIo.Compound();
        var servers = new NbtIo.ListTag();
        for (String address : addresses) {
            var server = new NbtIo.Compound();
            server.putString("ip", address);
            servers.add(server);
        }
        root.put("servers", servers);
        return NbtIo.writeUncompressed(root);
    }
    private static MigrationPlan selectPacks(MigrationPreview preview) {
        boolean order = false, pack = false;
        for (MigrationItem item : preview.items) {
            boolean chosen = item.category == MigrationItem.Category.PACK_ORDER
                || item.category == MigrationItem.Category.PACKS;
            item.choose(chosen);
            if (item.selected() && item.category == MigrationItem.Category.PACK_ORDER) order = true;
            if (item.selected() && item.category == MigrationItem.Category.PACKS) pack = true;
        }
        assertTrue(order, "Pack order must participate in the real preview");
        assertTrue(pack, "Pack content must participate in the real preview");
        return new MigrationPlan(preview.items, false);
    }

    private static Path source(Path root) throws IOException {
        Path source = Files.createDirectory(root.resolve("source"));
        Files.write(source.resolve("options.txt"), SOURCE_OPTIONS.getBytes(StandardCharsets.UTF_8));
        pack(Files.createDirectory(source.resolve("resourcepacks")).resolve("new.zip"));
        return source;
    }

    private static Path target(Path root) throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Files.write(target.resolve("options.txt"), TARGET_OPTIONS.getBytes(StandardCharsets.UTF_8));
        pack(Files.createDirectory(target.resolve("resourcepacks")).resolve("shared.zip"));
        return target;
    }

    private static void pack(Path file) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("pack.mcmeta"));
            out.write("{\"pack\":{\"pack_format\":1,\"description\":\"Fixture\"}}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String text(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
