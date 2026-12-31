package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseMetadataTest {
    private static final String CONFIG = """
        {"gtnhRange":"2.10.1–2.10.12","requiredMods":{"example":{"min":"1.2","max":"1.10"}}}
        """;

    @Test void publicEntriesCarryTheConfiguredTrackAndDependencies() {
        ReleaseMetadata metadata = new ReleaseMetadata("2.10", CONFIG);
        for (String suffix : new String[]{"-pre1", "-beta2", "-rc1", "", "+rev1"}) {
            var release = VersionRules.parseTag("2.10/v1.2.3" + suffix);
            String json = metadata.entry(release, "1.7.10", "a".repeat(64), 123, "变更\n说明");
            Map<String, Object> entry = MiniJson.asObject(MiniJson.parseMetadata(json));
            assertEquals(release.tag(), VersionRules.parseManifestVersion(entry).tag());
            assertEquals("2.10", entry.get("track"));
            assertEquals("2.10.1–2.10.12", entry.get("gtnhRange"));
            assertEquals(VersionRules.SCHEMA_VERSION, MiniJson.asInt(entry.get("schemaVersion"), 0));
            assertEquals("1.7.10", entry.get("mcVersion"));
            assertEquals(release.value(), entry.get("version"));
            assertEquals(release.jarFileName(), entry.get("fileName"));
            assertEquals("变更\n说明", entry.get("summary"));
            assertEquals(Map.of("example", Map.of("min", "1.2", "max", "1.10")), entry.get("requiredMods"));
        }
        for (String wrong : new String[]{"2.10-1.2.3+stage1", "2.10-1.2.3+dev0.abcdef0", "2.9-1.2.3"})
            assertThrows(IllegalArgumentException.class,
                () -> metadata.entry(VersionRules.parse(wrong), "1.7.10", "a".repeat(64), 123, "notes"));
    }

    @Test void threePartTrackAndInvalidDeclarations() {
        String single = CONFIG.replace("2.10.1–2.10.12", "2.10.1");
        assertEquals("2.10.1", new ReleaseMetadata("2.10.1", single).range());
        assertThrows(IllegalArgumentException.class, () -> new ReleaseMetadata("2.10.1", CONFIG));
        for (String wrong : new String[]{CONFIG.replace("2.10.12", "2.11.0"), CONFIG.replace("2.10.12", "2.10.0"),
                CONFIG.replace("requiredMods", "requires"), CONFIG.replace("min", "minimum"),
                CONFIG.replace("1.10", "1.1"), CONFIG.replace("1.10", "1.10-beta1")})
            assertThrows(IllegalArgumentException.class, () -> new ReleaseMetadata("2.10", wrong), wrong);
    }
}
