package gtnhclienttweaks;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import java.io.IOException;
import java.util.Properties;

/** Editable preferences and their effect on this running client. */
public final class ClientSettings {
    private Properties values;

    private ClientSettings(Properties values) {
        this.values = values;
    }

    public static ClientSettings load() throws IOException {
        return new ClientSettings(ConfigStore.load());
    }

    public static ClientSettings defaults() {
        return new ClientSettings(ConfigStore.defaults());
    }

    public boolean editable() {
        return !ConfigStore.newer(values);
    }

    public boolean enabled(String key) {
        return ConfigStore.enabled(values, key);
    }

    public StorageLayout layout() {
        return StorageLayout.read(values);
    }

    public enum StationState {
        ACTIVE, STOP_PENDING, START_PENDING, OFF;

        public boolean allowsLayoutPreference() { return this != OFF; }
    }

    public StationState stationState() {
        boolean desired = enabled(ConfigStore.STATION_PATCH);
        if (Plugin.stationLoaded) return desired ? StationState.ACTIVE : StationState.STOP_PENDING;
        return desired ? StationState.START_PENDING : StationState.OFF;
    }

    public boolean needsRestart() {
        return needsRestart(ConfigStore.STATION_PATCH) || needsRestart(ConfigStore.SCALE_PATCH);
    }

    public boolean needsRestart(String key) {
        return ConfigStore.STATION_PATCH.equals(key) && enabled(key) != Plugin.stationLoaded
            || ConfigStore.SCALE_PATCH.equals(key) && enabled(key) != Plugin.scaleLoaded;
    }

    public void toggle(String key) throws IOException {
        if (!ConfigStore.SCALE_PATCH.equals(key) && !ConfigStore.STATION_PATCH.equals(key)
                && !ConfigStore.UPDATES.equals(key) && !ConfigStore.VERTICAL_SORT.equals(key))
            throw new IllegalArgumentException(key);
        Properties next = ConfigStore.load();
        next.setProperty(key, Boolean.toString(!enabled(key)));
        save(next, ConfigStore.VERTICAL_SORT.equals(key));
    }

    public void selectLayout(StorageLayout mode) throws IOException {
        Properties next = ConfigStore.load();
        mode.store(next);
        save(next, true);
    }

    public void reset() throws IOException {
        save(ConfigStore.resetPreferences(ConfigStore.load()), true);
    }

    private void save(Properties next, boolean applyLayout) throws IOException {
        if (!editable()) throw new IOException("Newer configuration is read-only");
        ConfigStore.write(next);
        values = next;
        if (applyLayout) Layout.apply(values);
    }
}
