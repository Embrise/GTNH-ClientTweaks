package gtnhclienttweaks.gradle;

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
        for (String version : new String[]{"2.10-1.2.3-pre1", "2.10-1.2.3-beta2", "2.10-1.2.3-rc1",
                "2.10-1.2.3", "2.10-1.2.3-rev1"}) {
            var release = VersionRules.parse(version);
            var entry = metadata.entry(release, "1.7.10", "a".repeat(64), 123, "变更\n说明");
            assertEquals("2.10.1–2.10.12", entry.get("gtnhRange"));
            assertEquals("1.7.10", entry.get("mcVersion"));
            assertEquals(release.value(), entry.get("version"));
            assertEquals(release.jarFileName(), entry.get("fileName"));
            assertEquals("变更\n说明", entry.get("summary"));
            assertEquals(Map.of("example", Map.of("min", "1.2", "max", "1.10")), entry.get("requiredMods"));
        }
        for (String version : new String[]{"2.10-1.2.3-stage1", "snapshot-202701011113-UTC+8-5e92748"}) {
            var tag = VersionRules.parse(version, "2.10");
            assertEquals(Map.of("fileName", tag.jarFileName(), "sha256", "a".repeat(64), "size", 123L),
                metadata.entry(tag, "1.7.10", "a".repeat(64), 123, null));
        }
        for (String wrong : new String[]{"2.10-1.2.3-dev0-abcdef0-UTC+8-202612292230", "2.9-1.2.3"})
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
