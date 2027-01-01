package gtnhclienttweaks;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.scale.ScalePatch;
import gtnhclienttweaks.station.StationPatch;
import gtnhclienttweaks.update.UpdateFiles;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import net.minecraft.launchwrapper.IClassTransformer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import static org.junit.jupiter.api.Assertions.*;

class ProductionJarTest {
    private static final String SCALE = "gtnhclienttweaks/scale/Scale";
    private static final String BUTTONS = "gtnhclienttweaks/station/StorageButtons";
    private final File artifact = new File(System.getProperty("productionJar"));

    @Test void forgeAndUpdaterCanFindTheMod() throws IOException {
        VersionRules.Parsed version = VersionRules.parse(BuildVersion.VALUE);
        assertNotNull(version, BuildVersion.VALUE);
        assertEquals(version.jarFileName(), artifact.getName());
        assertEquals(version.isTrackedRelease(), VersionRules.matchesReleaseJarName(BuildVersion.VALUE, artifact.getName()));
        assertTrue(UpdateFiles.verifyJar(artifact.toPath(), BuildVersion.VALUE, null));
        try (JarFile jar = new JarFile(artifact)) {
            try (InputStream in = jar.getInputStream(jar.getEntry("mcmod.info"))) {
                String info = new String(bytes(in), StandardCharsets.UTF_8);
                assertTrue(info.contains("GTNH " + System.getProperty("gtnhRange")), info);
            }
            Attributes attrs = jar.getManifest().getMainAttributes();
            String base = attrs.getValue("GTNH-Update-Base");
            String tag = attrs.getValue("GTNH-Snapshot-Tag");
            if (version.isSnapshot()) {
                assertTrue(VersionRules.isTrackedRelease(base));
                assertEquals(System.getProperty("snapshotTag"), tag);
                VersionRules.Parsed tagged = VersionRules.parseTag(tag, version.commit());
                assertNotNull(tagged);
                assertEquals(version.value(), tagged.value());
                assertEquals(tagged.track(), VersionRules.extractTrack(base));
                assertEquals(System.getProperty("snapshotBase"), base);
            } else {
                assertNull(base);
                assertNull(tag);
            }
            assertEquals("gtnhclienttweaks.Plugin", attrs.getValue("FMLCorePlugin"));
            assertEquals("true", attrs.getValue("FMLCorePluginContainsFMLMod"));
            for (String entry : new String[]{"LICENSE", "gtnhclienttweaks/ClientTweaks.class",
                    "gtnhclienttweaks/Plugin.class", "assets/gtnhclienttweaks/packs.json",
                    "assets/gtnhclienttweaks/lang/zh_CN.lang", "assets/gtnhclienttweaks/lang/en_US.lang"}) {
                assertNotNull(jar.getEntry(entry), entry);
            }
        }
    }

    @Test void bothLanguagesShareKeysAndCoverEveryReleaseStage() throws IOException {
        try (JarFile jar = new JarFile(artifact)) {
            Properties previous = null;
            for (String locale : new String[]{"zh_CN", "en_US"}) {
                String entry = "assets/gtnhclienttweaks/lang/" + locale + ".lang";
                Properties labels = new Properties();
                try (InputStream in = jar.getInputStream(jar.getEntry(entry))) {
                    labels.load(new InputStreamReader(in, StandardCharsets.UTF_8));
                }
                if (previous != null) assertEquals(previous.stringPropertyNames(), labels.stringPropertyNames());
                previous = labels;
                String time = "2027-01-01 11:13 (UTC+8)";
                assertEquals(("zh_CN".equals(locale) ? "基于 v0.4.2-beta1 开发 · " : "Based on v0.4.2-beta1 · ") + time,
                    String.format(labels.getProperty("gtnhclienttweaks.chrome.build"), "v0.4.2-beta1", time));
                assertEquals("zh_CN".equals(locale) ? "由 GTNH-ClientTweaks 提供 · 基于 v0.4.2-beta1 开发"
                    : "Provided by GTNH-ClientTweaks · Based on v0.4.2-beta1",
                    labels.getProperty("gtnhclienttweaks.chrome.provider") + " · "
                        + String.format(labels.getProperty("gtnhclienttweaks.chrome.snapshotBase"), "v0.4.2-beta1"));
                for (String channel : new String[]{"pre", "beta", "rc", "stable", "stage", "dev", "snapshot"}) {
                    String key = "gtnhclienttweaks.update.stage." + channel;
                    assertFalse(labels.getProperty(key, "").trim().isEmpty(), locale + " " + key);
                }
            }
        }
    }

    @Test void productionJarHasRemappedJava8BaseAndJava17Overrides() throws Exception {
        String overlay = "META-INF/versions/17/";
        assertEquals(artifact.toURI().toURL(), StationPatch.class.getProtectionDomain().getCodeSource().getLocation());
        assertTrue(StationPatch.class.getResource("StationPatch.class").getPath().contains("!/" + overlay));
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
        byte[] original = targetClass("minecraftTarget", target);
        ScalePatch patch = new ScalePatch();
        assertSame(original, patch.transform("untouched", "unrelated", original));
        ClassNode node = verifiedPatch(patch, target, original);
        assertEquals(1, node.fields.stream().filter(f -> f.name.equals("ct$scaleHalves") && f.desc.equals("I")).count());
        assertEquals(List.of("halves(DIII)I"), hooks(node, SCALE));
    }

