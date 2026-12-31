package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationData;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationSelection.Preset;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.ArchiveDiscovery;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
        var choices = new MigrationSelection(preview.items);
        choices.apply(Preset.CLEAR);
        boolean ordinary = false, legacy = false, ruleSelected = false;
        for (MigrationItem item : preview.items) {
            if (item.category == MigrationItem.Category.GAME || item.category == MigrationItem.Category.KEYS
                    || item.category == MigrationItem.Category.CUSTOM_CFG) choices.toggle(item);
            if (item.category == MigrationItem.Category.GAME) {
                ordinary = "true".equals(item.settings().selectedValues(keys).get("fullscreen"));
            } else if (item.category == MigrationItem.Category.KEYS) {
                assertTrue(item.settings().comparisons().get(keys).legacyDefaults.containsKey(radial));
                assertFalse(item.settings().includesSetting(keys, radial));
                assertFalse(item.settings().includesSetting(keys, book));
                assertTrue(choices.toggleSetting(item, keys, radial));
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

    @Test void importUsesReviewedPackOrderAndCopiesSelectedPack(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
        var choices = selectPacks(preview);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
        choices.apply(Preset.CLEAR);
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
        selectPacks(preview);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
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
        var choices = selectPacks(preview);
        boolean keys = false, game = false;
        for (MigrationItem item : preview.items) {
            if (item.category == MigrationItem.Category.GAME) {
                choices.toggle(item);
                game = item.settings().includesSetting("options.txt", "fov");
            } else if (item.category == MigrationItem.Category.KEYS) {
                choices.toggle(item);
                assertTrue(choices.toggleSetting(item, "options.txt", "key_key.back"));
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

    @Test void freshInstallExportImportRestoreAndUndoKeepOtherDataIntact(@TempDir Path root) throws IOException {
        Path from = Files.createDirectory(root.resolve("from"));
        Path into = Files.createDirectory(root.resolve("into"));
        String config = gtnhclienttweaks.config.ConfigStore.RELATIVE_PATH;
        String original = "configVersion=3\nscale=vanilla\ncheckUpdates=true\n";
        String desired = "configVersion=3\nscale=2.5\ncheckUpdates=false\n";
        fixture(from, config, desired.getBytes(StandardCharsets.UTF_8));
        fixture(into, config, original.getBytes(StandardCharsets.UTF_8));
        String retired = "config/GTNH-ClientTweaks.properties";
        fixture(from, retired, "doNotExport=true\n".getBytes(StandardCharsets.UTF_8));
        fixture(into, retired, "untouched".getBytes(StandardCharsets.UTF_8));

        Path zip = ClientTweaksPaths.packages(from).resolve("preferences.zip");
        MigrationPreview export = MigrationPreview.read(MigrationPreview.Mode.EXPORT, from, from, "", VERSION, null);
        new MigrationSelection(export.items).apply(Preset.ALL);
        export.exportTo(from, zip, false, "Fixture", VERSION, "", new MigrationPlan(export.items, false), null);
        try (DataSource data = DataSource.openResolved(zip)) {
            assertFalse(data.exists(retired, null));
            assertTrue(data.exists(config, null));
        }
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.ZIP, zip, into, "", VERSION, null);
        new MigrationSelection(preview.items).apply(Preset.ALL);
        var imported = preview.importInto(into, "", VERSION, new MigrationPlan(preview.items, false), null);
        assertEquals(desired, text(into.resolve(config)));
        assertEquals(ClientTweaksPaths.backups(into), imported.backupDir.getParent());
        var restored = BackupRestore.restoreResult(into, imported.backupDir, null);
        assertEquals(original, text(into.resolve(config)));
        BackupRestore.restore(into, restored.undoBackup);
        assertEquals(desired, text(into.resolve(config)));
        assertEquals("untouched", text(into.resolve(retired)));
    }

    @Test void mapPreferencesRoundTripThroughTheCurrentPackageDirectory(@TempDir Path root) throws IOException {
        String map = "journeymap/config/5.2/journeymap.minimap.config";
        Path source = Files.createDirectories(root.resolve("source/.minecraft"));
        Path target = Files.createDirectories(root.resolve("target/minecraft"));
        Path current = ClientTweaksPaths.packages(source).resolve("current.zip");
        byte[] preferences = "{\n  \"showGrid\": true\n}\n".getBytes(StandardCharsets.UTF_8);
        fixture(source, map, preferences);
        MigrationPreview export = MigrationPreview.read(MigrationPreview.Mode.EXPORT, source, source, "", VERSION, null);
        new MigrationSelection(export.items).apply(Preset.ALL);
        export.exportTo(source, current, false, "Fixture", VERSION, "test\nnote", new MigrationPlan(export.items, false), null);

        // A second copy in the retired directory must not appear in either instance.
        Path other = Files.createDirectory(source.resolve("gtnh-migration-exports")).resolve("copy.zip");
        Files.copy(current, other);
        Path retired = current.resolveSibling("unsupported.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(retired))) {
            zip.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
            zip.write("{\"formatVersion\":1,\"items\":[]}".getBytes(StandardCharsets.UTF_8));
        }
        for (Path instance : List.of(source, target)) {
            var found = ArchiveDiscovery.find(instance, null);
            assertEquals(1, found.size());
            assertEquals(current, found.get(0).path);
            assertEquals(1, found.get(0).personalCount);
            assertEquals(1, found.get(0).fileCount);
            assertEquals("test note", found.get(0).note);
            assertEquals(BuildVersion.VALUE, found.get(0).modVersion);
        }
        try (DataSource data = DataSource.openResolved(current)) {
            data.verifyContents(null);
            var manifest = MiniJson.asObject(MiniJson.parseMetadata(
                new String(data.readFile(SourceInfo.MANIFEST_ENTRY), StandardCharsets.UTF_8)));
            assertEquals(2, MiniJson.asInt(manifest.get("formatVersion"), -1));
            assertArrayEquals(preferences, data.readFile(map));
            var info = MiniJson.asObject(MiniJson.asObject(manifest.get("files")).get(map));
            assertEquals(preferences.length, MiniJson.asInt(info.get("size"), -1));
            assertEquals(Sha256.toHex(Sha256.sha256Digest().digest(preferences)), info.get("sha256"));
            assertNull(data.modSnapshot());
        }
        assertThrows(IOException.class,
            () -> MigrationPreview.read(MigrationPreview.Mode.ZIP, retired, target, "", VERSION, null));
        assertFalse(Files.exists(target.resolve(map)));
        assertTrue(BackupCatalog.list(target).isEmpty());
        fixture(target, map, "{\n  \"showGrid\": false,\n  \"local\": 42\n}\n".getBytes(StandardCharsets.UTF_8));
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.ZIP, current, target, "", VERSION, null);
        new MigrationSelection(preview.items).apply(Preset.ALL);
        preview.importInto(target, "", VERSION, new MigrationPlan(preview.items, false), null);
        assertEquals("{\n  \"showGrid\": true,\n  \"local\": 42\n}\n", text(target.resolve(map)));
        assertArrayEquals(Files.readAllBytes(other), Files.readAllBytes(current));
    }

    private static String fileInfo(byte[] bytes) {
        return "{\"size\":" + bytes.length + ",\"sha256\":\"" + Sha256.toHex(Sha256.sha256Digest().digest(bytes)) + "\"}";
    }

    @Test void corruptedUnselectedArchivePayloadRejectsImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        byte[] options = SOURCE_OPTIONS.getBytes(StandardCharsets.UTF_8);
        byte[] pack = Files.readAllBytes(source.resolve("resourcepacks/new.zip"));
        String manifest = "{\"formatVersion\":2,\"modVersion\":\"" + BuildVersion.VALUE + "\","
            + "\"exportedAt\":\"2026-12-31 15:00:00\",\"sourceInstance\":\"Fixture\",\"modpackVersion\":\"GTNH 2.9.3\","
            + "\"note\":\"\",\"items\":[{\"category\":\"PACK_ORDER\"},{\"category\":\"PACKS\"},{\"category\":\"SHOTS\"}],"
            + "\"files\":{\"options.txt\":" + fileInfo(options) + ",\"resourcepacks/new.zip\":" + fileInfo(pack)
            + ",\"screenshots/damaged.png\":" + fileInfo(new byte[]{0, 0, 0}) + "}}";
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
        selectPacks(preview);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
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
        var choices = new MigrationSelection(preview.items);
        choices.apply(Preset.CLEAR);
        for (MigrationItem item : preview.items) {
            if (item.category == MigrationItem.Category.TC_NODES) {
                assertEquals(MigrationItem.Risk.TC_NODES, item.riskKind());
                assertEquals(MigrationSelection.ToggleResult.NEEDS_CONFIRMATION, choices.toggle(item));
                assertTrue(choices.acceptPendingRisk());
            } else if (item.data() instanceof MigrationData.Server) {
                if (item.sourceKey.equals("chosen.invalid")) choices.toggle(item);
            } else if (NativeFeature.forCategory(item.category) != null) choices.toggle(item);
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
        var exportChoices = new MigrationSelection(export.items);
        exportChoices.apply(Preset.CLEAR);
        for (MigrationItem item : export.items)
            if (item.data() instanceof MigrationData.Server && item.sourceKey.equals("chosen.invalid")) exportChoices.toggle(item);
        Path archive = root.resolve("selected-servers.zip");
        export.exportTo(source, archive, false, "Fixture", VERSION, "", new MigrationPlan(export.items, false), null);
        try (DataSource data = DataSource.openResolved(archive)) {
            var list = NbtIo.readAuto(data.readFile("servers.dat")).getList("servers");
            assertEquals(1, list.size());
            assertEquals("chosen.invalid", ((NbtIo.Compound) list.items.get(0)).getString("ip", ""));
        }
    }

    @Test void changesAfterStagingAbortBeforePublishingNativeFiles(@TempDir Path root) throws IOException {
        String tile = "journeymap/data/mp/server_12345678~1234~1234~1234~123456789abc/DIM0/day/0,0.png";
        for (String change : List.of("tile", "address", "order")) {
            Path source = root.resolve(change).resolve("source"), target = root.resolve(change).resolve("target");
            fixture(source, tile, new byte[]{1});
            fixture(target, tile, new byte[]{1});
            fixture(source, "servers.dat", serverList("first.invalid", "second.invalid"));
            byte[] original = serverList("existing.invalid");
            fixture(target, "servers.dat", original);
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
            MigrationPlan plan = new MigrationPlan(preview.items, false);
            assertEquals(3, plan.selection().size());
            var listener = new MigrationProgress.Listener() {
                boolean changed;
                @Override public void onProgress(String message) {}
                @Override public void onImportProgress(String message, int percent) {
                    if (percent != 82) return; // After the ordinary file check, just before the final conflict check.
                    try {
                        if (change.equals("tile")) Files.delete(target.resolve(tile));
                        else fixture(source, "servers.dat", change.equals("order")
                            ? serverList("second.invalid", "first.invalid") : serverList("other.invalid", "second.invalid"));
                        changed = true;
                    } catch (IOException failure) { fail(failure); }
                }
            };
            assertThrows(IOException.class, () -> preview.importInto(target, "", VERSION, plan, listener), change);
            assertTrue(listener.changed, change);
            assertArrayEquals(original, Files.readAllBytes(target.resolve("servers.dat")));
            assertTrue(BackupCatalog.list(target).isEmpty());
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

    private static MigrationSelection selectPacks(MigrationPreview preview) {
        var choices = new MigrationSelection(preview.items);
        choices.apply(Preset.CLEAR);
        var packs = preview.items.stream().filter(item -> item.category == MigrationItem.Category.PACK_ORDER
            || item.category == MigrationItem.Category.PACKS).toList();
        assertTrue(choices.toggleGroup(packs));
        assertTrue(packs.stream().anyMatch(item -> item.selected() && item.category == MigrationItem.Category.PACK_ORDER),
            "Pack order must participate in the real preview");
        assertTrue(packs.stream().anyMatch(item -> item.selected() && item.category == MigrationItem.Category.PACKS),
            "Pack content must participate in the real preview");
        return choices;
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
