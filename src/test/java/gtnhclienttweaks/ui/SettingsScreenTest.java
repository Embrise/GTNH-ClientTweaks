package gtnhclienttweaks.ui;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.LoadedPatches;
import gtnhclienttweaks.config.LoadedPatches.StationState;
import gtnhclienttweaks.config.StorageLayout;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SettingsScreenTest {
    @Test void eachButtonUsesItsOwnLayoutForTitleHintAndSave(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("settings.properties");
        for (StorageLayout mode : StorageLayout.values()) {
            var button = new SettingsScreen.LayoutButton(mode, 0, 0, 150, "");
            assertEquals(mode.title(), button.displayString);
            assertEquals(mode.hint(), button.mode.hint());
            ConfigStore.edit(file, button::select);
            assertEquals(mode, ConfigStore.load(file).layout);
        }
    }

    @Test void pendingPreferencesDoNotChangeLoadedPatches() {
        var defaults = ConfigStore.defaults();
        var edited = defaults.toggle(Toggle.SCALE_PATCH).toggle(Toggle.STATION_PATCH);
        var before = new LoadedPatches(defaults);
        assertEquals(StationState.ACTIVE, before.stationState(defaults));
        assertEquals(StationState.STOP_PENDING, before.stationState(edited));
        assertTrue(before.needsRestart(edited, Toggle.STATION_PATCH));
        assertTrue(before.needsRestart(edited, Toggle.SCALE_PATCH));
        assertFalse(before.needsRestart(edited.toggle(Toggle.VERTICAL_SORT), Toggle.VERTICAL_SORT));
        var after = new LoadedPatches(edited);
        assertEquals(StationState.OFF, after.stationState(edited));
        assertEquals(StationState.START_PENDING, after.stationState(defaults));
        assertTrue(after.stationState(defaults).allowsLayoutPreference());
        assertTrue(before.stationState(edited).allowsLayoutPreference());
        assertFalse(after.stationState(edited).allowsLayoutPreference());
        assertFalse(after.needsRestart(edited, Toggle.STATION_PATCH));
        assertFalse(after.needsRestart(edited, Toggle.SCALE_PATCH));
    }
}
