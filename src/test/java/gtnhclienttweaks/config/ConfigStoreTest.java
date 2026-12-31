package gtnhclienttweaks.config;

import gtnhclienttweaks.config.ConfigStore.Toggle;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ConfigStoreTest {
    @TempDir Path game;

    private static Properties read(Path path) throws IOException {
        Properties p = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            p.load(reader);
        }
        return p;
    }

    @Test void firstLaunchCreatesOnlyTheNewFileAndResetKeepsTheSelectedScale() throws IOException {
        Path previous = game.resolve("config/GTNH-ClientTweaks.properties");
        Files.createDirectories(previous.getParent());
        byte[] original = "configVersion=2\nfractionalGuiScale=true\n".getBytes(StandardCharsets.UTF_8);
        Files.write(previous, original);
        Path file = game.resolve("config/GTNH-ClientTweaks/settings.properties");
        assertEquals(file, game.resolve(ConfigStore.PATH));
        var defaults = ConfigStore.load(file);
        assertTrue(defaults.editable());
        assertFalse(defaults.enabled(Toggle.SCALE_PATCH));
        assertTrue(defaults.enabled(Toggle.STATION_PATCH));
        assertTrue(defaults.enabled(Toggle.VERTICAL_SORT));
        assertTrue(defaults.enabled(Toggle.UPDATES));
        assertEquals("3", read(file).getProperty("configVersion"));
        assertEquals("vanilla", read(file).getProperty("scale"));

        ConfigStore.edit(file, current -> current.withHalfBase(3).withLayout(StorageLayout.MIRROR)
            .toggle(Toggle.VERTICAL_SORT).toggle(Toggle.UPDATES));
        var reloaded = ConfigStore.load(file);
        assertEquals(3, reloaded.halfBase);
        assertEquals(StorageLayout.MIRROR, reloaded.layout);
        assertFalse(reloaded.enabled(Toggle.VERTICAL_SORT));
        assertFalse(reloaded.enabled(Toggle.UPDATES));
        var reset = ConfigStore.edit(file, ConfigStore.Options::resetPreferences);
        assertEquals(StorageLayout.ADAPTIVE, reset.layout);
        assertTrue(reset.enabled(Toggle.VERTICAL_SORT));
        assertTrue(reset.enabled(Toggle.UPDATES));
        assertEquals("3.5", read(file).getProperty("scale"));
        ConfigStore.edit(file, options -> options.withHalfBase(0));
        assertEquals("vanilla", read(file).getProperty("scale"));
        assertArrayEquals(original, Files.readAllBytes(previous));
        try (var entries = Files.walk(game)) {
            assertEquals(2, entries.filter(Files::isRegularFile).count());
        }
    }

    @Test void unsupportedFilesStayUntouchedAndNeverProvidePreferences() throws IOException {
        Path file = game.resolve("settings.properties");
        for (String prefix : new String[]{"", "configVersion=2\n", "configVersion=4\n", "configVersion=bad\n"}) {
            byte[] bytes = (prefix + "fractionalGuiScale=true\nscale=4.5\n").getBytes(StandardCharsets.UTF_8);
            Files.write(file, bytes);
            var settings = ConfigStore.load(file);
            assertFalse(settings.editable());
            assertFalse(settings.enabled(Toggle.SCALE_PATCH));
            assertEquals(0, settings.halfBase);
            assertTrue(ConfigStore.preferences(read(file)).isEmpty());
            assertThrows(IOException.class, () -> ConfigStore.edit(file, ConfigStore.Options::resetPreferences));
            assertArrayEquals(bytes, Files.readAllBytes(file));
        }
    }

    @Test void partialSettingsOnlyTransferValidExplicitPreferences() throws IOException {
        Path file = game.resolve("settings.properties");
        byte[] bytes = ("# user comment\nconfigVersion=3\nscale=3.0\nunknown=keep\n"
            + "checkUpdates=invalid\nstorageLayout=mirror\nfractionalGuiScale=TRUE\n").getBytes(StandardCharsets.UTF_8);
        Files.write(file, bytes);
        var loaded = ConfigStore.load(file);
        assertEquals(0, loaded.halfBase);
        assertTrue(loaded.enabled(Toggle.VERTICAL_SORT));
        assertArrayEquals(bytes, Files.readAllBytes(file));
        var transferable = ConfigStore.preferences(read(file));
        assertEquals(2, transferable.size());
        assertEquals("true", transferable.get("fractionalGuiScale"));
        assertEquals("MIRROR", transferable.get("storageLayout"));
        ConfigStore.edit(file, current -> current.toggle(Toggle.UPDATES));
        var saved = read(file);
        assertEquals("false", saved.getProperty("checkUpdates"));
        assertEquals("keep", saved.getProperty("unknown"));
        assertEquals("vanilla", saved.getProperty("scale"));
        assertFalse(ConfigStore.preferences(saved).containsKey("unknown"));
    }

    @Test void halfStepAndDisplayBoundsUseTheSameRange() {
        var settings = ConfigStore.defaults();
        assertThrows(IllegalArgumentException.class, () -> settings.withHalfBase(1));
        assertThrows(IllegalArgumentException.class, () -> settings.withHalfBase(Integer.MAX_VALUE));
        Properties p = new Properties();
        p.setProperty("configVersion", "3");
        for (String raw : new String[]{"1.5", "3.0", "3.50", "3e2", "9999999.5", "2147483648.5"}) {
            p.setProperty("scale", raw);
            assertFalse(ConfigStore.preferences(p).containsKey("scale"), raw);
        }
        p.setProperty("scale", "2.5");
        assertEquals("2.5", ConfigStore.preferences(p).get("scale"));
    }
}
