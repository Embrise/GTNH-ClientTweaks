package gtnhclienttweaks;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Options;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import java.io.IOException;

/** A settings screen edits the disk snapshot; loaded patches still reflect startup state. */
public final class ClientSettings {
    private Options options;

    private ClientSettings(Options options) {
        this.options = options;
    }

    public static ClientSettings load() throws IOException {
        return new ClientSettings(ConfigStore.load());
    }

    public static ClientSettings defaults() {
        return new ClientSettings(ConfigStore.defaults());
    }

    public boolean editable() { return options.editable(); }
    public boolean enabled(Toggle toggle) { return options.enabled(toggle); }
    public StorageLayout layout() { return options.layout; }

    public enum StationState {
        ACTIVE, STOP_PENDING, START_PENDING, OFF;

        public boolean allowsLayoutPreference() { return this != OFF; }
    }

    public StationState stationState() {
        boolean desired = enabled(Toggle.STATION_PATCH);
        if (Plugin.stationLoaded()) return desired ? StationState.ACTIVE : StationState.STOP_PENDING;
        return desired ? StationState.START_PENDING : StationState.OFF;
    }

    public boolean needsRestart() {
        return needsRestart(Toggle.STATION_PATCH) || needsRestart(Toggle.SCALE_PATCH);
    }

    public boolean needsRestart(Toggle toggle) {
        return switch (toggle) {
            case STATION_PATCH -> enabled(toggle) != Plugin.stationLoaded();
            case SCALE_PATCH -> enabled(toggle) != Plugin.scaleLoaded();
            case UPDATES, VERTICAL_SORT -> false;
        };
    }

    public void toggle(Toggle toggle) throws IOException {
        options = ConfigStore.edit(current -> current.toggle(toggle));
        if (toggle == Toggle.VERTICAL_SORT) Layout.apply(options);
    }

    public void selectLayout(StorageLayout mode) throws IOException {
        options = ConfigStore.edit(current -> current.withLayout(mode));
        Layout.apply(options);
    }

    public void reset() throws IOException {
        options = ConfigStore.edit(Options::resetPreferences);
        Layout.apply(options);
    }
}