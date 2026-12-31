package gtnhclienttweaks.config;

import gtnhclienttweaks.config.ConfigStore.Options;
import gtnhclienttweaks.config.ConfigStore.Toggle;

/** Loaded by the core plugin before mod initialization. Keep the Java 8 base independent of record stubs. */
public final class LoadedPatches {
    private static volatile LoadedPatches current = new LoadedPatches(false, false, 0);
    public final boolean scale, station;
    public final int halfBase;

    private LoadedPatches(boolean scale, boolean station, int halfBase) {
        this.scale = scale;
        this.station = station;
        this.halfBase = halfBase;
    }

    public LoadedPatches(Options startup) {
        this(startup.enabled(Toggle.SCALE_PATCH), startup.enabled(Toggle.STATION_PATCH), startup.halfBase);
    }

    public static LoadedPatches current() { return current; }

    public static LoadedPatches capture(Options startup) {
        LoadedPatches loaded = new LoadedPatches(startup);
        current = loaded;
        return loaded;
    }

    public enum StationState {
        ACTIVE, STOP_PENDING, START_PENDING, OFF;

        public boolean allowsLayoutPreference() { return this != OFF; }
    }

    public StationState stationState(Options preferences) {
        boolean desired = preferences.enabled(Toggle.STATION_PATCH);
        if (station) return desired ? StationState.ACTIVE : StationState.STOP_PENDING;
        return desired ? StationState.START_PENDING : StationState.OFF;
    }

    public boolean needsRestart(Options preferences, Toggle toggle) {
        return switch (toggle) {
            case STATION_PATCH -> preferences.enabled(toggle) != station;
            case SCALE_PATCH -> preferences.enabled(toggle) != scale;
            case UPDATES, VERTICAL_SORT -> false;
        };
    }
}
