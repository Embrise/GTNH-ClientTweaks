import gtnhclienttweaks.ClientTweaks;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.station.Layout;
import net.minecraft.launchwrapper.IClassTransformer;
import java.util.*;
import java.util.jar.*;
import java.nio.file.*;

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
        expected.add("StationPatch");
        List<String> actual = new ArrayList<>();
        for (String name : new Plugin().getASMTransformerClass()) {
            IClassTransformer t = (IClassTransformer)Class.forName(name).getConstructor().newInstance();
            actual.add(t.getClass().getSimpleName());
        }
        if ((Layout.current == Layout.ORIGINAL) != (args[0].charAt(1)=='0')) throw new AssertionError();
        if (!actual.equals(expected)) throw new AssertionError(actual);
    }
}
