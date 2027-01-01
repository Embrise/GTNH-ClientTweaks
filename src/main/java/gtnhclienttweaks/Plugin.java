package gtnhclienttweaks;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.LegacyPreferences;
import gtnhclienttweaks.station.Layout;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.io.*;
import java.util.*;

@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1100)
@IFMLLoadingPlugin.TransformerExclusions("gtnhclienttweaks.")
public final class Plugin implements IFMLLoadingPlugin {
    private static volatile ConfigStore.Options startup;

    public static boolean scaleLoaded() {
        return startup != null && startup.enabled(Toggle.SCALE_PATCH);
    }

    public static boolean stationLoaded() {
        return startup != null && startup.enabled(Toggle.STATION_PATCH);
    }

    public static int initialHalfBase() {
        return startup == null ? 0 : startup.halfBase;
    }

    public String[] getASMTransformerClass() {
        LegacyPreferences.upgrade(java.nio.file.Paths.get("."));
        ConfigStore.Options settings;
        try {
            settings = ConfigStore.load();
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[GTNH-ClientTweaks] Cannot read configuration, using defaults: " + e);
            settings = ConfigStore.defaults();
        }
        List<String> patches = new ArrayList<>();
        startup = settings;
        if (scaleLoaded()) patches.add("gtnhclienttweaks.scale.ScalePatch");
        Layout.apply(settings);
        if (stationLoaded()) patches.add("gtnhclienttweaks.station.StationPatch");
        System.out.println("[GTNH-ClientTweaks] Enabled: " + patches);
        return patches.toArray(new String[0]);
    }

    public String getModContainerClass() { return null; }
    public String getSetupClass() { return null; }
    public void injectData(Map<String, Object> data) {}
    public String getAccessTransformerClass() { return null; }
}
