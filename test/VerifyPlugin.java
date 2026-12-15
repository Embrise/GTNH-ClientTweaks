import gtnhclienttweaks.ClientSettings;
import gtnhclienttweaks.ClientTweaks;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import net.minecraft.launchwrapper.IClassTransformer;

public class VerifyPlugin {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(Paths.get(Plugin.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toFile())) {
            String entry = jar.getManifest().getMainAttributes().getValue("FMLCorePlugin");
            if (!Plugin.class.getName().equals(entry)) throw new AssertionError(entry);
            if (!"true".equals(jar.getManifest().getMainAttributes().getValue("FMLCorePluginContainsFMLMod"))
                    || jar.getEntry("mcmod.info")==null) throw new AssertionError("Missing FML metadata");
            cpw.mods.fml.common.Mod mod = ClientTweaks.class.getAnnotation(cpw.mods.fml.common.Mod.class);
            if (mod == null || !mod.name().equals("GTNH-ClientTweaks")) throw new AssertionError("Missing @Mod");
        }
        List<String> expected = new ArrayList<>();
        if (args[0].charAt(0)=='1') expected.add("ScalePatch");
        if (args[0].charAt(1)=='1') expected.add("StationPatch");
        List<String> actual = new ArrayList<>();
        for (String name : new Plugin().getASMTransformerClass()) {
            IClassTransformer t = (IClassTransformer)Class.forName(name).getConstructor().newInstance();
            actual.add(t.getClass().getSimpleName());
        }
        if (Layout.current != StorageLayout.ADAPTIVE) throw new AssertionError();
        if (!actual.equals(expected)) throw new AssertionError(actual);
        verifySettings();
    }

    private static void verifySettings() throws Exception {
        Properties saved = ConfigStore.load();
        StorageLayout initialLayout = Layout.current;
        try {
            ClientSettings settings = ClientSettings.load();
            if (settings.needsRestart()) throw new AssertionError("Fresh launch requires restart");
            ConfigStore.saveScale("3.5");
            settings.toggle(ConfigStore.UPDATES);
            if (!"3.5".equals(ConfigStore.scale(ConfigStore.load())) || settings.needsRestart())
                throw new AssertionError("Toggling updates lost the independently saved scale or requested restart");
            settings.selectLayout(StorageLayout.MIRROR);
            if (Layout.current != StorageLayout.MIRROR || settings.needsRestart())
                throw new AssertionError("Layout did not take effect live");
            settings.toggle(ConfigStore.SCALE_PATCH);
            if (!settings.needsRestart()) throw new AssertionError("Patch toggle must require restart");
            settings.reset();
            if (Layout.current != StorageLayout.ADAPTIVE || !"3.5".equals(ConfigStore.scale(ConfigStore.load())))
                throw new AssertionError("Reset must restore the live layout and keep the slider value");
        } finally {
            ConfigStore.write(saved);
            Layout.current = initialLayout;
        }
    }
}
