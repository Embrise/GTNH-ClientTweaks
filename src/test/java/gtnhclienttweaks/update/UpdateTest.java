package gtnhclienttweaks.update;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.migration.source.SourceInfo;
import com.sun.net.httpserver.HttpServer;
import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpdateTest {
    private static final String ENTRY = "{\"version\":\"2.9-0.4.1\",\"fileName\":\"GTNH-ClientTweaks-2.9-0.4.1.jar\","
        + "\"downloadUrl\":\"https://example.org/download\",\"sha256\":\"" + String.join("", Collections.nCopies(64, "a")) + "\",\"size\":123";

    @Test void releaseOrderAndTracks() {
        String[] versions = {"2.9-0.4.0", "2.9-0.4.1-preview1", "2.9-0.4.1-beta1",
            "2.9-0.4.1-beta10", "2.9-0.4.1-rc1", "2.9-0.4.1", "2.9-0.4.1+stage1"};
        for (int i = 1; i < versions.length; i++) {
            assertTrue(VersionRules.isNewerOnSameTrack(versions[i], versions[i - 1]), versions[i]);
        }
        assertFalse(VersionRules.isNewerOnSameTrack("2.10-1.0.0", "2.9-0.4.1"));
        assertFalse(VersionRules.isNewerOnSameTrack("3.0-broken", "2.9-0.4.1"));
        assertTrue(VersionRules.isSameStableRelease("2.9-0.4.1", "2.9-0.4.1"));
        assertFalse(VersionRules.isSameStableRelease("2.10-0.4.1", "2.9-0.4.1"));
    }

    @Test void releaseParserRejectsOverflowAndKeepsVersionKindsSeparate() throws IOException {
        for (String invalid : new String[]{"2.9-2147483648.0.0", "2147483648.9-0.4.1",
                "2.9-0.4.1-rc2147483648", "2.9-0.4.1-rc0", "2.9-0.4.1\n", "3.0-broken"}) {
            assertNull(VersionRules.parse(invalid), invalid);
        }
        for (String excluded : new String[]{"0.4.1", "2.9-0.4.1+stage1", "2.9-0.4.1+dev2.abcdeff"}) {
            VersionRules.Parsed parsed = VersionRules.parse(excluded);
            assertNotNull(parsed, excluded);
            assertFalse(parsed.isTrackedRelease(), excluded);
            assertThrows(IOException.class, () -> UpdateManifest.parse(ENTRY.replace("2.9-0.4.1", excluded) + "}"));
        }
        assertTrue(VersionRules.parse("2.9-2147483647.0.0-rc2147483647").isPrerelease());
        assertTrue(VersionRules.parse("2.9-0.4.1").isStable());
        assertTrue(VersionRules.parse("2.9-0.4.1-beta1+dev2.abcdeff").isDevelopment());
    }

    @Test void generatesCanonicalIdentitiesAndReadsHistoricalOnes() {
        VersionRules.Parsed fix = VersionRules.parseTag("2.9.3/v0.4.1+fix10");
        assertEquals("2.9.3-0.4.1+fix10", fix.value());
        assertEquals("v0.4.1+fix10", fix.displayVersion());
        assertEquals("2.9.3/v0.4.1+fix10", fix.tag());
        assertTrue(fix.isStable());
        assertTrue(VersionRules.isNewerOnSameTrack(fix.value(), "2.9.3-0.4.1+fix2"));
        VersionRules.Parsed stage = VersionRules.parseTag("2.9.3/v0.4.1+fix10+stage10");
        VersionRules.Parsed dev = VersionRules.developmentVersion(stage, "config-editor", 0,
            "2026-12-29T06:30:12-08:00", "a1b2c3d", true);
        assertEquals("2.9.3-0.4.1+fix10+stage10+dev.config-editor.0.UTC8.202612292230.a1b2c3d.dirty", dev.value());
        assertTrue(dev.isDevelopment());
        assertNull(dev.tag());
        assertEquals(0, dev.compareProductVersion(stage));
        assertTrue(dev.compareProductVersion(fix) > 0);
        assertTrue(VersionRules.parse("2.9-0.4.1+stage2+dev.legacy.1.abcdef0").isDevelopment());
        assertEquals("2.9-0.4.1", VersionRules.parseHistorical("v2.9-0.4.1").value());
        assertNull(VersionRules.parseTag("2.9-0.4.1"));
        for (String invalid : Arrays.asList("-beta01", "-beta1+fix1", "+fix0", "+fix01", "+fix1+fix2", "+stage0",
                "+dev12", "+dev01.UTC8.202612292230.a1b2c3d", "+dev1.UTC8.202602292230.a1b2c3d", ".dirty"))
            assertNull(VersionRules.parse("2.9-0.4.1" + invalid), invalid);
    }

    @Test void v1KeepsAnOrdinaryRootAndOffersOnlyItsValidFix() throws IOException {
        String fixVersion = "2.9-0.4.1+fix10";
        String entry = ENTRY.replace("2.9-0.4.1", fixVersion) + "}";
        String json = ENTRY + ",\"stableFix\":" + entry + "}";
        assertEquals("2.9-0.4.1", UpdateManifest.parseEntry(UpdateManifest.parseRoot(json)).version);
        assertEquals(fixVersion, UpdateManifest.parse(json).version);
        assertEquals(Arrays.asList(fixVersion, "2.9-0.4.1"), new ArrayList<>(UpdateManifest.parse(json)
            .notesSince("2.9-0.4.0").keySet()));
        for (String invalid : Arrays.asList(entry.replace("2.9-0.4.1", "2.8-0.4.1"),
            entry.replace("0.4.1", "0.4.2"), entry.replace("+fix10", "-rc10"),
                        entry.replace(fixVersion + ".jar", "2.9-0.4.1.jar"), entry.replace("https://", "file://"),
            entry.replace("https://example.org/download", "https:///missing-host"))) {
            assertEquals("2.9-0.4.1", UpdateManifest.parse(ENTRY + ",\"stableFix\":" + invalid + "}").version);
        }
    }

    @Test void archiveWarningsUseProductVersionAndAcceptLegacyVersions() {
        assertTrue(SourceInfo.isNewerModVersion(" 0.4.2 ", "2.9-0.4.1"));
        assertTrue(SourceInfo.isNewerModVersion("2.10-0.4.2", "2.9-0.4.1"));
        assertFalse(SourceInfo.isNewerModVersion("2.10-0.4.1", "2.9-0.4.1"));
        assertFalse(SourceInfo.isNewerModVersion("3.0-broken", "2.9-0.4.1"));
        assertFalse(SourceInfo.isNewerModVersion("2147483648.0.0", "2.9-0.4.1"));
    }

    @Test void standaloneApplierLoadsItsReleaseRulesWithoutForge() throws Exception {
        Path dir = ApplierLauncher.extractApplierToTemp();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toUri().toURL()}, null)) {
            Class<?> helper = Class.forName("gtnhclienttweaks.update.UpdateApplier", true, loader);
            Method check = helper.getDeclaredMethod("standardNames", Path.class, Path.class);
            check.setAccessible(true);
            Path current = Paths.get("GTNH-ClientTweaks-2.9-0.4.1.jar");
            assertEquals(true, check.invoke(null, current, Paths.get("GTNH-ClientTweaks-2.9-0.4.2-rc1.jar")));
            assertEquals(false, check.invoke(null, current, Paths.get("GTNH-ClientTweaks-2.10-0.4.2.jar")));
            assertEquals(false, check.invoke(null, current, Paths.get("GTNH-ClientTweaks-2.9-2147483648.0.0.jar")));
            assertEquals(false, check.invoke(null, current, Paths.get("GTNH-ClientTweaks-custom.jar")));
            assertEquals(true, check.invoke(null, current, Paths.get("GTNH-ClientTweaks-2.9-0.4.1+fix1.jar")));
            Method pendingName = helper.getDeclaredMethod("standardPendingName", String.class);
            pendingName.setAccessible(true);
            assertEquals(true, pendingName.invoke(null, "GTNH-ClientTweaks-2.9-0.4.1+fix1.jar.pending"));
            assertEquals(false, pendingName.invoke(null, "GTNH-ClientTweaks-2.9-0.4.1+stage1.jar.pending"));
            Method cleanup = helper.getDeclaredMethod("cleanupTempDir", Path.class);
            cleanup.setAccessible(true);
            cleanup.invoke(null, dir);
            assertFalse(Files.exists(dir));
        } finally {
            UpdateApplier.cleanupTempDir(dir);
        }
    }


    @Test void notesExcludeOtherTracksAndPreviews() throws IOException {
        UpdateManifest release = UpdateManifest.parse(ENTRY + ",\"history\":{"
            + "\"2.9-0.4.0\":\"stable\",\"2.9-0.4.1-rc1\":\"preview\",\"2.8-0.4.0\":\"other\"}}");
        assertEquals(Arrays.asList("2.9-0.4.1", "2.9-0.4.0"), new ArrayList<>(release.notesSince("2.9-0.3.0").keySet()));
    }

    @Test void onlyNewerPreviewsOnTheSameTrackAreOffered() throws IOException {
        String version = "2.9-0.4.2-rc1";
        String preview = "{\"prerelease\":" + ENTRY.replace("2.9-0.4.1", version) + "}}";
        assertEquals(version, UpdateManifest.preview(UpdateManifest.parseRoot(preview),
            "2.9-0.4.1", "2.9-0.4.2-beta1").version);
        assertNull(UpdateManifest.preview(UpdateManifest.parseRoot(preview), "2.9-0.4.1", version));
        assertNull(UpdateManifest.preview(UpdateManifest.parseRoot(preview.replace("2.9-0.4.2", "2.10-0.4.2")),
            "2.9-0.4.1", "2.9-0.4.1"));
        assertNull(UpdateManifest.preview(UpdateManifest.parseRoot(preview.replace(version + ".jar", "2.9-0.4.2.jar")),
            "2.9-0.4.1", "2.9-0.4.1"));
    }

    @Test void internalCheckLeavesPendingUpdateAndShowsOnlyStableInformation(@TempDir Path mods) throws Exception {
        Path untouched = Files.write(mods.resolve("GTNH-ClientTweaks-2.9-0.4.1+fix1.jar.pending"), new byte[]{1});
        String internal = "2.9-0.4.0+stage1+dev0.UTC8.202612292230.a1b2c3d";
        String json = ENTRY + ",\"prerelease\":" + ENTRY.replace("2.9-0.4.1", "2.9-0.4.2-rc1") + "}}";
        HttpServer server = serve("/manifest", json.getBytes(StandardCharsets.UTF_8));
        try {
            UpdateManager.initializeOnStartup(mods, null, internal, Collections.emptyMap());
            String url = baseUrl(server) + "/manifest";
            UpdateManager.checkSync(url, internal, Collections.emptyMap(), false);
            assertEquals(UpdateManager.State.IDLE, UpdateManager.view().state);
            UpdateManager.checkSync(url, internal, Collections.emptyMap(), true);
            UpdateManager.View view = UpdateManager.view();
            assertEquals("2.9-0.4.1", view.stable.version);
            assertNull(view.preview);
            assertFalse(view.canOfferPreview());
            assertFalse(view.canReplace);
            assertEquals(UpdateManager.Badge.NONE, UpdateManager.badge());
            assertThrows(IOException.class, () -> UpdateManager.downloadSync(view.stable, mods, null));
            assertFalse(UpdateManager.launchApplierOnce());
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(untouched));
        } finally {
            server.stop(0);
            UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
        }
    }

    @Test void cumulativeFixDownloadsAppliesAndKeepsVerifiedRollback(@TempDir Path mods) throws Exception {
        String oldVersion = "2.9-0.4.1+fix1", fix = "2.9-0.4.1+fix10";
        Path old = writeUpdateJar(mods, oldVersion);
        String oldSha = Sha256.computeSha256(old);
        Path fixture = writeUpdateJar(Files.createDirectory(mods.resolve("fixture")), fix);
        byte[] bytes = Files.readAllBytes(fixture);
        String sha = Sha256.computeSha256(fixture);
        String fileName = fixture.getFileName().toString();
        HttpServer server = serve("/releases/download/2.9/v0.4.1+fix10/" + fileName, bytes);
        try {
            UpdateManager.initializeOnStartup(mods, old, oldVersion, Collections.emptyMap());
            String downloadUrl = baseUrl(server) + "/releases/download/2.9%2Fv0.4.1%2Bfix10/"
                + fileName.replace("+", "%2B");
            UpdateManifest update = new UpdateManifest(fix, baseUrl(server), downloadUrl, fileName, sha, bytes.length,
                "2.9", "cumulative update", Collections.emptyMap());
            UpdateManager.downloadSync(update, mods, old);
            assertEquals(UpdateManager.State.READY_TO_APPLY, UpdateManager.view().state);
            Path pending = mods.resolve(fileName + ".pending");
            assertTrue(UpdateFiles.verifyJar(pending, fix, sha));
            Path target = mods.resolve(fileName);
            Path sidecar = mods.resolve(UpdateManager.SIDECAR_NAME);
            UpdateManager.initializeOnStartup(mods, old, oldVersion, Collections.emptyMap());
            assertEquals(UpdateManager.State.READY_TO_APPLY, UpdateManager.view().state);
            UpdateApplier.recordAttempt(sidecar, old, oldSha, pending, sha);
            UpdateApplier.recordAttempt(sidecar, old, oldSha, pending, sha);
            assertTrue(UpdateApplier.previousFailure(sidecar, old, oldSha, pending, sha));
            // The replacement helper may retain the old pathname on a filesystem that cannot rename it safely.
            assertTrue(UpdateApplier.applyNow(old, pending, target, sha, sidecar, 0L));
            assertFalse(Files.exists(sidecar));
            assertFalse(Files.exists(UpdateApplier.failurePath(sidecar)));
            assertTrue(UpdateFiles.verifyJar(target, fix, sha) || UpdateFiles.verifyJar(old, fix, sha));
            Path rollback = mods.resolve(old.getFileName() + "." + oldSha + ".rollback");
            assertTrue(UpdateFiles.verifyJar(rollback, oldVersion, oldSha));
        } finally {
            server.stop(0);
            UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
        }
    }

    @Test void changedPendingJarStopsAsyncApply(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", next = "2.9-0.4.2";
        Path old = writeUpdateJar(mods, current);
        byte[] original = Files.readAllBytes(old);
        Path fixture = writeUpdateJar(Files.createDirectory(mods.resolve("fixture")), next);
        String name = fixture.getFileName().toString();
        HttpServer server = serve("/" + name, Files.readAllBytes(fixture));
        try {
            UpdateManager.initializeOnStartup(mods, old, current, Collections.emptyMap());
            UpdateManifest release = new UpdateManifest(next, baseUrl(server), baseUrl(server) + "/" + name,
                name, Sha256.computeSha256(fixture), Files.size(fixture), "2.9", "", Collections.emptyMap());
            UpdateManager.downloadSync(release, mods, old);
            Path pending = mods.resolve(name + ".pending");
            assertEquals(next, UpdateManager.view().pending);
            Files.write(pending, new byte[]{1});
            UpdateManager.applyAsync(false);
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (UpdateManager.view().applying && System.nanoTime() < deadline) {
                UpdateManager.finishApplyOnClientThread();
                Thread.sleep(5);
            }
            assertEquals(UpdateManager.State.ERROR, UpdateManager.view().state);
            assertTrue(UpdateManager.view().recoveryError);
            assertArrayEquals(original, Files.readAllBytes(old));
            assertFalse(Files.exists(UpdateApplier.failurePath(mods.resolve(UpdateManager.SIDECAR_NAME))));
        } finally {
            server.stop(0);
            UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
        }
    }

    private static Path writeUpdateJar(Path folder, String version) throws IOException {
        Path file = folder.resolve(VersionRules.parse(version).jarFileName());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("mcmod.info"));
            out.write(("[{\"modid\":\"gtnhclienttweaks\",\"version\":\"" + version + "\"}]").getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private static HttpServer serve(String path, byte[] bytes) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            exchange.sendResponseHeaders(200, bytes.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        return server;
    }

    private static String baseUrl(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test void dependencyBoundsAreInclusive() throws IOException {
        UpdateManifest release = UpdateManifest.parse(ENTRY + ",\"requiredMods\":{\"TConstruct\":{\"min\":\"1.14.123\"}}}");
        assertNull(release.checkCompatibility(Collections.singletonMap("tconstruct", "1.14.123-GTNH")));
        assertNotNull(release.checkCompatibility(Collections.singletonMap("TConstruct", "1.14.122")));
        assertThrows(IOException.class, () -> UpdateManifest.parse(ENTRY + ",\"requiredMods\":{\"x\":{\"max\":42}}}"));
    }

    @Test void releaseJarNamesRejectUnsafeNamesAndMismatchedVersions() {
        String version = "2.9-0.4.1";
        assertEquals("GTNH-ClientTweaks-2.9-0.4.1.jar", VersionRules.parse(version).jarFileName());
        assertTrue(VersionRules.matchesReleaseJarName(version, "GTNH-ClientTweaks-2.9-0.4.1.jar"));
        assertFalse(VersionRules.matchesReleaseJarName(version, "GTNH-ClientTweaks-2.9-0.4.2.jar"));
        for (String name : new String[]{"GTNH-ClientTweaks-../mod.jar", "GTNH-ClientTweaks-2.9-0.4.1.jar.pending",
                "GTNH-ClientTweaks-0.4.1.jar", "GTNH-ClientTweaks-2.9-0.4.1+stage1.jar"}) {
            assertNull(VersionRules.parseReleaseJarName(name), name);
        }
        assertFalse(UpdateFiles.isHttpUrl("file:///tmp/x.jar"));
    }
}
