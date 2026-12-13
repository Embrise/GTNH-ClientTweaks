package gtnhclienttweaks;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.io.*;
import java.nio.file.*;
import java.util.*;

@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1100)
@IFMLLoadingPlugin.TransformerExclusions("gtnhclienttweaks.")
public final class Plugin implements IFMLLoadingPlugin {
    static final Path CONFIG = ConfigStore.PATH;

    static Properties readSettings() throws IOException {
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
        if (ConfigStore.readBoolean(settings, "fractionalGuiScale", true)) patches.add("gtnhclienttweaks.ScalePatch");
        Layout.current = Layout.read(settings);
        patches.add("gtnhclienttweaks.StationPatch");
        System.out.println("[GTNH-ClientTweaks] Enabled: " + patches);
        return patches.toArray(new String[0]);
    }

    public String getModContainerClass() { return null; }
    public String getSetupClass() { return null; }
    public void injectData(Map<String, Object> data) {}
    public String getAccessTransformerClass() { return null; }
}
