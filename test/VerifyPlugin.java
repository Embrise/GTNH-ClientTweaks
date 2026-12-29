import gtnhclienttweaks.ClientSettings;
import gtnhclienttweaks.ClientTweaks;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import java.nio.file.*;
import java.io.*;
import java.util.zip.CRC32;
import gtnhclienttweaks.common.BuildVersion;
import java.util.*;
import java.util.jar.*;
import net.minecraft.launchwrapper.IClassTransformer;

public class VerifyPlugin {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(Paths.get(Plugin.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toFile())) {
            verifyArchive(jar, Paths.get(args[1]));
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

    private static void verifyArchive(JarFile jar, Path metadata) throws Exception {
        Path tests = Paths.get(VerifyPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Set<String> names = new HashSet<>();
        Enumeration<JarEntry> entries = jar.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!names.add(name) || name.startsWith("/") || name.contains("../") || name.indexOf('\\') >= 0)
                throw new AssertionError("Duplicate or invalid product entry: " + name);
            byte[] data;
            try (InputStream in = jar.getInputStream(entry); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                data = out.toByteArray();
            }
            CRC32 crc = new CRC32();
            crc.update(data);
            if (data.length != entry.getSize() || crc.getValue() != entry.getCrc()) throw new AssertionError("Invalid JAR CRC");
            if (name.endsWith(".class") && (!name.startsWith("gtnhclienttweaks/") || Files.exists(tests.resolve(name))))
                throw new AssertionError("External or shadowed class: " + name);
            if (name.endsWith(".class") || name.equals("station.bin")) {
                if (data.length < 8 || data[0] != (byte)0xca || data[1] != (byte)0xfe ||
                        data[2] != (byte)0xba || data[3] != (byte)0xbe || data[6] != 0 || data[7] != 52)
                    throw new AssertionError("Non-Java-8 product class: " + name);
            }
            if (name.equals("mcmod.info") && !Arrays.equals(data, Files.readAllBytes(metadata)))
                throw new AssertionError("Product metadata differs from generated source");
        }
        if (!names.containsAll(Arrays.asList("mcmod.info", "station.bin", "META-INF/MANIFEST.MF",
                "gtnhclienttweaks/Plugin.class", "gtnhclienttweaks/common/BuildVersion.class",
                "gtnhclienttweaks/update/UpdateApplier.class", "gtnhclienttweaks/common/WindowsVolume.class")) ||
                !BuildVersion.VALUE.equals(jar.getManifest().getMainAttributes().getValue("Implementation-Version")))
            throw new AssertionError("Incomplete or wrong product identity");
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
