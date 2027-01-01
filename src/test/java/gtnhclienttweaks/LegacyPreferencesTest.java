package gtnhclienttweaks;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.LegacyPreferences;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationSelection.Preset;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.BackupRestore;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class LegacyPreferencesTest {
    @Test void earlySwitchAndIntegerScaleRetainTheirOriginalMeaning() throws IOException {
        byte[] early = LegacyPreferences.convert("fractionalGuiScale=true\nbalancedStorage=false\nscale=3.5\n".getBytes(UTF_8));
        assertEquals("scale.enabled=true\nstation.enabled=false\nscale.half=3.5\n", new String(early, UTF_8));
        byte[] converted = LegacyPreferences.convert(("balancedStorage=false\nstorageLayout=mirror\nscale=3.0\n"
            + "checkUpdates= FALSE \nfractionalGuiScale=maybe\n").getBytes(UTF_8));
        assertEquals("updates.check=false\nstation.layout=MIRROR\nscale.half=off\n", new String(converted, UTF_8));
    }

    @TempDir Path game;
    private static final String PACK = "2.9.3";

    private static Path old(Path dir, String contents) throws IOException {
        Path old = dir.resolve("config/GTNH-ClientTweaks.properties");
        Files.createDirectories(old.getParent());
        return Files.write(old, contents.getBytes(UTF_8));
    }

    @Test void upgradePersistsWithoutEditingAndNeverReimports() throws IOException {
        Path file = game.resolve(ConfigStore.FILE);
        LegacyPreferences.upgrade(game);
        assertFalse(Files.exists(file));
        String raw = "configVersion=2\nfractionalGuiScale=true\nscale=2.5\nstorageLayoutEnabled=false\n"
            + "storageLayout=symmetric\nverticalStorageButtons=false\ncheckUpdates=false\nunknown=private\n";
        Path previous = old(game, raw);
        LegacyPreferences.upgrade(game);
        var current = ConfigStore.load(file);
        assertTrue(current.enabled(Toggle.SCALE_PATCH));
        assertFalse(current.enabled(Toggle.STATION_PATCH));
        assertFalse(current.enabled(Toggle.VERTICAL_SORT));
        assertFalse(current.enabled(Toggle.UPDATES));
        assertEquals(StorageLayout.SYMMETRIC, current.layout);
        assertEquals(2, current.halfBase);
        assertEquals(6, Files.readAllLines(file).size());
        assertArrayEquals(raw.getBytes(UTF_8), Files.readAllBytes(previous));
        ConfigStore.edit(file, ConfigStore.Options::resetPreferences);
        LegacyPreferences.upgrade(game);
        assertTrue(ConfigStore.load(file).enabled(Toggle.UPDATES));
        Files.delete(previous);
        assertEquals(2, ConfigStore.load(file).halfBase);
    }

    @Test void unreadableAndFutureFilesAreLeftAlone() throws IOException {
        Path file = game.resolve(ConfigStore.FILE);
        for (String raw : new String[]{"configVersion=3\ncheckUpdates=false", "scale=\\uXXXX", "scale=1.5"}) {
            Path previous = old(game, raw);
            LegacyPreferences.upgrade(game);
            assertFalse(Files.exists(file));
            assertArrayEquals(raw.getBytes(UTF_8), Files.readAllBytes(previous));
        }
        old(game, "checkUpdates=false\n");
        byte[] damaged = "station.layout=UNKNOWN".getBytes(UTF_8);
        Files.write(file, damaged);
        LegacyPreferences.upgrade(game);
        assertArrayEquals(damaged, Files.readAllBytes(file));
        assertThrows(IOException.class, () -> ConfigStore.load(file));
    }

    @Test void onlyReviewedChoicesCrossInstancesAndRestoreRecoversTheUpgradedFile() throws IOException {
        Path source = Files.createDirectory(game.resolve("source"));
        Path target = Files.createDirectory(game.resolve("target"));
        String raw = "configVersion=2\nstorageLayout=mirror\nscale=3.0\nunknown=private\n";
        Path previous = old(source, raw);
        old(target, "scale=3.5\ncheckUpdates=false\n");
        LegacyPreferences.upgrade(target);
        Path file = target.resolve(ConfigStore.FILE);
        byte[] before = Files.readAllBytes(file);
        MigrationPreview export = MigrationPreview.read(Mode.EXPORT, source, source, "", PACK, null);
        export.choices.apply(Preset.ALL);
        assertTrue(export.choices.toggleSetting(export.items.get(0), ConfigStore.FILE, "scale.half"));
        Path archive = game.resolve("selected.zip");
        export.exportTo(source, archive, null, "Fixture", PACK, "test", export.freeze(), null);
        try (DataSource zip = DataSource.openResolved(archive)) {
            assertFalse(zip.exists(LegacyPreferences.FILE));
            assertEquals("station.layout=MIRROR\n", new String(zip.readFile(ConfigStore.FILE), UTF_8));
        }
        MigrationPreview preview = MigrationPreview.read(Mode.ZIP, archive, target, "", PACK, null);
        preview.choices.apply(Preset.ALL);
        var imported = preview.importInto(target, "", PACK, preview.freeze(), null);
        var options = ConfigStore.load(file);
        assertEquals(StorageLayout.MIRROR, options.layout);
        assertFalse(options.enabled(Toggle.UPDATES));
        assertEquals(3, options.halfBase);
        BackupRestore.restore(target, imported.backupDir(), null);
        assertArrayEquals(before, Files.readAllBytes(file));

        MigrationPreview direct = MigrationPreview.read(Mode.INSTANCE, source, target, "", PACK, null);
        direct.choices.apply(Preset.ALL);
        direct.importInto(target, "", PACK, direct.freeze(), null);
        assertEquals(0, ConfigStore.load(file).halfBase);
        assertFalse(ConfigStore.load(file).enabled(Toggle.UPDATES));
        assertArrayEquals(raw.getBytes(UTF_8), Files.readAllBytes(previous));
        assertFalse(Files.exists(source.resolve(ConfigStore.FILE)));
    }

    @Test void recheckRejectsSourceEditsAndSwitchesToCurrentFormat() throws IOException {
        Path source = Files.createDirectory(game.resolve("from"));
        Path target = Files.createDirectory(game.resolve("to"));
        Path previous = old(source, "storageLayout=MIRROR\n");
        for (Path changed : new Path[]{previous, source.resolve(ConfigStore.FILE)}) {
            MigrationPreview preview = MigrationPreview.read(Mode.INSTANCE, source, target, "", PACK, null);
            preview.choices.apply(Preset.ALL);
            assertEquals(1, preview.items.size());
            var plan = preview.freeze();
            Files.write(changed, (changed.equals(previous) ? "storageLayout=MIRROR\n#changed" : "station.layout=MIRROR\n").getBytes(UTF_8));
            assertThrows(MigrationPreview.PreflightFailure.class, () -> preview.importInto(target, "", PACK, plan, null));
            assertFalse(Files.exists(target.resolve(ConfigStore.FILE)));
        }
    }
}
