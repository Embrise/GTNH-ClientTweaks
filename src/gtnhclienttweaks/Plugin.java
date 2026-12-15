package gtnhclienttweaks;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.io.*;
import java.nio.file.*;
import java.util.*;

@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1100)
@IFMLLoadingPlugin.TransformerExclusions("gtnhclienttweaks.")
public final class Plugin implements IFMLLoadingPlugin {
    public static boolean scaleLoaded;
    public static boolean stationLoaded;

    public static final Path CONFIG = ConfigStore.PATH;

    public static Properties readSettings() throws IOException {
        return ConfigStore.load();
    }

    public String[] getASMTransformerClass() {
        Properties settings;
        try {
            settings = ConfigStore.load();
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[GTNH-ClientTweaks] Cannot read configuration, using defaults: " + e);
            settings = new Properties();
        }
        List<String> patches = new ArrayList<>();
        scaleLoaded = ConfigStore.enabled(settings, ConfigStore.SCALE_PATCH);
        stationLoaded = ConfigStore.enabled(settings, ConfigStore.STATION_PATCH);
        if (scaleLoaded) patches.add("gtnhclienttweaks.scale.ScalePatch");
        Layout.current = StorageLayout.read(settings);
        if (stationLoaded) patches.add("gtnhclienttweaks.station.StationPatch");
        System.out.println("[GTNH-ClientTweaks] Enabled: " + patches);
        return patches.toArray(new String[0]);
    }

    public String getModContainerClass() { return null; }
    public String getSetupClass() { return null; }
    public void injectData(Map<String, Object> data) {}
    public String getAccessTransformerClass() { return null; }
}
