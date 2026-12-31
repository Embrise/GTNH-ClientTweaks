package gtnhclienttweaks;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.station.StationPatch;
import gtnhclienttweaks.scale.ScalePatch;
import org.objectweb.asm.tree.MethodInsnNode;
import gtnhclienttweaks.update.UpdateFiles;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import static org.junit.jupiter.api.Assertions.*;

class ProductionJarTest {
    private final File artifact = new File(System.getProperty("productionJar"));

    @Test void forgeAndUpdaterCanFindTheMod() throws IOException {
        VersionRules.Parsed version = VersionRules.parse(BuildVersion.VALUE);
        assertNotNull(version, BuildVersion.VALUE);
        assertEquals(version.jarFileName(), artifact.getName());
        assertTrue(UpdateFiles.verifyJar(artifact.toPath(), BuildVersion.VALUE, null));
        try (JarFile jar = new JarFile(artifact)) {
            try (InputStream in = jar.getInputStream(jar.getEntry("mcmod.info"))) {
                String info = new String(bytes(in), StandardCharsets.UTF_8);
                assertTrue(info.contains("GTNH " + System.getProperty("gtnhRange")), info);
            }
            Attributes attrs = jar.getManifest().getMainAttributes();
            assertEquals("gtnhclienttweaks.Plugin", attrs.getValue("FMLCorePlugin"));
            assertEquals("true", attrs.getValue("FMLCorePluginContainsFMLMod"));
            for (String entry : new String[]{"LICENSE", "gtnhclienttweaks/ClientTweaks.class",
                    "gtnhclienttweaks/Plugin.class", "assets/gtnhclienttweaks/packs.json",
                    "assets/gtnhclienttweaks/lang/zh_CN.lang", "assets/gtnhclienttweaks/lang/en_US.lang"}) {
                assertNotNull(jar.getEntry(entry), entry);
            }
        }
    }

    @Test void bothLanguagesCoverEveryReleaseStage() throws IOException {
        try (JarFile jar = new JarFile(artifact)) {
            for (String locale : new String[]{"zh_CN", "en_US"}) {
                String entry = "assets/gtnhclienttweaks/lang/" + locale + ".lang";
                Properties labels = new Properties();
                try (InputStream in = jar.getInputStream(jar.getEntry(entry))) {
                    labels.load(new InputStreamReader(in, StandardCharsets.UTF_8));
                }
                for (String suffix : new String[]{"-pre1", "-beta1", "-rc1", "", "+rev1", "+stage1", "+dev0.UTC8.202612292230.a1b2c3d"}) {
                    String channel = VersionRules.parse("2.9-0.4.2" + suffix).channel();
                    String key = "gtnhclienttweaks.update.stage." + channel;
                    assertFalse(labels.getProperty(key, "").trim().isEmpty(), locale + " " + key);
                }
            }
        }
    }

    @Test void productionJarHasRemappedJava8BaseAndJava17Overrides() throws Exception {
        String overlay = "META-INF/versions/17/";
        try (JarFile jar = new JarFile(artifact)) {
            assertEquals("true", jar.getManifest().getMainAttributes().getValue("Multi-Release"));
            assertNotNull(jar.getEntry(overlay + "gtnhclienttweaks/ui/UpdateScreen.class"));
            for (ZipEntry entry : Collections.list(jar.entries())) {
                String name = entry.getName();
                if (!name.endsWith(".class")) continue;
                byte[] data = bytes(jar.getInputStream(entry));
                if (name.startsWith(overlay)) {
                    // Forge's ASM 5 only understands the base layer.
                    String base = name.substring(overlay.length());
                    assertTrue(base.startsWith("gtnhclienttweaks/"), name);
                    assertNotNull(jar.getEntry(base), name);
                    ByteBuffer header = ByteBuffer.wrap(data);
                    assertEquals(0xCAFEBABE, header.getInt(), name);
                    assertEquals(61, header.getInt(), name);
                    continue;
                }
                assertTrue(name.startsWith("gtnhclienttweaks/"), name);
                ClassNode node = read(data);
                assertEquals(Opcodes.V1_8, node.version, name);
                for (MethodNode method : node.methods) {
                    new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
                }
            }
            ClassNode screen = read(bytes(jar.getInputStream(jar.getEntry("gtnhclienttweaks/ui/UpdateScreen.class"))));
            assertTrue(screen.methods.stream().anyMatch(m -> m.name.equals("func_146286_b") && m.desc.equals("(III)V")));
        }
    }

    @Test void scalePatchRewritesActualMinecraftResolutionWithoutChangingOtherClasses() throws Exception {
        String target = "net.minecraft.client.gui.ScaledResolution";
        byte[] original = bytes(getClass().getResourceAsStream("/net/minecraft/client/gui/ScaledResolution.class"));
        ScalePatch patch = new ScalePatch();
        assertSame(original, patch.transform("untouched", "unrelated", original));
        byte[] patched = patch.transform(target, target, original);
        assertNotSame(original, patched);
        ClassNode node = read(patched);
        assertEquals(1, node.fields.stream().filter(f -> f.name.equals("fractionalGui$quarters") && f.desc.equals("I")).count());
        int hooks = 0;
        for (MethodNode method : node.methods) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
            for (var instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals("gtnhclienttweaks/scale/Scale")
                        && call.name.equals("quarters")) hooks++;
            }
        }
        assertEquals(1, hooks);
    }
    @Test void stationPatchAppliesToTinkersConstruct() throws Exception {
        String target = "tconstruct.tools.gui.CraftingStationGui";
        try (JarFile jar = new JarFile(artifact)) {
            byte[] template = bytes(jar.getInputStream(jar.getEntry("station.bin")));
            assertArrayEquals(template, bytes(StationPatch.class.getResourceAsStream("/station.bin")));
            assertEquals(Opcodes.V1_8, read(template).version);
        }
        byte[] original = bytes(getClass().getResourceAsStream("/tconstruct/tools/gui/CraftingStationGui.class"));
        byte[] patched = new StationPatch().transform(target, target, original);
        assertNotSame(original, patched);
        ClassNode node = read(patched);
        assertEquals(7, node.methods.stream().filter(m -> m.name.startsWith("ct$")).count());
        assertEquals(2, node.fields.stream().filter(f -> f.name.startsWith("ct$")).count());
        for (MethodNode method : node.methods) {
            if (method.name.startsWith("ct$")) new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
        }
    }

    private static ClassNode read(byte[] data) {
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, 0);
        return node;
    }

    private static byte[] bytes(InputStream stream) throws IOException {
        assertNotNull(stream);
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }
}
