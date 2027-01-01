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

    static Map<String, Object> entry(String machineVersion) {
        var version = VersionRules.parse(machineVersion);
        var result = METADATA.entry(version, "1.7.10", "a".repeat(64), 123, "Notes " + machineVersion);
        String encodedTag = version.tag().replace("/", "%2F").replace("+", "%2B");
        result.put("releaseUrl", GitHub.WEB + "/releases/tag/" + encodedTag);
        result.put("downloadUrl", GitHub.WEB + "/releases/download/" + encodedTag + "/" + version.jarFileName().replace("+", "%2B"));
        // The manifest generator consumes the JSON downloaded from CI, including its numeric types.
        return MiniJson.asObject(MiniJson.parseMetadata(json(result)));
    }

    private static String json(Object value) { return MiniJson.toJson(value, false); }

    private static String merge(String current, String verified) {
        return ManifestCandidate.merge("2.9", "1.7.10", current, verified, null).manifest();
    }

    private static Map<String, Object> publish(Map<String, Object> current, String machineVersion) {
        return MiniJson.asObject(MiniJson.parseMetadata(merge(json(current), json(entry(machineVersion)))));
    }

    static Map<String, Object> feed(String stable) {
        return MiniJson.asObject(MiniJson.parseMetadata(merge(null, json(entry(stable)))));
    }

    private static Map<String, Object> currentV1() {
        var old = entry("2.9-0.4.1");
        old.put("schemaVersion", 1);
        old.put("track", "2.9");
        old.put("prerelease", entry("2.9-0.4.2-beta1"));
        old.put("history", Map.of("2.9-0.3.1", "a", "2.9-0.3.3", "c", "2.9-0.3.2", "b", "2.9-0.4.0", "d"));
        return old;
    }

    @Test void ordinaryReleaseUsesOneVerifiedArtifactAndKeepsSeparateHistories() {
        var current = feed("2.9-0.4.2-beta1");
        var candidate = ManifestCandidate.merge("2.9", "1.7.10", json(current), json(entry("2.9-0.4.2")), json(currentV1()));
        assertEquals(merge(json(current), json(entry("2.9-0.4.2"))), candidate.manifest());
        var expected = entry("2.9-0.4.2");
        expected.put("schemaVersion", MiniJson.parse("1"));
        expected.put("track", "2.9");
        expected.put("history", Map.of("2.9-0.4.1", "Notes 2.9-0.4.1", "2.9-0.4.0", "d", "2.9-0.3.3", "c", "2.9-0.3.2", "b"));
        assertEquals(expected, MiniJson.parseMetadata(candidate.v1()));
    }

    @Test void v1RequiresAnOrdinaryReleaseAndAnExplicitPreviousFeed() {
        String stable = json(entry("2.9-0.4.2"));
        assertNull(ManifestCandidate.merge("2.9", "1.7.10", null, stable, null).v1());
        for (String version : List.of("2.9-0.4.2-pre1", "2.9-0.4.2-beta1", "2.9-0.4.2-rc1", "2.9-0.4.1-rev1")) {
            var candidate = ManifestCandidate.merge("2.9", "1.7.10", json(feed("2.9-0.4.1")), json(entry(version)), json(currentV1()));
            assertNull(candidate.v1(), version);
        }
        String old = json(currentV1());
        for (String bad : List.of("{}", old.replace("2.9", "2.8"), old.replace("2.9-0.4.1", "2.9-0.4.2"),
                old.replace("2.9-0.4.1", "2.9-0.4.3"), old.replace("2.9-0.3.2", "2.9-0.3.2-rev1")))
            assertThrows(GradleException.class, () -> ManifestCandidate.merge("2.9", "1.7.10", null, stable, bad));
    }

    @Test void candidateMustUseThePublishedTagAndAttachment() {
        var other = entry("2.9-0.4.3");
        for (String key : List.of("releaseUrl", "downloadUrl")) {
            var wrong = entry("2.9-0.4.2");
            wrong.put(key, other.get(key));
            assertThrows(GradleException.class, () -> merge(null, json(wrong)));
        }
    }

    @Test void stableAndPrereleaseRetireIntoOneHistory() {
        var first = feed("2.9-0.4.1");
        var preview = publish(first, "2.9-0.4.2-beta1");
        var revision = publish(preview, "2.9-0.4.1-rev1");
        assertEquals(entry("2.9-0.4.1-rev1"), revision.get("stable"));
        assertEquals(entry("2.9-0.4.2-beta1"), revision.get("prerelease"));
        assertEquals(Map.of("2.9-0.4.1", "Notes 2.9-0.4.1"), revision.get("history"));
        var second = publish(revision, "2.9-0.4.2-beta10");
        var result = publish(second, "2.9-0.4.2");
        assertEquals(Map.of("stable", entry("2.9-0.4.2"), "history", Map.of("2.9-0.4.1", "Notes 2.9-0.4.1",
            "2.9-0.4.1-rev1", "Notes 2.9-0.4.1-rev1", "2.9-0.4.2-beta1", "Notes 2.9-0.4.2-beta1",
            "2.9-0.4.2-beta10", "Notes 2.9-0.4.2-beta10")), result);
        assertEquals(entry("2.9-0.4.1"), first.get("stable"));
    }

    @Test void canLaunchAPreviewBeforeThereIsAStableRelease() {
        var first = feed("2.9-0.4.2-rc1");
        assertFalse(first.containsKey("stable"));
        assertEquals(entry("2.9-0.4.2-rc1"), first.get("prerelease"));
        var later = publish(first, "2.9-0.4.1");
        assertEquals(entry("2.9-0.4.1"), later.get("stable"));
        assertEquals(entry("2.9-0.4.2-rc1"), later.get("prerelease"));
        assertFalse(publish(later, "2.9-0.4.2").containsKey("prerelease"));
    }

    @Test void refusesReusedOrBackwardsVersionsAndInvalidHistory() {
        var old = publish(feed("2.9-0.4.1-rev10"), "2.9-0.4.3-rc2");
        old.put("history", Map.of("2.9-0.4.3-beta1", "Previously offered"));
        for (String bad : List.of("2.9-0.4.0", "2.9-0.4.1", "2.9-0.4.1-rev2", "2.9-0.4.2-beta1", "2.9-0.4.3-beta1", "2.9-0.4.3-rc2", "2.9-0.4.3-rc1"))
            assertThrows(GradleException.class, () -> publish(old, bad), bad);
        for (String key : List.of("2.9/v0.4.0/stable", "2.9-v0.4.0", "2.8-0.4.0", "2.9-0.4.0-stage1",
                "2.9-snapshot-5e92748-UTC+8-202701011113", "2.9-0.4.1-rev10")) {
            old.put("history", Map.of(key, "Old notes"));
            assertThrows(GradleException.class, () -> publish(old, "2.9-0.4.2"), key);
        }
        old.put("history", Map.of("2.9-0.4.0", "Old notes"));
        String duplicate = json(old).replace("\"Old notes\"", "\"Old notes\",\"2.9-0.4.0\":\"Old notes\"");
        assertThrows(GradleException.class, () -> merge(duplicate, json(entry("2.9-0.4.2"))));
    }

    @Test void rejectsIncompleteOrInvalidVerifiedEntriesAndBrokenPublishedSlots() {
        String old = json(feed("2.9-0.4.1"));
        var verified = entry("2.9-0.4.2");
        for (String key : verified.keySet()) {
            var missing = entry("2.9-0.4.2");
            missing.remove(key);
            assertThrows(GradleException.class, () -> merge(old, json(missing)), key);
        }
        for (var bad : Map.ofEntries(Map.entry("size", 20 * 1024 * 1024 + 1), Map.entry("size-text", "123"),
                Map.entry("mcVersion", "1.12.2"), Map.entry("track", "2.8"), Map.entry("summary", " "),
                Map.entry("releaseUrl", "http://example.org"), Map.entry("downloadUrl", "https:/missing-host"),
                Map.entry("sha256", "bad"), Map.entry("fileName", "other.jar"), Map.entry("history", Map.of()),
                Map.entry("version", "2.9-0.4.2-stage1"), Map.entry("gtnhRange", "2.8.0"),
                Map.entry("requiredMods", Map.of("example", Map.of("min", "2", "max", "1")))).entrySet()) {
            var invalid = entry("2.9-0.4.2");
            invalid.put(bad.getKey(), bad.getValue());
            assertThrows(GradleException.class, () -> merge(old, json(invalid)), bad.getKey());
        }
        var broken = feed("2.9-0.4.1");
        broken.put("prerelease", entry("2.9-0.4.2-rev1"));
        assertThrows(GradleException.class, () -> publish(broken, "2.9-0.4.3"));
    }

    @Test void enforcesExactFinalUtf8LimitIncludingWhitespaceLinksAndHistory() {
        var old = feed("2.9-0.4.1");
        String verified = json(entry("2.9-0.4.2"));
        old.put("history", Map.of("2.9-0.4.0", "本地"));
        int room = 2 * 1024 * 1024 - merge(json(old), verified).getBytes(StandardCharsets.UTF_8).length;
        String notes = "本地" + "字".repeat(room / 3) + "x".repeat(room % 3);
        old.put("history", Map.of("2.9-0.4.0", notes));
        assertEquals(2 * 1024 * 1024, merge(json(old), verified).getBytes(StandardCharsets.UTF_8).length);
        old.put("history", Map.of("2.9-0.4.0", notes + "x"));
        assertThrows(GradleException.class, () -> merge(json(old), verified));
    }

    @Test void writesOnlyReviewedCopiesAndProtectsInputs(@TempDir Path directory) throws IOException {
        String current = json(feed("2.9-0.4.1")), verified = json(entry("2.9-0.4.2"));
        Path live = Files.writeString(directory.resolve("manifest.json"), current);
        Path old = Files.writeString(directory.resolve("v1.json"), json(currentV1()));
        Path artifact = Files.writeString(directory.resolve("verified-update-entry.json"), verified);
        Path candidate = directory.resolve("output/manifest.json");
        Path legacy = candidate.resolveSibling("v1.json");
        ManifestCandidate.write("2.9", "1.7.10", live, artifact, old, candidate);
        assertEquals(merge(current, verified), Files.readString(candidate));
        String previous = Files.readString(legacy);
        assertEquals("2.9-0.4.2", MiniJson.asObject(MiniJson.parseMetadata(previous)).get("version"));
        for (Path input : List.of(live, artifact))
            assertThrows(GradleException.class, () -> ManifestCandidate.write("2.9", "1.7.10", live, artifact, old, input));
        assertThrows(GradleException.class, () -> ManifestCandidate.write("2.9", "1.7.10", live, artifact, legacy, candidate));
        assertEquals(current, Files.readString(live));
        assertEquals(verified, Files.readString(artifact));
        Files.writeString(artifact, "{}");
        assertThrows(GradleException.class, () -> ManifestCandidate.write("2.9", "1.7.10", live, artifact, old, candidate));
        assertEquals(merge(current, verified), Files.readString(candidate));
        assertEquals(previous, Files.readString(legacy));
        Files.writeString(artifact, json(entry("2.9-0.4.1-rev1")));
        ManifestCandidate.write("2.9", "1.7.10", live, artifact, old, candidate);
        assertFalse(Files.exists(legacy));
        assertEquals(json(currentV1()), Files.readString(old));
    }
}
