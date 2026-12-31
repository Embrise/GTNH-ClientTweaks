package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import java.util.Map;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.util.List;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseCheckTest {
    private static final Parsed TARGET = VersionRules.parseTag("2.9/v0.4.2-beta2");
    private static final String LIVE = MiniJson.toJson(Map.of(
        "stable", ManifestCandidateTest.entry("0.4.1"),
        "prerelease", ManifestCandidateTest.entry("0.4.2-beta1"),
        "history", Map.of("2.9-0.4.0", "notes")), false);

    @Test void internalTagsRequireNoExternalDataAndHistoricalNamesCannotInitiateARelease() {
        ReleaseCheck.verify("2.9/v0.4.1+stage1", null, true);
        assertThrows(GradleException.class, () -> ReleaseCheck.verify("2.9-v0.4.2", null, false));
    }

    @Test void historicalTagsReserveTheNameButDoNotRequireTheNewFeed() {
        ReleaseCheck.check(TARGET, List.of("2.9-v0.4.2-beta1"), "v2.9-0.4.0", 404, "");
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of("2.9-v0.4.2-beta2"), "", 404, ""));
    }

    @Test void publicTagsReserveAllSpellingsAndOrderByNumericStage() {
        for (String tag : List.of("2.9-v0.4.2-beta2", "2.9/v0.4.2-beta10", "2.9-0.4.2", "v2.9-0.4.2-rc1")) {
            GradleException conflict = assertThrows(GradleException.class,
                () -> ReleaseCheck.check(TARGET, List.of(tag), "", 200, LIVE));
            assertTrue(conflict.getMessage().contains("public tag"));
        }
        List<String> tags = List.of("2.9-v0.4.2-beta1", "2.9.3-0.4.2", "2.9-0.4.3", "2.9/v0.4.2+stage1",
            "2.9/snapshot/20261231", "legacy");
        ReleaseCheck.check(TARGET, tags, "", 200, LIVE);
        ReleaseCheck.check(VersionRules.parseTag("2.9/v0.4.2"), tags, "", 200, LIVE);
    }

    @Test void localTagsAreCheckedBeforeTaggingAndTheCanonicalCandidateCanCheckItself() {
        ReleaseCheck.check(TARGET, List.of(), "2.9-v0.4.2-beta1\n" + TARGET.tag(), 200, LIVE);
        for (String tag : List.of("2.9-v0.4.2-beta2", "2.9/v0.4.2-beta10", "2.9-0.4.2")) {
            GradleException conflict = assertThrows(GradleException.class,
                () -> ReleaseCheck.check(TARGET, List.of("2.9-v0.4.1"), tag, 200, LIVE));
            assertTrue(conflict.getMessage().contains("local tag"));
        }
    }

    @Test void targetsAndHistoryReservePublishedVersionsWithoutTags() {
        String live = MiniJson.toJson(Map.of(
            "stable", ManifestCandidateTest.entry("0.4.1+rev10"),
            "prerelease", ManifestCandidateTest.entry("0.4.2-beta1"),
            "history", Map.of("2.9-0.4.0", "notes", "2.9-0.4.3-pre1", "withdrawn")), false);
        for (String suffix : List.of("0.4.1", "0.4.1+rev2", "0.4.1+rev10", "0.4.2-beta1", "0.4.2-pre9",
                "0.4.0", "0.3.0", "0.4.3-pre1")) {
            Parsed tag = VersionRules.parseTag("2.9/v" + suffix);
            assertThrows(GradleException.class, () -> ReleaseCheck.check(tag, List.of(), "", 200, live), suffix);
        }
        ReleaseCheck.check(TARGET, List.of(), "", 200, live);
        ReleaseCheck.check(VersionRules.parseTag("2.9/v0.4.1+rev11"), List.of(), "", 200, live);
    }

    @Test void missingManifestIsAllowedOnlyBeforeTheFirstCanonicalRelease() {
        ReleaseCheck.check(TARGET, List.of("2.10-v0.4.1"), "2.9/v0.4.1+stage1\n" + TARGET.tag(), 404, "");
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of("2.9/v0.4.1"), "", 404, ""));
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of(), "2.9/v0.4.1", 404, ""));
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", 503, LIVE));
    }

    @Test void malformedManifestDoesNotSilentlyPermitARelease() {
        for (String bad : List.of("invalid", "[]", "{}", LIVE.replace("2.9-", "2.10-"), LIVE.replace("123", "\"123\""),
                LIVE.replace("2.9-0.4.0", "bad-key"), LIVE.replace("-beta1", ""),
                LIVE.replace("prerelease", "unsupported"), LIVE.replace("\"stable\"", "\"prerelease\""))) {
            assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", 200, bad), bad);
        }
    }
}
