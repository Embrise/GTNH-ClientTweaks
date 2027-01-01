package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.gradle.ReleaseCheck.Response;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseCheckTest {
    private static final Parsed TARGET = VersionRules.parseTag("2.9/v0.4.2-beta2");
    private static final String LIVE = MiniJson.toJson(Map.of(
        "stable", ManifestCandidateTest.entry("2.9-0.4.1"),
        "prerelease", ManifestCandidateTest.entry("2.9-0.4.2-beta1"),
        "history", Map.of("2.9-0.4.0", "notes")), false);
    private static final String FEED = VersionRules.manifestUrlForVersion(TARGET.value());

    private static Function<String, Response> live(String body) {
        return url -> {
            assertEquals(FEED, url);
            return new Response(200, body);
        };
    }

    private static Function<String, Response> missing(int historyStatus, String history) {
        return url -> {
            if (FEED.equals(url)) return new Response(404, "");
            assertEquals("https://api.github.com/repos/Embrise/GTNH-ClientTweaks/commits"
                + "?sha=gh-pages&path=update/2.9/manifest.json&per_page=1", url);
            return new Response(historyStatus, history);
        };
    }

    @Test void internalTagsRequireNoExternalDataAndHistoricalNamesCannotInitiateARelease() {
        ReleaseCheck.verify("2.9/v0.4.1+stage1", "", "");
        assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.verify("2.9-v0.4.2", "", ""));
    }

    @Test void publicTagsReserveAllSpellingsAndOrderByNumericStage() {
        for (String tag : List.of("2.9-v0.4.2-beta2", "2.9/v0.4.2/beta2", "2.9/v0.4.2/beta10",
                "2.9-0.4.2", "v2.9-0.4.2-rc1")) {
            IllegalArgumentException conflict = assertThrows(IllegalArgumentException.class,
                () -> ReleaseCheck.check(TARGET, List.of(tag), "", live(LIVE)));
            assertTrue(conflict.getMessage().contains("public tag"));
        }
        List<String> tags = List.of("2.9-v0.4.2-beta1", "2.9.3-0.4.2", "2.9-0.4.3", "2.9/v0.4.2+stage1",
            "2.9/snapshot-5e92748-UTC+8-202701011113", "legacy");
        ReleaseCheck.check(TARGET, tags, "", live(LIVE));
        ReleaseCheck.check(VersionRules.parseTag("2.9/v0.4.2"), tags, "", live(LIVE));
    }

    @Test void localTagsAreCheckedBeforeTaggingAndTheCanonicalCandidateCanCheckItself() {
        ReleaseCheck.check(TARGET, List.of(), "2.9-v0.4.2-beta1\n" + TARGET.tag(), live(LIVE));
        for (String tag : List.of("2.9-v0.4.2-beta2", "2.9/v0.4.2/beta10", "2.9-0.4.2")) {
            IllegalArgumentException conflict = assertThrows(IllegalArgumentException.class,
                () -> ReleaseCheck.check(TARGET, List.of("2.9-v0.4.1"), tag, live(LIVE)));
            assertTrue(conflict.getMessage().contains("local tag"));
        }
    }

    @Test void targetsAndHistoryReservePublishedVersionsWithoutTags() {
        String withHistory = MiniJson.toJson(Map.of(
            "stable", ManifestCandidateTest.entry("2.9-0.4.1-rev10"),
            "prerelease", ManifestCandidateTest.entry("2.9-0.4.2-beta1"),
            "history", Map.of("2.9-0.4.0", "notes", "2.9-0.4.3-pre1", "withdrawn")), false);
        for (String version : List.of("2.9-0.4.1", "2.9-0.4.1-rev2", "2.9-0.4.1-rev10", "2.9-0.4.2-beta1", "2.9-0.4.2-pre9",
                "2.9-0.4.0", "2.9-0.3.0", "2.9-0.4.3-pre1")) {
            Parsed candidate = VersionRules.parse(version);
            assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(candidate, List.of(), "", live(withHistory)), version);
        }
        ReleaseCheck.check(TARGET, List.of(), "", live(withHistory));
        ReleaseCheck.check(VersionRules.parseTag("2.9/v0.4.1+rev11"), List.of(), "", live(withHistory));
    }

    @Test void pushingRenamedTagsDoesNotChangeTheFirstManifestCheck() {
        List<String> original = List.of("v0.0.1", "2.9-v0.4.2-beta1");
        List<String> renamed = List.of("2.9/v0.0.1/stable", "2.9/v0.4.2/beta1");
        String local = String.join("\n", renamed);
        for (List<String> published : List.of(original, List.of("2.9/v0.0.1", "2.9/v0.4.2-beta1"), renamed)) {
            ReleaseCheck.check(TARGET, published, local, missing(200, "[\n]"));
            ReleaseCheck.check(TARGET, published, local + "\n" + TARGET.tag(), missing(200, "[]"));
            ReleaseCheck.check(TARGET, published, local, live(LIVE));
            assertThrows(IllegalArgumentException.class,
                () -> ReleaseCheck.check(TARGET, published, local, missing(200, "[{}]")));
        }
    }

    @Test void tagConflictsAreRejectedBeforeReadingTheFeed() {
        Function<String, Response> unexpected = url -> fail("Unexpected request: " + url);
        for (String tag : List.of(TARGET.tag(), "2.9-v0.4.2-beta2", "2.9/v0.4.2/rc1")) {
            assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(TARGET, List.of(tag), "", unexpected));
        }
        assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(TARGET, List.of(), "2.9/v0.4.2/rc1", unexpected));
    }

    @Test void missingOrUnverifiablePublishedFeedBlocksReleaseEvenWithoutTags() {
        for (String history : List.of("[{\"sha\":\"abc\"}]", "{}", "", "null", "invalid")) {
            assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", missing(200, history)));
        }
        for (int error : List.of(301, 403, 404, 503)) {
            assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", missing(error, "[]")));
        }
        assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", url -> {
            assertEquals(FEED, url);
            return new Response(503, LIVE);
        }));
    }

    @Test void malformedManifestDoesNotSilentlyPermitARelease() {
        for (String bad : List.of("invalid", "[]", "{}", LIVE.replace("2.9-", "2.10-"), LIVE.replace("123", "\"123\""),
                LIVE.replace("2.9-0.4.0", "bad-key"), LIVE.replace("-beta1", ""),
                LIVE.replace("prerelease", "unsupported"), LIVE.replace("\"stable\"", "\"prerelease\""))) {
            assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", live(bad)), bad);
        }
    }
}
