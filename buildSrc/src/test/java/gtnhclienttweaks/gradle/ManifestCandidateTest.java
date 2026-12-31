package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
        result.put("releaseUrl", "https://example.org/tag/" + encodedTag);
        result.put("downloadUrl", "https://example.org/download/" + encodedTag + "/" + version.jarFileName().replace("+", "%2B"));
        return result;
    }

    private static String json(Object value) { return MiniJson.toJson(value, false); }

    private static String merge(String current, String verified) {
        return ManifestCandidate.merge("2.9", "1.7.10", current, verified);
    }

    private static Map<String, Object> publish(Map<String, Object> current, String product) {
        return MiniJson.asObject(MiniJson.parseMetadata(merge(json(current), json(entry(product)))));
    }

    @Test void ordinaryReleaseRetiresOldSlotsAndRetainsAllNotes() {
        var old = entry("0.4.1");
        old.put("requiredMods", Map.of());
        old.put("history", Map.of("2.9-0.4.0", "Earlier"));
        var revision = entry("0.4.1+rev2");
        revision.put("history", Map.of("2.9-0.4.1+rev1", "First fix", "2.9-0.4.0", "Earlier"));
        old.put("stableRev", revision);
        old.put("prerelease", entry("0.4.2-beta2"));
        var result = publish(old, "0.4.2");
        var expected = entry("0.4.2");
        expected.put("history", Map.of("2.9-0.4.0", "Earlier", "2.9-0.4.1", "Notes 0.4.1",
            "2.9-0.4.1+rev1", "First fix", "2.9-0.4.1+rev2", "Notes 0.4.1+rev2",
            "2.9-0.4.2-beta2", "Notes 0.4.2-beta2"));
        assertEquals(expected, result);
    }

    @Test void optionalSlotsKeepLegacyRootAndVerifiedLinksIncludingEncodedPlus() {
        var old = entry("0.4.1");
        old.keySet().removeAll(List.of("schemaVersion", "track", "mcVersion", "requiredMods", "size", "releaseUrl"));
        old.put("gtnhRange", "2.9.x");
        var preview = publish(old, "0.5.0-rc1");
        var revision = publish(preview, "0.4.1+rev1");
        assertEquals(entry("0.4.1+rev1"), revision.get("stableRev"));
        assertEquals(entry("0.5.0-rc1"), revision.get("prerelease"));
        var second = publish(revision, "0.4.1+rev2");
        assertEquals(Map.of("2.9-0.4.1+rev1", "Notes 0.4.1+rev1"), second.get("history"));
        assertEquals(entry("0.4.1+rev2"), second.get("stableRev"));
        assertEquals(entry("0.5.0-rc1"), publish(second, "0.4.2").get("prerelease"));
        revision.keySet().removeAll(List.of("prerelease", "stableRev"));
        assertEquals(old, revision);
        // The site may have withdrawn a previous revision. GitVersion checks the tagged ancestry.
        assertEquals(entry("0.4.1+rev3"), publish(old, "0.4.1+rev3").get("stableRev"));
    }

    @Test void previewHistoryStaysInsidePreviewUntilPromoted() {
        var first = publish(entry("0.4.1"), "0.4.2-beta2");
        var second = publish(first, "0.4.2-beta10");
        var third = publish(second, "0.4.2-rc1");
        var history = MiniJson.asObject(third.get("prerelease")).get("history");
        assertEquals(Map.of("2.9-0.4.2-beta2", "Notes 0.4.2-beta2", "2.9-0.4.2-beta10", "Notes 0.4.2-beta10"), history);
        assertFalse(third.containsKey("history"));
        var promoted = publish(third, "0.4.2");
        assertFalse(promoted.containsKey("prerelease"));
        assertEquals(4, MiniJson.asObject(promoted.get("history")).size());
    }

    @Test void rejectsReusedOrBackwardsVersionsAndUnrelatedRevisions() {
        var old = entry("0.4.1");
        old.put("stableRev", entry("0.4.1+rev10"));
        old.put("prerelease", entry("0.5.0-rc2"));
        old.put("history", Map.of("2.9-0.5.0-beta1", "Previously offered"));
        for (String bad : List.of("0.4.0", "0.4.1", "0.4.1+rev2", "0.4.2+rev1", "0.4.2-beta1",
                "0.5.0-beta1", "0.5.0-rc2", "0.5.0-rc1"))
            assertThrows(GradleException.class, () -> publish(old, bad), bad);
    }

    @Test void historicalSpellingsReserveVersionsButAreNotCopiedToClientHistory() {
        var old = entry("0.4.1");
        old.put("history", Map.of("2.9/v0.4.0", "Old notes"));
        ReleaseCheck.checkManifest(VersionRules.parse("2.9-0.4.2"), json(old));
        for (String key : List.of("2.9/v0.4.0", "2.9-v0.4.0", "2.8-0.4.0", "2.9-0.4.0+stage1")) {
            old.put("history", Map.of(key, "Old notes"));
            assertThrows(GradleException.class, () -> publish(old, "0.4.2"), key);
        }
        old.put("history", Map.of("2.9-0.4.0", "Old notes"));
        var preview = entry("0.4.2-beta1");
        preview.put("history", Map.of("2.9-0.4.0", "Different notes"));
        old.put("prerelease", preview);
        assertThrows(GradleException.class, () -> publish(old, "0.4.2"));
        old.remove("prerelease");
        String duplicated = json(old).replace("\"Old notes\"", "\"Old notes\",\"2.9-0.4.0\":\"Old notes\"");
        assertThrows(GradleException.class, () -> merge(duplicated, json(entry("0.4.2"))));
    }

    @Test void rejectsIncompleteOrInvalidVerifiedEntriesAndBrokenPublishedSlots() {
        String old = json(entry("0.4.1"));
        var verified = entry("0.4.2");
        for (String key : verified.keySet()) {
            var missing = entry("0.4.2");
            missing.remove(key);
            assertThrows(GradleException.class, () -> merge(old, json(missing)), key);
        }
        for (var bad : Map.ofEntries(Map.entry("size", 20 * 1024 * 1024 + 1), Map.entry("schemaVersion", "1"),
                Map.entry("mcVersion", "1.12.2"), Map.entry("track", "2.8"), Map.entry("summary", " "),
                Map.entry("releaseUrl", "http://example.org"), Map.entry("downloadUrl", "https:/missing-host"),
                Map.entry("sha256", "bad"), Map.entry("fileName", "other.jar"), Map.entry("history", Map.of()),
                Map.entry("version", "2.9-0.4.2+stage1"), Map.entry("gtnhRange", "2.8.0"),
                Map.entry("requiredMods", Map.of("example", Map.of("min", "2", "max", "1")))).entrySet()) {
            var invalid = entry("0.4.2");
            invalid.put(bad.getKey(), bad.getValue());
            assertThrows(GradleException.class, () -> merge(old, json(invalid)), bad.getKey());
        }
        var broken = entry("0.4.1");
        broken.put("stableRev", entry("0.4.2+rev1"));
        assertThrows(GradleException.class, () -> publish(broken, "0.4.3"));
    }

    @Test void enforcesExactFinalUtf8LimitIncludingWhitespaceLinksAndHistory() {
        var old = entry("0.4.1");
        String verified = json(entry("0.4.2"));
        old.put("history", Map.of("2.9-0.4.0", "本地"));
        int room = 2 * 1024 * 1024 - merge(json(old), verified).getBytes(StandardCharsets.UTF_8).length;
        String notes = "本地" + "字".repeat(room / 3) + "x".repeat(room % 3);
        old.put("history", Map.of("2.9-0.4.0", notes));
        assertEquals(2 * 1024 * 1024, merge(json(old), verified).getBytes(StandardCharsets.UTF_8).length);
        old.put("history", Map.of("2.9-0.4.0", notes + "x"));
        assertThrows(GradleException.class, () -> merge(json(old), verified));
    }

    @Test void writesOnlyReviewedCopyAndProtectsBothInputs(@TempDir Path directory) throws IOException {
        String current = json(entry("0.4.1")), verified = json(entry("0.4.2"));
        Path live = Files.writeString(directory.resolve("v1.json"), current);
        Path artifact = Files.writeString(directory.resolve("verified-update-entry.json"), verified);
        Path candidate = directory.resolve("output/v1.json");
        ManifestCandidate.write("2.9", "1.7.10", live, artifact, candidate);
        assertEquals(merge(current, verified), Files.readString(candidate));
        for (Path input : List.of(live, artifact))
            assertThrows(GradleException.class, () -> ManifestCandidate.write("2.9", "1.7.10", live, artifact, input));
        assertEquals(current, Files.readString(live));
        assertEquals(verified, Files.readString(artifact));
        Files.writeString(artifact, "{}");
        assertThrows(GradleException.class, () -> ManifestCandidate.write("2.9", "1.7.10", live, artifact, candidate));
        assertEquals(merge(current, verified), Files.readString(candidate));
    }
}