    @Test void stationPatchAppliesToTinkersConstruct() throws Exception {
        String target = "tconstruct.tools.gui.CraftingStationGui";
        try (JarFile jar = new JarFile(artifact)) {
            byte[] template = bytes(jar.getInputStream(jar.getEntry("station.bin")));
            assertArrayEquals(template, bytes(StationPatch.class.getResourceAsStream("/station.bin")));
            assertEquals(Opcodes.V1_8, read(template).version);
        }
        byte[] original = targetClass("stationTarget", target);
        assertTrue(read(original).methods.stream().flatMap(m -> Stream.of(m.instructions.toArray()))
            .anyMatch(i -> i instanceof FieldInsnNode field && field.name.equals("field_146294_l")),
            "Expected SRG references in the production TConstruct GUI");
        ClassNode node = verifiedPatch(new StationPatch(), target, original);
        Set<String> redirected = new HashSet<>();
        for (MethodNode method : node.methods) {
            if (method.name.startsWith("ct$")) continue;
            for (var instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals(node.name)
                        && call.name.startsWith("ct$")) {
                    redirected.add(call.name);
                    assertTrue(node.methods.stream().anyMatch(m -> m.name.equals(call.name) && m.desc.equals(call.desc)));
                }
            }
        }
        assertEquals(Set.of("ct$fitTitle", "ct$selectChestLayout", "ct$configureChestWidgets",
            "ct$positionChestSlot", "ct$drawChestSlots", "ct$drawLShapedBorder", "ct$intersectsChest"), redirected);
        assertTrue(node.interfaces.contains(BUTTONS + "$Host"));
        assertTrue(node.methods.stream().anyMatch(m -> m.name.equals("ct$storageButtons")
            && m.desc.equals("()L" + BUTTONS + ";") && (m.access & Opcodes.ACC_PUBLIC) != 0));
        assertTrue(node.fields.stream().anyMatch(f -> f.name.equals("ct$buttons") && f.desc.equals("L" + BUTTONS + ";")));
    }

    @Test
    @EnabledIfSystemProperty(named = "angelicaTarget", matches = ".+")
    void officialPackPatchesStationButtonsAndScaleControls() throws Exception {
        byte[] catalog = bytes(ProductionJarTest.class.getResourceAsStream("/assets/gtnhclienttweaks/packs.json"));
        var root = MiniJson.asObject(MiniJson.parseMetadata(new String(catalog, StandardCharsets.UTF_8)));
        var mods = MiniJson.asObject(root.get("mods"));
        assertFalse(Collections.disjoint(officialVersions(mods, "angelica"), officialVersions(mods, "bogosorter")),
            "Expected both JARs from the same GTNH version");

        String sorter = "com.cleanroommc.bogosorter.compat.DefaultCompat";
        ClassNode buttons = verifiedPatch(new StationPatch(), sorter, targetClass("bogosorterTarget", sorter));
        assertEquals(List.of("current()L" + BUTTONS + ";"), hooks(buttons, BUTTONS));

        String gui = "me.jellysquid.mods.sodium.client.gui.";
        String slider = gui + "SodiumGameOptionPages", formatter = gui + "options.control.ControlValueFormatter";
        ScalePatch scale = new ScalePatch();
        ClassNode options = verifiedPatch(scale, slider, targetClass("angelicaTarget", slider));
        ClassNode labels = verifiedPatch(scale, formatter, targetClass("angelicaTarget", formatter));
        assertEquals(List.of("maximum(III)I", "position(I)I", "select(II)I"), hooks(options, SCALE));
        assertTrue(hooks(labels, SCALE).contains("label(Ljava/lang/String;I)Ljava/lang/String;"));
    }

    private static List<Object> officialVersions(Map<String, Object> mods, String id) throws IOException {
        String hash = Sha256.computeSha256(Path.of(System.getProperty(id + "Target")));
        var mod = MiniJson.asObject(mods.get(hash));
        assertNotNull(mod, "Unknown production JAR for " + id);
        assertTrue(MiniJson.asArray(mod.get("ids")).contains(id), "Wrong JAR for " + id);
        return MiniJson.asArray(mod.get("versions"));
    }

    private static List<String> hooks(ClassNode node, String owner) {
        return node.methods.stream().flatMap(m -> Stream.of(m.instructions.toArray()))
            .filter(MethodInsnNode.class::isInstance).map(MethodInsnNode.class::cast)
            .filter(call -> call.owner.equals(owner)).map(call -> call.name + call.desc).sorted().toList();
    }

    private static ClassNode verifiedPatch(IClassTransformer patch, String target, byte[] original) throws Exception {
        byte[] patched = patch.transform(target, target, original);
        assertNotSame(original, patched, target);
        ClassNode node = read(patched);
        for (MethodNode method : node.methods) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
        }
        return node;
    }

    private static ClassNode read(byte[] data) {
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, 0);
        return node;
    }

    private static byte[] targetClass(String property, String name) throws IOException {
        try (JarFile jar = new JarFile(System.getProperty(property))) {
            ZipEntry entry = jar.getEntry(name.replace('.', '/') + ".class");
            assertNotNull(entry, name);
            return bytes(jar.getInputStream(entry));
        }
    }

    private static byte[] bytes(InputStream stream) throws IOException {
        assertNotNull(stream);
        try (stream) {
            return stream.readAllBytes();
        }
    }
}
