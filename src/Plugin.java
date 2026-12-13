package gtnhclienttweaks;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.io.*;
import java.nio.file.*;
import java.util.*;

@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1100)
@IFMLLoadingPlugin.TransformerExclusions("gtnhclienttweaks.")
public final class Plugin implements IFMLLoadingPlugin {
    static boolean scaleInstalled;
    static final Path CONFIG = Paths.get("config", "GTNH-ClientTweaks.properties");

    static Properties readSettings() throws IOException {
        Properties settings = new Properties();
        Files.createDirectories(CONFIG.getParent());
        if (Files.notExists(CONFIG)) {
            Files.write(CONFIG, Arrays.asList("# Restart Minecraft after editing.",
                    "fractionalGuiScale=true", "storageLayout=ADAPTIVE", "scale=3.0"), StandardOpenOption.CREATE_NEW);
        }
        try (Reader reader = Files.newBufferedReader(CONFIG)) {
            settings.load(reader);
        }
        return settings;
    }

    public String[] getASMTransformerClass() {
        Properties settings;
        try {
            settings = readSettings();
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[GTNH-ClientTweaks] Cannot read configuration, using defaults: " + e);
            settings = new Properties();
        }
        List<String> patches = new ArrayList<>();
        scaleInstalled = enabled(settings, "fractionalGuiScale");
        if (scaleInstalled) patches.add("gtnhclienttweaks.ScalePatch");
        Layout.current = Layout.read(settings);
        patches.add("gtnhclienttweaks.StationPatch");
        System.out.println("[GTNH-ClientTweaks] Enabled: " + patches);
        return patches.toArray(new String[0]);
    }

    private static boolean enabled(Properties settings, String key) {
        return !"false".equalsIgnoreCase(settings.getProperty(key, "true").trim());
    }

    public String getModContainerClass() { return null; }
    public String getSetupClass() { return null; }
    public void injectData(Map<String, Object> data) {}
    public String getAccessTransformerClass() { return null; }
}
