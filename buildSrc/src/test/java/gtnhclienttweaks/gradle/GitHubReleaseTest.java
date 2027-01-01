package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GitHubReleaseTest {
    private static final Parsed SNAPSHOT = VersionRules.parseTag("2.9/snapshot-abcdef0-UTC+8-202701011234");
    private static final byte[] JAR = {1, 2, 3};
    private static final String HASH = Sha256.toHex(Sha256.sha256Digest().digest(JAR));

    private static Map<String, Object> entry(Parsed tag) {
        return Map.of("fileName", tag.jarFileName(), "size", JAR.length, "sha256", HASH);
    }

    private static Map<String, Object> asset(Parsed tag, String hash) {
        return Map.of("id", 10, "name", tag.jarFileName(), "size", JAR.length, "state", "uploaded",
            "digest", "sha256:" + hash, "browser_download_url", "https://example.invalid/jar");
    }

    private static Map<String, Object> release(Parsed tag, boolean draft, List<?> files) {
        return Map.of("tag_name", tag.tag(), "name", tag.releaseTitle(), "body", "说明\r\n", "id", 7, "draft", draft,
            "assets", files, "prerelease", !tag.isStable(), "html_url", "https://example.invalid/release");
    }

    @Test void onlyAnEmptyMatchingDraftMayResumeAnUpload() {
        for (var tag : List.of(SNAPSHOT, VersionRules.parseTag("2.9/v0.4.2-beta1"), VersionRules.parseTag("2.9/v0.4.2"))) {
            var empty = release(tag, true, List.of());
            assertNull(GitHubRelease.attachment(empty, tag, "说明", entry(tag)));
            assertThrows(IllegalStateException.class, () -> GitHubRelease.attachment(empty, tag, "改动", entry(tag)));
            var jar = asset(tag, HASH);
            assertEquals(jar, GitHubRelease.attachment(release(tag, true, List.of(jar)), tag, "说明", entry(tag)));
            for (var assets : List.of(List.of(jar, jar), List.of(asset(tag, "wrong"))))
                assertThrows(IllegalStateException.class, () ->
                    GitHubRelease.attachment(release(tag, true, assets), tag, "说明", entry(tag)));
            var published = release(tag, false, List.of(jar));
            if (tag.isSnapshot()) assertEquals(jar, GitHubRelease.attachment(published, tag, "说明", entry(tag)));
            else assertThrows(IllegalStateException.class, () -> GitHubRelease.attachment(published, tag, "说明", entry(tag)));
        }
    }

    @Test void onePublicJarMustMatchTheOriginalAssetAndActualBytes() throws Exception {
        var tag = VersionRules.parseTag("2.9/v0.4.2");
        var published = release(tag, false, List.of(asset(tag, HASH)));
        var draft = Map.of("tag", tag.tag(), "releaseId", 7, "assetId", 10, "entry", entry(tag));
        var verified = GitHubRelease.verify(draft, published, (url, size) -> JAR);
        assertEquals("https://example.invalid/jar", verified.get("downloadUrl"));
        assertEquals(HASH, verified.get("sha256"));
        assertThrows(IllegalStateException.class, () -> GitHubRelease.verify(draft, published, (url, size) -> new byte[size]));
        var replaced = Map.of("tag", tag.tag(), "releaseId", 7, "assetId", 11, "entry", entry(tag));
        assertThrows(IllegalStateException.class, () -> GitHubRelease.verify(replaced, published, (url, size) -> JAR));
    }
}
