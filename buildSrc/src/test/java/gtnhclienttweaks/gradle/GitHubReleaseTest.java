package gtnhclienttweaks.gradle;

import com.sun.net.httpserver.HttpServer;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class GitHubReleaseTest {
    private static final Parsed SNAPSHOT = VersionRules.parseTag("2.9/snapshot-202701011234", "abcdef0");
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
        return Map.of("tag_name", tag.tag(), "name", tag.tag(), "body", "说明\r\n", "id", 7, "draft", draft,
            "assets", files, "prerelease", !tag.isStable(), "html_url", "https://example.invalid/release");
    }

    @Test void theTestedJarMustBeUnchangedBeforeUpload(@TempDir Path directory) throws Exception {
        Path jar = Files.write(directory.resolve(SNAPSHOT.jarFileName()), JAR);
        GitHubRelease.checkJar(SNAPSHOT, entry(SNAPSHOT), jar);
        Files.write(jar, new byte[]{3, 2, 1});
        assertThrows(IllegalStateException.class, () -> GitHubRelease.checkJar(SNAPSHOT, entry(SNAPSHOT), jar));
        Files.write(jar, new byte[]{1});
        assertThrows(IllegalStateException.class, () -> GitHubRelease.checkJar(SNAPSHOT, entry(SNAPSHOT), jar));
    }

    @Test void draftsRequireTheExactMainlineCommitVersionChannelAndNotes(@TempDir Path directory) throws Exception {
        for (String name : List.of("2.9/v0.4.2-beta1", "2.9/v0.4.2", "2.9/v0.4.2+rev1")) {
            Parsed tag = VersionRules.parseTag(name);
            Path jar = Files.write(directory.resolve(tag.jarFileName()), JAR);
            Path notes = Files.writeString(directory.resolve("notes.md"), "说明\n");
            var data = new HashMap<>(entry(tag));
            data.put("version", tag.value());
            data.put("summary", "说明");
            var receipt = new HashMap<String, Object>(Map.of("tag", name, "head", "commit", "version", tag.value(),
                "channel", tag.releaseChannel(), "entry", data));
            assertEquals("说明", GitHubRelease.prepareFiles(tag, "commit", "oid", receipt, directory));
            assertArrayEquals(JAR, Files.readAllBytes(jar));
            for (String key : List.of("head", "tag", "version", "channel")) {
                Object original = receipt.put(key, "wrong");
                assertThrows(IllegalStateException.class, () -> GitHubRelease.prepareFiles(tag, "commit", "oid", receipt, directory));
                receipt.put(key, original);
            }
            data.put("version", SNAPSHOT.value());
            assertThrows(IllegalStateException.class, () -> GitHubRelease.prepareFiles(tag, "commit", "oid", receipt, directory));
            data.put("version", tag.value());
            Files.writeString(notes, "其他说明");
            assertThrows(IllegalStateException.class, () -> GitHubRelease.prepareFiles(tag, "commit", "oid", receipt, directory));
        }
    }

    @Test void onlySuccessfulCompletedRunsAuthorizePublication() throws Exception {
        String link = "https://example.invalid/run";
        assertFalse(GitHub.passed(Map.of(), link));
        assertFalse(GitHub.passed(Map.of("status", "in_progress", "conclusion", "success"), link));
        for (String result : List.of("failure", "cancelled", "skipped")) {
            var run = Map.<String, Object>of("status", "completed", "conclusion", result);
            assertThrows(IOException.class, () -> GitHub.passed(run, link));
        }
        assertTrue(GitHub.passed(Map.of("status", "completed", "conclusion", "success"), link));
    }

    @Test @Timeout(15)
    void interruptedGetRestartsFromScratchButOversizeAndForbiddenStopImmediately() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                int call = requests.incrementAndGet();
                if (call == 4) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                exchange.sendResponseHeaders(200, JAR.length);
                exchange.getResponseBody().write(call == 1 ? new byte[]{9} : JAR);
                exchange.getResponseBody().flush();
            }
        });
        server.start();
        try {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            assertThrows(IOException.class, () -> GitHub.download(url.toString(), JAR.length));
            assertArrayEquals(JAR, GitHub.get(url, JAR.length, 1));
            assertEquals(2, requests.get());
            assertThrows(ProtocolException.class, () -> GitHub.get(url, JAR.length - 1, 1));
            assertEquals(3, requests.get());
            assertThrows(ProtocolException.class, () -> GitHub.get(url, JAR.length, 1));
            assertEquals(4, requests.get());
        } finally {
            server.stop(0);
        }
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

    @Test void snapshotVerificationUsesTheTestedFilenameAndChecksTheTag() throws Exception {
        var published = release(SNAPSHOT, false, List.of(asset(SNAPSHOT, HASH)));
        var draft = Map.of("tag", "2.9/snapshot-202701011234", "releaseId", 7, "assetId", 10, "entry", entry(SNAPSHOT));
        assertEquals(HASH, GitHubRelease.verify(draft, published, (url, size) -> JAR).get("sha256"));
        for (String name : List.of("2.9/snapshot-202701011235", "2.10/snapshot-202701011234", "2.9/snapshot/202701011234")) {
            var wrong = Map.of("tag", name, "releaseId", 7, "assetId", 10, "entry", entry(SNAPSHOT));
            assertThrows(IllegalStateException.class, () -> GitHubRelease.verify(wrong, published, (url, size) -> JAR));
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
