package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ManifestCandidateTest {
    private static final ReleaseMetadata METADATA = new ReleaseMetadata("2.9", """
        {"gtnhRange":"2.9.0–2.9.3","requiredMods":{"example":{"min":"1.2"}}}
        """);

    private static Map<String, Object> entry(String product) {
        var version = VersionRules.parse("2.9-" + product);
        String json = METADATA.entry(version, "1.7.10", "a".repeat(64), 123, "Notes " + product);
        var result = MiniJson.asObject(MiniJson.parseMetadata(json));
        String encodedTag = version.tag().replace("/", "%2F").replace("+", "%2B");
        String releases = "https://github.com/Embrise/GTNH-ClientTweaks/releases/";
        result.put("releaseUrl", releases + "tag/" + encodedTag);
        result.put("downloadUrl", releases + "download/" + encodedTag + "/" + version.jarFileName().replace("+", "%2B"));
        return result;
    }

    private static String json(Object value) { return MiniJson.toJson(value, false); }

    private static String merge(String current, String verified) {
        return ManifestCandidate.merge("2.9", "1.7.10", current, verified);
    }

    static Map<String, Object> publish(Map<String, Object> current, String product) {
        return MiniJson.asObject(MiniJson.parseMetadata(merge(current == null ? null : json(current), json(entry(product)))));
    }

    @Test void previewCanStartTheFeedAndEveryReleaseHasOneCopyOfItsNotes() {
        var first = publish(null, "0.5.0-pre1");
        assertEquals(Set.of("schemaVersion", "track", "prerelease", "history"), first.keySet());
        assertEquals(2, MiniJson.asInt(first.get("schemaVersion"), 0));
        assertEquals(entry("0.5.0-pre1"), first.get("prerelease"));
        var beta = publish(first, "0.5.0-beta1");
        var stable = publish(beta, "0.5.0");
        assertFalse(stable.containsKey("prerelease"));
        assertEquals(entry("0.5.0"), stable.get("stable"));
        assertEquals(Map.of("2.9-0.5.0-pre1", "Notes 0.5.0-pre1",
            "2.9-0.5.0-beta1", "Notes 0.5.0-beta1"), stable.get("history"));
    }

    @Test void revisionsReplaceStableAndDoNotDisplaceLaterPreviews() {
        var initial = publish(null, "0.5.0");
        var preview = publish(initial, "0.6.0-rc1");
        var revised = publish(publish(preview, "0.5.0+rev1"), "0.5.0+rev2");
        assertEquals(entry("0.5.0+rev2"), revised.get("stable"));
        assertEquals(entry("0.6.0-rc1"), revised.get("prerelease"));
        assertEquals(Map.of("2.9-0.5.0", "Notes 0.5.0", "2.9-0.5.0+rev1", "Notes 0.5.0+rev1"),
            revised.get("history"));
        assertFalse(json(revised).contains("stableRev"));
        assertEquals(4, MiniJson.asObject(publish(revised, "0.6.0").get("history")).size());
    }

    @Test void rejectsRollbacksDuplicatesAndMalformedInputs() {
        var live = publish(publish(null, "0.5.0"), "0.6.0-beta2");
        for (String version : List.of("0.4.0", "0.5.0", "0.6.0-beta1", "0.6.0-beta2", "0.5.1-rc1"))
            assertThrows(GradleException.class, () -> publish(live, version), version);
        assertThrows(GradleException.class, () -> publish(entry("0.5.0"), "0.6.0"));
        for (var error : Map.of("size", 20971521, "version", "0.6.0", "downloadUrl", "https://example.org/x",
                "releaseUrl", "https://github.com/Embrise/GTNH-ClientTweaks/releases/tag/2.9/v0.5.0",
                "sha256", "bad", "summary", " ", "mcVersion", "1.8", "fileName", "other.jar",
                "requiredMods", List.of(), "gtnhRange", "2.10.0").entrySet()) {
            var bad = entry("0.6.0");
            bad.put(error.getKey(), error.getValue());
            assertThrows(GradleException.class, () -> merge(json(live), json(bad)), error.getKey());
        }
        for (String key : entry("0.6.0").keySet()) {
            var bad = entry("0.6.0");
            bad.remove(key);
            assertThrows(GradleException.class, () -> merge(json(live), json(bad)), key);
        }
        var large = entry("0.6.0");
        large.put("summary", "汉".repeat(700000));
        assertThrows(GradleException.class, () -> merge(json(live), json(large)));
    }

    @Test void firstAndSubsequentCandidatesNeverReplaceInputs(@TempDir Path dir) throws IOException {
        Path one = Files.writeString(dir.resolve("one.json"), json(entry("0.5.0")));
        Path live = dir.resolve("v2.json");
        ManifestCandidate.write("2.9", "1.7.10", null, one, live);
        String before = Files.readString(live);
        Path two = Files.writeString(dir.resolve("two.json"), json(entry("0.5.1")));
        Path candidate = dir.resolve("out/v2.json");
        ManifestCandidate.write("2.9", "1.7.10", live, two, candidate);
        assertEquals(before, Files.readString(live));
        assertEquals(merge(before, json(entry("0.5.1"))), Files.readString(candidate));
        for (Path input : List.of(two, live))
            assertThrows(GradleException.class, () -> ManifestCandidate.write("2.9", "1.7.10", live, two, input));
    }
}
