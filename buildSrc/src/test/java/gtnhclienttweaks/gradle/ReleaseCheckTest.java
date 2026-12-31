package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.util.List;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseCheckTest {
    private static final Parsed TARGET = VersionRules.parseTag("2.9/v0.4.2-beta2");
    private static final String LIVE = MiniJson.toJson(ManifestCandidateTest.publish(
        ManifestCandidateTest.publish(ManifestCandidateTest.publish(null, "0.4.0"), "0.4.1"), "0.4.2-beta1"), false);

    @Test void internalTagsRequireNoExternalDataAndHistoricalNamesCannotInitiateARelease() {
        ReleaseCheck.verify("2.9/v0.4.1+stage1", null, true);
        assertThrows(GradleException.class, () -> ReleaseCheck.verify("2.9-v0.4.2", null, false));
    }

    @Test void publicTagsReserveCanonicalVersionsAndOrderByNumericStage() {
        for (String tag : List.of("2.9/v0.4.2-beta2", "2.9/v0.4.2-beta10", "2.9/v0.4.2", "2.9/v0.4.2-rc1")) {
            GradleException conflict = assertThrows(GradleException.class,
                () -> ReleaseCheck.check(TARGET, List.of(tag), "", 200, LIVE));
            assertTrue(conflict.getMessage().contains("public tag"));
        }
        List<String> tags = List.of("2.9-v0.4.2-beta1", "2.9.3-0.4.2", "2.9-0.5.0", "2.9/v0.4.2+stage1", "legacy");
        ReleaseCheck.check(TARGET, tags, "", 200, LIVE);
        ReleaseCheck.check(VersionRules.parseTag("2.9/v0.4.2"), tags, "", 200, LIVE);
    }

    @Test void localTagsAreCheckedBeforeTaggingAndTheCanonicalCandidateCanCheckItself() {
        ReleaseCheck.check(TARGET, List.of(), "2.9-v0.4.2-beta1\n" + TARGET.tag(), 200, LIVE);
        for (String tag : List.of("2.9/v0.4.2-rc1", "2.9/v0.4.2-beta10", "2.9/v0.4.2")) {
            GradleException conflict = assertThrows(GradleException.class,
                () -> ReleaseCheck.check(TARGET, List.of("2.9/v0.4.1"), tag, 200, LIVE));
            assertTrue(conflict.getMessage().contains("local tag"));
        }
    }

    @Test void activeReleasesAndHistoryReserveVersionsWithoutTags() {
        for (String suffix : List.of("0.4.1", "0.4.2-beta1", "0.4.2-pre9", "0.4.0")) {
            Parsed tag = VersionRules.parseTag("2.9/v" + suffix);
            assertThrows(GradleException.class, () -> ReleaseCheck.check(tag, List.of(), "", 200, LIVE), suffix);
        }
        ReleaseCheck.check(TARGET, List.of(), "", 200, LIVE);
        ReleaseCheck.check(VersionRules.parseTag("2.9/v0.4.1+rev1"), List.of(), "", 200, LIVE);
    }

    @Test void missingManifestIsAllowedOnlyForANewLine() {
        ReleaseCheck.check(TARGET, List.of("2.10-v0.4.1"), "2.9/v0.4.1+stage1\n" + TARGET.tag(), 404, "");
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of("2.9/v0.4.1"), "", 404, ""));
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of(), "2.9/v0.4.1", 404, ""));
        assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", 503, LIVE));
    }

    @Test void malformedManifestDoesNotSilentlyPermitARelease() {
        for (String bad : List.of("invalid", "[]", "{}", LIVE.replace("2.9-", "2.10-"), LIVE.replace(":2,", ":\"2\","),
                LIVE.replace("2.9-0.4.0", "bad-key"), LIVE.replace("-beta1", ""),
                LIVE.replace("prerelease", "stableRev"), LIVE.replace("\"track\"", "\"version\""))) {
            assertThrows(GradleException.class, () -> ReleaseCheck.check(TARGET, List.of(), "", 200, bad), bad);
        }
    }
}
