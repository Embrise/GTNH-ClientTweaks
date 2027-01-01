package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.source.TransferManifest.FileInfo;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.MigrationProgress.ImportStage;
import gtnhclienttweaks.migration.model.MigrationData;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport.Change;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.MigrationSelection.Preset;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.source.ArchiveDiscovery;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.TransferManifest;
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

    @Test void onlyReviewedClientPreferencesCrossTheArchiveBoundary(@TempDir Path root) throws IOException {
        Path source = Files.createDirectory(root.resolve("from"));
        Path target = Files.createDirectory(root.resolve("to"));
        String previous = "config/GTNH-ClientTweaks.properties";
        fixture(source, previous, "configVersion=2\ncheckUpdates=false\n".getBytes(StandardCharsets.UTF_8));
        fixture(target, previous, "untouched".getBytes(StandardCharsets.UTF_8));
        fixture(source, ConfigStore.FILE, "station.verticalButtons=false\nscale.half=3.5\n".getBytes(StandardCharsets.UTF_8));
        fixture(target, ConfigStore.FILE, "updates.check=false\n".getBytes(StandardCharsets.UTF_8));
        MigrationPreview export = MigrationPreview.read(Mode.EXPORT, source, source, "", VERSION, null);
        assertEquals(1, export.items.size());
        var selected = export.choices;
        selected.apply(Preset.CLEAR);
        selected.toggle(export.items.get(0));
        assertTrue(selected.toggleSetting(export.items.get(0), ConfigStore.FILE, "scale.half"));
        Path archive = root.resolve("options.zip");
        export.exportTo(source, archive, null, "Fixture", VERSION, "test", export.freeze(), null);
        try (DataSource zip = DataSource.openResolved(archive)) {
            assertFalse(zip.exists(previous));
            assertEquals("station.verticalButtons=false\n", new String(zip.readFile(ConfigStore.FILE), StandardCharsets.UTF_8));
        }
        MigrationPreview preview = MigrationPreview.read(Mode.ZIP, archive, target, "", VERSION, null);
        var choices = preview.choices;
        choices.apply(Preset.CLEAR);
        choices.toggle(preview.items.get(0));
        var imported = preview.importInto(target, "", VERSION, preview.freeze(), null);
        var actual = ConfigStore.load(target.resolve(ConfigStore.FILE));
        assertFalse(actual.enabled(ConfigStore.Toggle.VERTICAL_SORT));
        assertFalse(actual.enabled(ConfigStore.Toggle.UPDATES));
        assertEquals(0, actual.halfBase);
        assertEquals(ClientTweaksPaths.backups(target), imported.backupDir().getParent());
        Path config = target.resolve(ConfigStore.FILE);
        byte[] migrated = Files.readAllBytes(config);
        var restored = BackupRestore.restore(target, imported.backupDir(), null);
        assertEquals("updates.check=false\n", text(config));
        BackupRestore.restore(target, restored.undoBackup(), null);
        assertArrayEquals(migrated, Files.readAllBytes(config));
        assertEquals("untouched", text(target.resolve(previous)));
    }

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

        MigrationPreview preview = MigrationPreview.read(Mode.INSTANCE, source, target, "", VERSION, null);
        assertEquals("GTNH 2.9.0", preview.source.modpackVersion);
        var choices = preview.choices;
        choices.apply(Preset.CLEAR);
        boolean ordinary = false, changedDefault = false, ruleSelected = false;
        for (MigrationItem item : preview.items) {
            if (item.category == MigrationItem.Category.GAME || item.category == MigrationItem.Category.KEYS
                    || item.category == MigrationItem.Category.CUSTOM_CFG) choices.toggle(item);
            if (item.category == MigrationItem.Category.GAME) {
                ordinary = "true".equals(item.settings().selectedValues(keys).get("fullscreen"));
            } else if (item.category == MigrationItem.Category.KEYS) {
                assertTrue(item.settings().comparisons().get(keys).changedDefaults.containsKey(radial));
                assertFalse(item.settings().includesSetting(keys, radial));
                assertFalse(item.settings().includesSetting(keys, book));
                assertTrue(choices.toggleSetting(item, keys, radial));
                changedDefault = "24".equals(item.settings().selectedValues(keys).get(radial));
            } else if (item.category == MigrationItem.Category.CUSTOM_CFG) {
                ruleSelected = "false".equals(item.settings().selectedValues(config).get("features.networkfeatures.B:Channels"));
            }
        }
        assertTrue(ordinary && changedDefault && ruleSelected);
        MigrationPlan plan = preview.freeze();
        MigrationReport result = preview.importInto(target, "", VERSION, plan, null);
        assertEquals(2, result.count(Change.SETTINGS));
        assertEquals("fullscreen:true\nkey_key.forward:42\n" + radial + ":24\n" + book + ":0\nunknown:keep\n",
            text(target.resolve(keys)));
        assertEquals(String.format(rule, "false"), text(target.resolve(config)));
    }

    @Test void importUsesReviewedPackOrderAndCopiesSelectedPack(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(Mode.INSTANCE, source, target, "", VERSION, null);
        var choices = selectPacks(preview);
        MigrationPlan plan = preview.freeze();
        choices.apply(Preset.CLEAR);
        assertTrue(plan.selection().stream().allMatch(MigrationItem::selected));
        MigrationReport result = preview.importInto(target, "", VERSION, plan, null);

        String options = text(target.resolve("options.txt"));
        assertTrue(options.contains("resourcePacks:[\"shared.zip\",\"new.zip\"]"), options);
        assertFalse(options.contains("missing.zip"));
        assertArrayEquals(Files.readAllBytes(source.resolve("resourcepacks/new.zip")),
            Files.readAllBytes(target.resolve("resourcepacks/new.zip")));
        assertEquals(1, result.count(Change.EXTRAS));
        assertEquals(1, result.count(Change.SETTINGS));
        assertNotNull(result.backupDir());
    }

    @Test void changedTargetPackAvailabilityRejectsReviewedImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(Mode.INSTANCE, source, target, "", VERSION, null);
        selectPacks(preview);
        MigrationPlan plan = preview.freeze();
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
        MigrationPreview preview = MigrationPreview.read(Mode.EXPORT, source, source, "", VERSION, null);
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
        MigrationPlan plan = preview.freeze();
        Path destination = root.resolve("migration.zip");
        var result = preview.exportTo(source, destination, null, "Fixture", VERSION, "", plan, null);

        assertEquals(destination, result.path);
        var listing = ArchiveDiscovery.peek(destination);
        assertNotNull(listing);
        assertEquals("Fixture", listing.sourceInstance);
        assertEquals(2, listing.fileCount);
        assertEquals(plan.selection().size(), listing.counts.values().stream().mapToInt(Integer::intValue).sum());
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
        assertEquals(2, result.fileCount);
        assertEquals(listing.counts, result.counts);
        assertEquals(listing.exportedAt, result.exportedAt);
        assertEquals(combined, text(source.resolve("options.txt")));
    }

    @Test void mapPreferencesRoundTripThroughTheCurrentPackageDirectory(@TempDir Path root) throws IOException {
        String map = "journeymap/config/5.2/journeymap.minimap.config";
        Path source = Files.createDirectories(root.resolve("source/.minecraft"));
        Path target = Files.createDirectories(root.resolve("target/minecraft"));
        Path current = ClientTweaksPaths.packages(source).resolve("current.zip");
        byte[] preferences = "{\n  \"showGrid\": true\n}\n".getBytes(StandardCharsets.UTF_8);
        fixture(source, map, preferences);
        MigrationPreview export = MigrationPreview.read(Mode.EXPORT, source, source, "", VERSION, null);
        export.choices.apply(Preset.ALL);
        export.exportTo(source, current, null, "Fixture", VERSION, "test\nnote", export.freeze(), null);

        // A second copy in the retired directory must not appear in either instance.
        Path other = Files.createDirectory(source.resolve("gtnh-migration-exports")).resolve("copy.zip");
        Files.copy(current, other);
        Path retired = current.resolveSibling("unsupported.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(retired))) {
            zip.putNextEntry(new ZipEntry("gtnh-migration-manifest.json"));
            zip.write("{\"formatVersion\":1,\"items\":[]}".getBytes(StandardCharsets.UTF_8));
        }
        for (Path instance : List.of(source, target)) {
            var found = ArchiveDiscovery.find(instance, null);
            // Unsupported files in exports remain visible for diagnostics only.
            assertEquals(List.of(current, retired), found.stream().map(zip -> zip.path).toList());
            assertTrue(found.get(1).exportedAt.isEmpty());
            assertTrue(found.get(1).counts.isEmpty());
            assertEquals(1, found.get(0).fileCount);
            assertEquals("test note", found.get(0).note);
            assertEquals(BuildVersion.VALUE, found.get(0).modVersion);
        }
        try (DataSource data = DataSource.openResolved(current)) {
            data.verifyContents(null);
            var manifest = MiniJson.asObject(MiniJson.parseMetadata(
                new String(data.readFile(TransferManifest.ENTRY), StandardCharsets.UTF_8)));
            assertArrayEquals(preferences, data.readFile(map));
            var info = MiniJson.asObject(MiniJson.asObject(manifest.get("files")).get(map));
            assertEquals(preferences.length, MiniJson.asInt(info.get("size"), -1));
            assertEquals(Sha256.toHex(Sha256.sha256Digest().digest(preferences)), info.get("sha256"));
            assertNull(data.modSnapshot());
        }
        assertThrows(IOException.class,
            () -> MigrationPreview.read(Mode.ZIP, retired, target, "", VERSION, null));
        assertFalse(Files.exists(target.resolve(map)));
        assertTrue(BackupCatalog.list(target).isEmpty());
        fixture(target, map, "{\n  \"showGrid\": false,\n  \"local\": 42\n}\n".getBytes(StandardCharsets.UTF_8));
        MigrationPreview preview = MigrationPreview.read(Mode.ZIP, current, target, "", VERSION, null);
        preview.choices.apply(Preset.ALL);
        preview.importInto(target, "", VERSION, preview.freeze(), null);
        assertEquals("{\n  \"showGrid\": true,\n  \"local\": 42\n}\n", text(target.resolve(map)));
        assertArrayEquals(Files.readAllBytes(other), Files.readAllBytes(current));
    }

    @Test void exportNeverReplacesAnInputOrAChangedDestination(@TempDir Path root) throws IOException {
        Path game = source(root), input = game.resolve("resourcepacks/new.zip");
        var preview = MigrationPreview.read(Mode.EXPORT, game, game, "", VERSION, null);
        selectPacks(preview);
        var plan = preview.freeze();
        var same = ExportDestination.approvedReplacement(input, input);
        assertNotNull(same);
        byte[] bytes = Files.readAllBytes(input);
        assertThrows(IOException.class, () -> preview.exportTo(game, input, same, "Fixture", VERSION, "", plan, null));
        assertArrayEquals(bytes, Files.readAllBytes(input));

        Path target = Files.write(root.resolve("archive.zip"), new byte[]{1});
        var approved = ExportDestination.approvedReplacement(target, target);
        assertNotNull(approved);
        Files.write(target, new byte[]{2, 3});
        assertThrows(IOException.class, () -> preview.exportTo(game, target, approved, "Fixture", VERSION, "", plan, null));
        assertArrayEquals(new byte[]{2, 3}, Files.readAllBytes(target));
        assertThrows(IOException.class, () -> preview.exportTo(game, target, null, "Fixture", VERSION, "", plan, null));
    }

    @Test void corruptedUnselectedArchivePayloadRejectsImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        byte[] options = SOURCE_OPTIONS.getBytes(StandardCharsets.UTF_8);
        byte[] pack = Files.readAllBytes(source.resolve("resourcepacks/new.zip"));
        Path archive = root.resolve("damaged.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            TransferManifest.write(zip, "Fixture", VERSION, "",
                List.of(MigrationItem.simple(MigrationItem.Category.PACKS, "new.zip", "")), java.util.Map.of(
                "options.txt", new FileInfo(options.length, Sha256.toHex(Sha256.sha256Digest().digest(options))),
                "resourcepacks/new.zip", new FileInfo(pack.length, Sha256.toHex(Sha256.sha256Digest().digest(pack))),
                "screenshots/damaged.png", new FileInfo(3, "0000000000000000000000000000000000000000000000000000000000000000")), null);
            zip.putNextEntry(new ZipEntry("options.txt"));
            zip.write(options);
            zip.putNextEntry(new ZipEntry("resourcepacks/new.zip"));
            zip.write(pack);
            zip.putNextEntry(new ZipEntry("screenshots/damaged.png"));
            zip.write(new byte[]{1, 2, 3});
        }
        MigrationPreview preview = MigrationPreview.read(Mode.ZIP, archive, target, "", VERSION, null);
        selectPacks(preview);
        MigrationPlan plan = preview.freeze();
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

        MigrationPreview preview = MigrationPreview.read(Mode.INSTANCE, source, target, player, VERSION, null);
        var choices = preview.choices;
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
        MigrationPlan plan = preview.freeze();
        assertEquals(5, plan.selection().size());

        assertThrows(MigrationPreview.PreflightFailure.class,
            () -> preview.importInto(target, "different-player", VERSION, plan, null));
        assertTrue(BackupCatalog.list(target).isEmpty());

        // A newly appeared, unapproved native conflict must still abort before any writes.
        fixture(target, favorites, "external\n".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> preview.importInto(target, player, VERSION, plan, null));
        assertFalse(Files.exists(target.resolve(vp)));
        assertArrayEquals(oldServers, Files.readAllBytes(target.resolve("servers.dat")));
        Files.delete(target.resolve(favorites));

        MigrationReport result = preview.importInto(target, player, VERSION, plan, null);
        assertEquals(5, result.filesWritten());
        assertEquals(1, result.count(Change.VEINS));
        assertEquals(1, result.count(Change.WAYPOINTS));
        assertEquals(1, result.count(Change.NODES));
        assertEquals(1, result.count(Change.BOOKMARKS));
        assertEquals(1, result.count(Change.SERVERS));
        assertArrayEquals(vein, Files.readAllBytes(target.resolve(vp)));
        assertArrayEquals(waypoint, Files.readAllBytes(target.resolve(map)));
        assertArrayEquals(node, Files.readAllBytes(target.resolve(nodes)));
        assertArrayEquals(favorite, Files.readAllBytes(target.resolve(favorites)));
        assertEquals(2, NbtIo.readAuto(Files.readAllBytes(target.resolve("servers.dat"))).getList("servers").size());
        BackupRestore.restore(target, result.backupDir(), null);
        assertArrayEquals(oldServers, Files.readAllBytes(target.resolve("servers.dat")));
        for (String path : List.of(vp, map, nodes, favorites)) assertFalse(Files.exists(target.resolve(path)));

        MigrationPreview export = MigrationPreview.read(Mode.EXPORT, source, source, player, VERSION, null);
        var exportChoices = export.choices;
        exportChoices.apply(Preset.CLEAR);
        for (MigrationItem item : export.items)
            if (item.data() instanceof MigrationData.Server && item.sourceKey.equals("chosen.invalid")) exportChoices.toggle(item);
        Path archive = root.resolve("selected-servers.zip");
        export.exportTo(source, archive, null, "Fixture", VERSION, "", export.freeze(), null);
        try (DataSource data = DataSource.openResolved(archive)) {
            var list = NbtIo.readAuto(data.readFile("servers.dat")).getList("servers");
            assertEquals(1, list.size());
            assertEquals("chosen.invalid", ((NbtIo.Compound) list.items.get(0)).getString("ip", ""));
        }
    }

    @Test void repeatedBookmarkConflictDoesNotWriteOrBackUpAgain(@TempDir Path root) throws IOException {
        Path source = root.resolve("from"), target = root.resolve("to");
        String file = "saves/NEI/global/bookmarks.ini";
        String header = "; {\"groups\":{\"1\":{\"viewmode\":\"default\"}}}\n";
        byte[] local = (header + "{\"groupId\":1,\"id\":7}\n").getBytes(StandardCharsets.UTF_8);
        byte[] incoming = (header + "{\"groupId\":1,\"id\":8}\n").getBytes(StandardCharsets.UTF_8);
        fixture(source, file, incoming);
        fixture(target, file, local);

        var first = importConflict(Mode.INSTANCE, source, target, MigrationItem.Risk.NEI_CONFLICT);
        assertEquals(1, first.count(Change.BOOKMARKS));
        assertEquals(1, first.filesWritten());
        String merged = text(target.resolve(file));
        assertTrue(merged.endsWith("{\"groupId\":1,\"id\":7}\n{\"groupId\":2,\"id\":8}\n"), merged);
        var export = MigrationPreview.read(Mode.EXPORT, source, source, "", VERSION, null);
        Path zip = root.resolve("bookmarks.zip");
        export.exportTo(source, zip, null, "Fixture", VERSION, "", export.freeze(), null);
        for (var repeat : List.of(importConflict(Mode.INSTANCE, source, target, MigrationItem.Risk.NEI_CONFLICT),
                importConflict(Mode.ZIP, zip, target, MigrationItem.Risk.NEI_CONFLICT))) {
            assertEquals(0, repeat.count(Change.BOOKMARKS));
            assertEquals(0, repeat.filesWritten());
            assertNull(repeat.backupDir());
        }
        assertEquals(merged, text(target.resolve(file)));
        assertEquals(1, BackupCatalog.list(target).size());
        BackupRestore.restore(target, first.backupDir(), null);
        assertArrayEquals(local, Files.readAllBytes(target.resolve(file)));
        assertArrayEquals(incoming, Files.readAllBytes(source.resolve(file)));
    }

    @Test void mapAdditionsAndMergedTilesAreCountedOnceAndCanBeRestored(@TempDir Path root) throws IOException {
        Path source = root.resolve("from"), target = root.resolve("to");
        String map = "journeymap/data/mp/server_12345678~1234~1234~1234~123456789abc/";
        String point = map + "waypoints/home.json", renamed = map + "waypoints/home_2.json";
        String fill = map + "DIM0/surface/0,0.png", add = map + "DIM0/surface/0,1.png";
        byte[] local = "{\"name\":\"home\",\"x\":1,\"y\":64,\"z\":2}".getBytes(StandardCharsets.UTF_8);
        byte[] incoming = "{\"name\":\"home\",\"x\":9,\"y\":64,\"z\":2}".getBytes(StandardCharsets.UTF_8);
        byte[] empty = tile(0), full = tile(0xff112233);
        fixture(target, point, local);
        fixture(target, fill, empty);
        fixture(source, point, incoming);
        fixture(source, fill, full);
        fixture(source, add, full);
        var timestamp = java.nio.file.attribute.FileTime.fromMillis(1600000000000L);
        Files.setLastModifiedTime(source.resolve(point), timestamp);
        Files.setLastModifiedTime(source.resolve(add), timestamp);

        var first = importConflict(Mode.INSTANCE, source, target, MigrationItem.Risk.JM_CONFLICT);
        assertEquals(3, first.filesWritten());
        assertEquals(1, first.count(Change.WAYPOINTS));
        assertEquals(2, first.count(Change.TILES));
        assertArrayEquals(local, Files.readAllBytes(target.resolve(point)));
        assertArrayEquals(incoming, Files.readAllBytes(target.resolve(renamed)));
        assertArrayEquals(full, Files.readAllBytes(target.resolve(add)));
        assertEquals(0xff112233, javax.imageio.ImageIO.read(target.resolve(fill).toFile()).getRGB(0, 0));
        for (String path : List.of(renamed, add)) assertEquals(timestamp, Files.getLastModifiedTime(target.resolve(path)));

        var repeat = importConflict(Mode.INSTANCE, source, target, MigrationItem.Risk.JM_CONFLICT);
        assertEquals(0, repeat.filesWritten());
        assertTrue(repeat.changes().isEmpty());
        assertNull(repeat.backupDir());
        BackupRestore.restore(target, first.backupDir(), null);
        assertArrayEquals(local, Files.readAllBytes(target.resolve(point)));
        assertArrayEquals(empty, Files.readAllBytes(target.resolve(fill)));
        for (String path : List.of(renamed, add)) assertFalse(Files.exists(target.resolve(path)));
    }

    private static byte[] tile(int pixel) throws IOException {
        var image = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, pixel);
        var buffer = new java.io.ByteArrayOutputStream();
        assertTrue(javax.imageio.ImageIO.write(image, "png", buffer));
        return buffer.toByteArray();
    }

    private static MigrationReport importConflict(Mode mode, Path source, Path target, MigrationItem.Risk risk) throws IOException {
        var preview = MigrationPreview.read(mode, source, target, "", VERSION, null);
        assertEquals(1, preview.items.size());
        var item = preview.items.get(0);
        assertEquals(risk, item.riskKind());
        assertEquals(MigrationSelection.ToggleResult.NEEDS_CONFIRMATION, preview.choices.toggle(item));
        assertTrue(preview.choices.acceptPendingRisk());
        return preview.importInto(target, "", VERSION, preview.freeze(), null);
    }

    @Test void aServerListChangedAfterStagingCannotBeImported(@TempDir Path root) throws IOException {
        Path source = root.resolve("source"), game = root.resolve("target");
        byte[] original = serverList("local.invalid");
        fixture(source, "servers.dat", serverList("first.invalid", "second.invalid"));
        fixture(game, "servers.dat", original);
        var preview = MigrationPreview.read(Mode.INSTANCE, source, game, "", VERSION, null);
        var plan = preview.freeze();
        assertEquals(2, plan.selection().size());
        var progress = new MigrationProgress.Listener() {
            boolean reordered;
            @Override public void onProgress(String message) {}
            @Override public void onImportProgress(ImportStage stage, String message, int percent) {
                if (stage != ImportStage.VERIFY_FILES || reordered) return;
                try {
                    fixture(source, "servers.dat", serverList("second.invalid", "first.invalid"));
                    reordered = true;
                } catch (IOException failure) { fail(failure); }
            }
        };
        assertThrows(IOException.class, () -> preview.importInto(game, "", VERSION, plan, progress));
        assertTrue(progress.reordered);
        assertArrayEquals(original, Files.readAllBytes(game.resolve("servers.dat")));
        assertTrue(BackupCatalog.list(game).isEmpty());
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
        var choices = preview.choices;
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
