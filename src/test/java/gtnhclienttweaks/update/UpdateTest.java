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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpdateTest {
    private static final String ENTRY = "{\"version\":\"2.9-0.4.1\",\"fileName\":\"GTNH-ClientTweaks-2.9-0.4.1.jar\","
        + "\"downloadUrl\":\"https://example.org/download\",\"sha256\":\"" + String.join("", Collections.nCopies(64, "a")) + "\",\"size\":123";

    @Test void feedUsesTheExactTrackAndRejectsAnInconsistentRoot() throws IOException {
        for (String suffix : Arrays.asList("", "-pre1", "-beta1", "-rc1", "+rev1", "+stage1", "+dev0.UTC8.202612292230.a1b2c3d"))
            assertEquals(UpdateManager.MANIFEST_BASE_URL + "2.9/v1.json",
                UpdateManager.manifestUrlForVersion("2.9-0.4.2" + suffix));
        assertEquals(UpdateManager.MANIFEST_BASE_URL + "2.9.3/v1.json", UpdateManager.manifestUrlForVersion("2.9.3-0.4.2"));
        assertNull(UpdateManager.manifestUrlForVersion("0.4.2"));
        assertEquals("2.9-0.4.1", UpdateManifest.parse(ENTRY + ",\"track\":\"2.9\",\"schemaVersion\":1}").version);
        for (String invalid : Arrays.asList(ENTRY + ",\"track\":\"2.9.3\"}", ENTRY + ",\"schemaVersion\":2}",
                ENTRY.replace("0.4.1", "0.4.1+rev1") + "}", ENTRY.replace("0.4.1", "0.4.2-beta1") + "}")) {
            assertThrows(IOException.class, () -> UpdateManifest.parse(invalid), invalid);
        }
    }

    @Test void releaseOrderAndTracks() {
        String[] versions = {"2.9-0.4.0", "2.9-0.4.1-pre1", "2.9-0.4.1-beta1",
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
        VersionRules.Parsed revision = VersionRules.parseTag("2.9.3/v0.4.1+rev10");
        assertEquals("2.9.3-0.4.1+rev10", revision.value());
        assertEquals("v0.4.1+rev10", revision.displayVersion());
        assertEquals("2.9.3/v0.4.1+rev10", revision.tag());
        assertTrue(revision.isStable());
        assertTrue(revision.isRevision());
        assertTrue(VersionRules.isNewerOnSameTrack(revision.value(), "2.9.3-0.4.1"));
        assertTrue(VersionRules.isNewerOnSameTrack("2.9.3-0.4.2-pre1", revision.value()));
        assertTrue(VersionRules.isNewerOnSameTrack(revision.value(), "2.9.3-0.4.1+rev2"));
        VersionRules.Parsed stage = VersionRules.parseTag("2.9.3/v0.4.1+rev10+stage10");
        VersionRules.Parsed dev = VersionRules.developmentVersion(stage, "config-editor", 0,
            "2026-12-29T06:30:12-08:00", "a1b2c3d", true);
        assertEquals("2.9.3-0.4.1+rev10+stage10+dev.config-editor.0.UTC8.202612292230.a1b2c3d.dirty", dev.value());
        assertTrue(dev.isDevelopment());
        assertNull(dev.tag());
        assertEquals(0, dev.compareProductVersion(stage));
        assertTrue(dev.compareProductVersion(revision) > 0);
        assertTrue(VersionRules.parse("2.9-0.4.1+stage2+dev.legacy.1.abcdef0").isDevelopment());
        assertEquals("2.9-0.4.1", VersionRules.parseHistorical("v2.9-0.4.1").value());
        assertNull(VersionRules.parseTag("2.9-0.4.1"));
        for (String invalid : Arrays.asList("+fix1", "+revision1", "-preview1", "-beta01", "-beta1+rev1",
                "+rev0", "+rev01", "+rev1+rev2", "+stage0",
                "+dev12", "+dev01.UTC8.202612292230.a1b2c3d", "+dev1.UTC8.202602292230.a1b2c3d", ".dirty"))
            assertNull(VersionRules.parse("2.9-0.4.1" + invalid), invalid);
    }

    @Test void v1KeepsAnOrdinaryRootAndOffersOnlyItsValidRevision() throws IOException {
        String revisionVersion = "2.9-0.4.1+rev10";
        String entry = ENTRY.replace("2.9-0.4.1", revisionVersion) + "}";
        String json = ENTRY + ",\"stableRev\":" + entry + "}";
        assertEquals("2.9-0.4.1", UpdateManifest.parseEntry(UpdateManifest.parseRoot(json)).version);
        assertEquals(revisionVersion, UpdateManifest.parse(json).version);
        assertEquals(Arrays.asList(revisionVersion, "2.9-0.4.1"), new ArrayList<>(UpdateManifest.parse(json)
            .notesSince("2.9-0.4.0").keySet()));
        for (String invalid : Arrays.asList(entry.replace("2.9-0.4.1", "2.8-0.4.1"),
            entry.replace("0.4.1", "0.4.2"), entry.replace("+rev10", "-rc10"),
            entry.replace(revisionVersion + ".jar", "2.9-0.4.1.jar"), entry.replace("https://", "file://"),
            entry.replace("123}", "123,\"track\":\"2.9.3\"}"), entry.replace("123}", "123,\"schemaVersion\":2}"),
            entry.replace("123}", "1.5}"), entry.replace("123}", "20971521}"),
            entry.replace("https://example.org/download", "https:///missing-host"))) {
            assertEquals("2.9-0.4.1", UpdateManifest.parse(ENTRY + ",\"stableRev\":" + invalid + "}").version);
        }
    }

    @Test void archiveWarningsUseProductVersionAndAcceptLegacyVersions() {
        assertTrue(SourceInfo.isNewerModVersion(" 0.4.2 ", "2.9-0.4.1"));
        assertTrue(SourceInfo.isNewerModVersion("2.10-0.4.2", "2.9-0.4.1"));
        assertFalse(SourceInfo.isNewerModVersion("2.10-0.4.1", "2.9-0.4.1"));
        assertFalse(SourceInfo.isNewerModVersion("3.0-broken", "2.9-0.4.1"));
        assertFalse(SourceInfo.isNewerModVersion("2147483648.0.0", "2.9-0.4.1"));
    }

    @Test void standaloneApplierLoadsItsReleaseRulesWithoutForge(@TempDir Path records) throws Exception {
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
            assertEquals(true, check.invoke(null, current, Paths.get("GTNH-ClientTweaks-2.9-0.4.1+rev1.jar")));
            Method pendingName = helper.getDeclaredMethod("standardPendingName", String.class);
            pendingName.setAccessible(true);
            assertEquals(true, pendingName.invoke(null, "GTNH-ClientTweaks-2.9-0.4.1+rev1.jar.pending"));
            assertEquals(false, pendingName.invoke(null, "GTNH-ClientTweaks-2.9-0.4.1+stage1.jar.pending"));
            Method matchesSha = helper.getDeclaredMethod("matchesSha256", Path.class, String.class);
            matchesSha.setAccessible(true);
            Path helperClass = dir.resolve("gtnhclienttweaks/update/UpdateApplier.class");
            assertEquals(true, matchesSha.invoke(null, helperClass, Sha256.computeSha256(helperClass)));
            assertEquals(false, matchesSha.invoke(null, helperClass, String.join("", Collections.nCopies(64, "0"))));
            String version = "2.9-0.4.2", sha = String.join("", Collections.nCopies(64, "a"));
            Path sidecar = records.resolve("pending.properties"), proof = records.resolve("proof");
            Path pending = records.resolve(VersionRules.parse(version).jarFileName() + ".pending");
            byte[] identity = pendingRecord(version, sha);
            Files.write(proof, identity);
            Method installRecord = helper.getDeclaredMethod("installRecord", Path.class, Path.class, Path.class, String.class);
            installRecord.setAccessible(true);
            assertArrayEquals(identity, (byte[]) installRecord.invoke(null, sidecar, proof, pending, sha));
            assertNull(installRecord.invoke(null, sidecar, proof, current, sha));
            assertNull(installRecord.invoke(null, sidecar, proof, pending, String.join("", Collections.nCopies(64, "b"))));
            Method cleanup = helper.getDeclaredMethod("cleanupTempDir", Path.class);
            cleanup.setAccessible(true);
            cleanup.invoke(null, dir);
            assertFalse(Files.exists(dir));
        } finally {
            UpdateApplier.cleanupTempDir(dir);
        }
    }

    @Test void standaloneApplierRejectsTrackChangesDowngradesAndMislabeledFiles(@TempDir Path mods) throws IOException {
        String current = "2.9-0.4.2+rev1";
        Path old = writeUpdateJar(mods, current);
        String before = Sha256.computeSha256(old);
        for (String next : Arrays.asList("2.9.3-0.4.3", "2.9-0.4.2", "2.9-0.4.3+stage1", "2.9-0.4.3")) {
            Path fixture = writeUpdateJar(mods, next);
            Path pending = Files.move(fixture, fixture.resolveSibling(fixture.getFileName() + ".pending"));
            Path advertised = next.equals("2.9-0.4.3")
                ? mods.resolve(VersionRules.parse("2.9-0.4.4").jarFileName()) : fixture;
            String sha = Sha256.computeSha256(pending);
            assertFalse(UpdateApplier.applyNow(old, pending, advertised, sha, null, 0L), next);
            assertTrue(UpdateFiles.verifyJar(old, current, before));
            assertTrue(UpdateFiles.verifyJar(pending, next, sha));
            assertFalse(Files.exists(advertised));
        }
    }

    @Test void unverifiedRecoveryRecordsAreRetainedByClientAndApplier(@TempDir Path root) throws Exception {
        String current = "2.9-0.4.1", next = "2.9-0.4.2";
        for (String defect : Arrays.asList("mismatch", "sha", "malformed", "oversize")) {
            Path mods = Files.createDirectory(root.resolve(defect));
            Path old = writeUpdateJar(mods, current), target = mods.resolve(VersionRules.parse(next).jarFileName());
            Path pending = Files.move(writeUpdateJar(mods, next), target.resolveSibling(target.getFileName() + ".pending"));
            String oldSha = Sha256.computeSha256(old), sha = Sha256.computeSha256(pending);
            byte[] invalid = defect.equals("mismatch") ? pendingRecord("2.9-0.4.3", sha)
                : defect.equals("sha") ? pendingRecord(next, String.join("", Collections.nCopies(64, "0")))
                : defect.equals("malformed") ? "version=\\uZZZZ".getBytes(StandardCharsets.UTF_8)
                : new byte[2 * 1024 * 1024 + 1];
            Path sidecar = Files.write(mods.resolve(PendingRecord.SIDECAR_NAME), invalid);
            try {
                // A record referring to another valid file may be retired as stale if that file
                // is absent. Keep its payload present but unverified to exercise the mismatch.
                if (defect.equals("mismatch")) Files.write(mods.resolve(VersionRules.parse("2.9-0.4.3").jarFileName() + ".pending"), new byte[]{1});
                UpdateManager.initializeOnStartup(mods, old, current, Collections.emptyMap());
                assertEquals(UpdateManager.State.RECOVERY_FAILED, UpdateManager.view().state(), defect);
                assertTrue(UpdateManager.view().state().isError());
                UpdateManager.onShutdown();
                assertEquals(UpdateManager.State.RECOVERY_FAILED, UpdateManager.view().state(), defect);
                assertFalse(Files.exists(UpdateApplier.failurePath(sidecar)), defect);
                assertArrayEquals(invalid, Files.readAllBytes(sidecar), defect);
                assertTrue(UpdateFiles.verifyJar(pending, next, sha), defect);
                UpdateApplier.recordAttempt(sidecar, old, oldSha, pending, sha);
                // The helper's actual swap has independent authorization. A corrupt or unrelated
                // record must neither authorize deleting that record nor suppress the rollback.
                assertTrue(UpdateApplier.applyNow(old, pending, target, sha, sidecar, 0L), defect);
                assertArrayEquals(invalid, Files.readAllBytes(sidecar), defect);
                assertTrue(UpdateFiles.verifyJar(target, next, sha) || UpdateFiles.verifyJar(old, next, sha), defect);
                assertTrue(UpdateFiles.verifyJar(mods.resolve(old.getFileName() + "." + oldSha + ".rollback"), current, oldSha), defect);
                assertFalse(Files.exists(UpdateApplier.failurePath(sidecar)), defect);
            } finally {
                UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
            }
        }
    }

    // Tests run on Java 8. Exercise automatic staging independently from the actual launcher,
    // which still probes ProcessHandle before recording an attempt or starting a process.
    private static void startAutomatic(Path mods, Path old, String version, java.util.Map<String, String> installed) {
        UpdateManager.initializeOnStartup(new UpdateInstallation(mods, old, version, installed, true));
    }

    @Test void pendingRecoveryStillRequiresCompatibleDeclaration(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", next = "2.9-0.4.2";
        Path old = writeUpdateJar(mods, current), target = writeUpdateJar(mods, next);
        Path pending = Files.move(target, target.resolveSibling(target.getFileName() + ".pending"));
        String identity = new String(pendingRecord(next, Sha256.computeSha256(pending)), StandardCharsets.UTF_8);
        Path sidecar = mods.resolve(PendingRecord.SIDECAR_NAME);
        try {
            for (String declaration : Arrays.asList("", "requiredMods=not-json\n",
                    "requiredMods={\"TConstruct\":{\"min\":\"1.14.123\"}}\n")) {
                byte[] bytes = identity.replace("requiredMods={}\n", declaration).getBytes(StandardCharsets.UTF_8);
                Files.write(sidecar, bytes);
                UpdateManager.initializeOnStartup(mods, old, current, Collections.emptyMap());
                assertEquals(UpdateManager.State.RECOVERY_FAILED, UpdateManager.view().state(), declaration);
                assertArrayEquals(bytes, Files.readAllBytes(sidecar));
                assertTrue(Files.isRegularFile(pending));
            }
            startAutomatic(mods, old, current, Collections.singletonMap("TConstruct", "1.14.123"));
            assertEquals(UpdateManager.State.READY_TO_APPLY, UpdateManager.view().state());
        } finally {
            UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
        }
    }

    @Test void runtimeWithoutProcessHandlesPreservesPendingAndAllowsManualRecheck(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", next = "2.9-0.4.2";
        Path old = writeUpdateJar(mods, current), target = writeUpdateJar(mods, next);
        Path pending = Files.move(target, target.resolveSibling(target.getFileName() + ".pending"));
        byte[] payload = Files.readAllBytes(pending), original = Files.readAllBytes(old);
        String release = "https://example.org/release";
        byte[] record = (new String(pendingRecord(next, Sha256.computeSha256(pending)), StandardCharsets.UTF_8)
            + "releaseUrl=" + release + "\n").getBytes(StandardCharsets.UTF_8);
        Path sidecar = Files.write(mods.resolve(PendingRecord.SIDECAR_NAME), record);
        HttpServer server = serve("/manifest", (ENTRY.replace(current, next) + "}").getBytes(StandardCharsets.UTF_8));
        try {
            if ("1.8".equals(System.getProperty("java.specification.version"))) {
                assertTrue(ApplierLauncher.currentPid() <= 0);
                UpdateManager.initializeOnStartup(mods, old, current, Collections.emptyMap());
            } else {
                UpdateManager.initializeOnStartup(new UpdateInstallation(mods, old, current, Collections.emptyMap(), false));
            }
            UpdateManager.View manual = UpdateManager.view();
            assertEquals(UpdateManager.State.MANUAL_INSTALL, manual.state(), manual.detail());
            assertEquals(UpdateManager.Badge.AVAILABLE, UpdateManager.badge());
            assertEquals(next, manual.getEffectiveTargetVersion());
            assertEquals(release, manual.getEffectiveReleaseUrl());
            assertFalse(manual.canReplace());
            assertFalse(manual.automaticReplacementSupported());
            assertFalse(manual.canApply());
            assertFalse(UpdateManager.canRestart());
            assertTrue(manual.canCheck(true));
            assertNull(UpdateManager.checkAsync(baseUrl(server) + "/manifest", false));
            UpdateManager.applyAsync(manual, false);
            UpdateManager.onShutdown();
            assertEquals(manual, UpdateManager.view());

            GatedResponse invalid = new GatedResponse(server, "/invalid", new byte[]{1});
            try {
                UpdateManager.checkAsync(baseUrl(server) + "/invalid", true);
                assertTrue(invalid.started.await(5, TimeUnit.SECONDS));
                assertTrue(UpdateManager.view().showManualInstall());
                assertEquals(release, UpdateManager.view().getEffectiveReleaseUrl());
            } finally {
                invalid.release.countDown();
            }
            UpdateManager.View failed = awaitUpdateWork();
            assertEquals(UpdateManager.State.CHECK_FAILED, failed.state());
            assertTrue(failed.showManualInstall());
            assertEquals(release, failed.getEffectiveReleaseUrl());
            assertEquals(next, failed.getEffectiveTargetVersion());
            UpdateManager.checkAsync(baseUrl(server) + "/absent", true);
            UpdateManager.View absent = awaitUpdateWork();
            assertEquals(UpdateManager.State.NO_MANIFEST, absent.state());
            assertTrue(absent.showManualInstall());
            assertEquals(release, absent.getEffectiveReleaseUrl());

            assertNotNull(UpdateManager.checkAsync(baseUrl(server) + "/manifest", true));
            UpdateManager.View offer = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, offer.state(), offer.detail());
            assertEquals(next, offer.pending());
            assertFalse(offer.showManualInstall());
            assertFalse(offer.canDownload(offer.stable()));
            UpdateManager.downloadAsync(offer.stable());
            assertEquals(offer, UpdateManager.view());
            assertArrayEquals(original, Files.readAllBytes(old));
            assertArrayEquals(payload, Files.readAllBytes(pending));
            assertArrayEquals(record, Files.readAllBytes(sidecar));
            assertFalse(Files.exists(UpdateApplier.failurePath(sidecar)));
        } finally {
            stopUpdateFixture(server);
        }
    }

    @Test void previewDetailsDoNotRequireInstallationPermission(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.2-beta1", next = "2.9-0.4.2-rc1";
        Path old = writeUpdateJar(mods, current);
        String preview = ENTRY.replace("2.9-0.4.1", next)
            + ",\"gtnhRange\":\"2.9.0–2.9.3\",\"requiredMods\":{\"TConstruct\":{}}}";
        String doc = ENTRY + ",\"prerelease\":" + preview + "}";
        HttpServer server = serve("/manifest", doc.getBytes(StandardCharsets.UTF_8));
        try {
            String endpoint = baseUrl(server) + "/manifest";
            startAutomatic(mods, old, current, Collections.emptyMap());
            UpdateManager.checkAsync(endpoint, true);
            UpdateManager.View blocked = awaitUpdateWork();
            assertTrue(blocked.canReplace());
            assertTrue(blocked.canOfferPreview());
            assertTrue(blocked.hasTrackedIncompatiblePrerelease());
            assertSame(blocked.preview(), blocked.notesSource());
            assertFalse(blocked.canDownload(blocked.preview()));
            UpdateManager.downloadAsync(blocked.preview());
            assertEquals(blocked, UpdateManager.view());

            for (boolean supported : new boolean[]{false, true}) {
                UpdateManager.initializeOnStartup(new UpdateInstallation(mods, old, current,
                    Collections.singletonMap("TConstruct", "1.14.123"), supported));
                UpdateManager.checkAsync(endpoint, true);
                UpdateManager.View offered = awaitUpdateWork();
                assertTrue(offered.canOfferPreview());
                assertTrue(offered.hasTrackedPrereleaseUpdate());
                assertEquals(next, offered.getEffectiveTargetVersion());
                assertEquals("2.9.0–2.9.3", offered.notesSource().gtnhRange);
                assertEquals(supported, offered.canDownload(offered.preview()));
                assertFalse(offered.canDownload(offered.stable()));
                assertFalse(offered.canDownload(blocked.preview()));
            }
        } finally {
            stopUpdateFixture(server);
        }
    }

    @Test void exitingCannotCheckOrStartAnotherAction() throws Exception {
        UpdateManifest target = UpdateManifest.parse(ENTRY + "}");
        UpdateManager.View exiting = new UpdateManager.View(UpdateManager.State.EXITING, target, target,
            target, null, "2.9-0.4.0", "", target.version, target.releaseUrl, true, true, false, 0, 0);
        assertFalse(exiting.canCheck(true));
        assertFalse(exiting.canCheck(false));
        assertFalse(exiting.canOfferPreview());
        assertFalse(exiting.canDownload(target));
        assertFalse(exiting.canApply());
    }

    private static byte[] pendingRecord(String version, String sha) {
        return ("version=" + version + "\nfileName=" + VersionRules.parse(version).jarFileName()
            + "\nsha256=" + sha + "\nrequiredMods={}\n").getBytes(StandardCharsets.UTF_8);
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
        assertNull(UpdateManifest.preview(UpdateManifest.parseRoot(preview.replace("123}", "20971521}")),
            "2.9-0.4.1", "2.9-0.4.1"));
    }

    @Test void prereleaseUsersReturnToStableBeforeStartingANewCycle() throws Exception {
        String stable = ENTRY.replace("0.4.1", "0.4.2"), next = ENTRY.replace("0.4.1", "0.4.3-pre1");
        String doc = stable + ",\"prerelease\":" + next + "}}";
        HttpServer server = serve("/manifest", doc.getBytes(StandardCharsets.UTF_8));
        try {
            String endpoint = baseUrl(server) + "/manifest";
            UpdateManager.initializeOnStartup(null, null, "2.9-0.4.2-beta1", Collections.emptyMap());
            UpdateManager.checkAsync(endpoint, true);
            UpdateManager.View upgrading = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, upgrading.state(), upgrading.detail());
            assertEquals("2.9-0.4.2", upgrading.getEffectiveTargetVersion());
            assertNull(upgrading.preview());

            UpdateManager.initializeOnStartup(null, null, "2.9-0.4.2", Collections.emptyMap());
            UpdateManager.checkAsync(endpoint, true);
            UpdateManager.View stableUser = awaitUpdateWork();
            assertTrue(stableUser.canOfferPreview());
            assertEquals("2.9-0.4.3-pre1", stableUser.preview().version);
            assertEquals(UpdateManager.Badge.NONE, UpdateManager.badge());

            UpdateManager.initializeOnStartup(null, null, "2.9.3-0.4.1", Collections.emptyMap());
            UpdateManager.checkAsync(endpoint, true);
            assertEquals(UpdateManager.State.CHECK_FAILED, awaitUpdateWork().state());
        } finally {
            stopUpdateFixture(server);
        }
    }

    @Test void rootOnlyClientThenUpdatedClientInstallFromTheSameManifest(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", ordinary = "2.9-0.4.2", revision = "2.9-0.4.2+rev2";
        Path original = writeUpdateJar(mods, current);
        Path releases = Files.createDirectory(mods.resolve("fixtures"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        try {
            String root = serveJar(server, releases, ordinary);
            String manifest = root.substring(0, root.length() - 1) + ",\"stableRev\":" + serveJar(server, releases, revision) + "}";
            serve(server, "/manifest", manifest.getBytes(StandardCharsets.UTF_8));

            // Simulate an older reader that knows only the root fields of v1.
            UpdateManifest first = UpdateManifest.parseEntry(UpdateManifest.parseRoot(manifest));
            assertEquals(ordinary, first.version);
            new UpdateInstallation(mods, original, current, Collections.emptyMap(), true).download(first, (done, total) -> {});
            Path upgraded = applyStaged(original, first);

            startAutomatic(mods, upgraded, ordinary, Collections.emptyMap());
            UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            UpdateManager.View offer = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, offer.state(), offer.detail());
            assertEquals(revision, offer.stable().version);
            UpdateManager.downloadAsync(offer.stable());
            assertEquals(UpdateManager.State.READY_TO_APPLY, awaitUpdateWork().state());
            Path latest = applyStaged(upgraded, offer.stable());

            // Withdrawing the revision must never downgrade an already updated installation.
            serve(server, "/ordinary", root.getBytes(StandardCharsets.UTF_8));
            UpdateManager.initializeOnStartup(mods, latest, revision, Collections.emptyMap());
            UpdateManager.checkAsync(baseUrl(server) + "/ordinary", true);
            assertEquals(UpdateManager.State.UP_TO_DATE, awaitUpdateWork().state());
            assertEquals(UpdateManager.Badge.NONE, UpdateManager.badge());
        } finally {
            stopUpdateFixture(server);
        }
    }

    private static String serveJar(HttpServer server, Path folder, String version) throws IOException {
        Path jar = writeUpdateJar(folder, version);
        String path = "/" + jar.getFileName();
        serve(server, path, Files.readAllBytes(jar));
        return manifestEntry(version, baseUrl(server) + path, Sha256.computeSha256(jar), Files.size(jar));
    }

    private static Path applyStaged(Path current, UpdateManifest update) throws IOException {
        Path target = current.resolveSibling(update.fileName);
        Path pending = current.resolveSibling(update.fileName + ".pending");
        Path sidecar = current.resolveSibling(PendingRecord.SIDECAR_NAME);
        UpdateApplier.recordAttempt(sidecar, current, Sha256.computeSha256(current), pending, update.sha256);
        assertTrue(UpdateApplier.applyNow(current, pending, target, update.sha256, sidecar, 0L));
        assertFalse(Files.exists(sidecar));
        Path installed = Files.exists(target) ? target : current;
        assertTrue(UpdateFiles.verifyJar(installed, update.version, update.sha256));
        return installed;
    }

    @Test void internalCheckLeavesPendingUpdateAndShowsOnlyStableInformation(@TempDir Path mods) throws Exception {
        Path untouched = Files.write(mods.resolve("GTNH-ClientTweaks-2.9-0.4.1+rev1.jar.pending"), new byte[]{1});
        String internal = "2.9-0.4.0+stage1+dev0.UTC8.202612292230.a1b2c3d";
        HttpServer server = serve("/unexpected-download", new byte[]{1});
        try {
            String entry = ENTRY.replace("https://example.org/download", baseUrl(server) + "/unexpected-download");
            String json = entry + ",\"prerelease\":" + entry.replace("2.9-0.4.1", "2.9-0.4.2-rc1") + "}}";
            serve(server, "/manifest", json.getBytes(StandardCharsets.UTF_8));
            UpdateManager.initializeOnStartup(mods, null, internal, Collections.emptyMap());
            String url = baseUrl(server) + "/manifest";
            UpdateManager.checkAsync(url, false);
            assertEquals(UpdateManager.State.IDLE, UpdateManager.view().state());
            UpdateManager.checkAsync(url, true);
            UpdateManager.View view = awaitUpdateWork();
            assertEquals(view, UpdateManager.view());
            assertEquals(view.hashCode(), UpdateManager.view().hashCode());
            assertTrue(view.toString().contains("state="));
            assertEquals("2.9-0.4.1", view.stable().version);
            assertNull(view.preview());
            assertFalse(view.canOfferPreview());
            assertFalse(view.canReplace());
            assertEquals(UpdateManager.Badge.NONE, UpdateManager.badge());
            UpdateManager.downloadAsync(view.stable());
            assertEquals(view.state(), UpdateManager.view().state());
            UpdateManager.onShutdown();
            assertEquals(view.state(), UpdateManager.view().state());
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(untouched));
        } finally {
            stopUpdateFixture(server);
        }
    }

    @Test void cumulativeRevisionChecksAndDownloadsOnceAndKeepsVerifiedRollback(@TempDir Path mods) throws Exception {
        String oldVersion = "2.9-0.4.1+rev1", revision = "2.9-0.4.1+rev10";
        Path old = writeUpdateJar(mods, oldVersion);
        String oldSha = Sha256.computeSha256(old);
        Path fixture = writeUpdateJar(Files.createDirectory(mods.resolve("fixture")), revision);
        byte[] bytes = Files.readAllBytes(fixture);
        String sha = Sha256.computeSha256(fixture);
        String fileName = fixture.getFileName().toString();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        server.setExecutor(executor);
        String downloadUrl = baseUrl(server) + "/releases/download/2.9%2Fv0.4.1%2Brev10/" + fileName.replace("+", "%2B");
        String manifest = ENTRY.replace("https://example.org/download", baseUrl(server) + "/ordinary-release")
            + ",\"stableRev\":" + manifestEntry(revision, downloadUrl, sha, bytes.length) + "}";
        GatedResponse check = new GatedResponse(server, "/manifest", manifest.getBytes(StandardCharsets.UTF_8));
        GatedResponse download = new GatedResponse(server, "/releases/download/2.9/v0.4.1+rev10/" + fileName, bytes);
        server.start();
        try {
            startAutomatic(mods, old, oldVersion, Collections.emptyMap());
            String manifestUrl = baseUrl(server) + "/manifest";
            UpdateManager.checkAsync(manifestUrl, true);
            assertTrue(check.started.await(5, TimeUnit.SECONDS));
            assertEquals(UpdateManager.State.CHECKING, UpdateManager.view().state());
            UpdateManager.checkAsync(manifestUrl, true);
            assertFalse(check.duplicate.await(200, TimeUnit.MILLISECONDS));
            check.release.countDown();
            UpdateManager.View available = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, available.state(), available.detail());
            assertEquals(revision, available.stable().version);
            UpdateManager.downloadAsync(available.stable());
            assertTrue(download.started.await(5, TimeUnit.SECONDS));
            assertEquals(UpdateManager.State.DOWNLOADING, UpdateManager.view().state());
            UpdateManager.downloadAsync(available.stable());
            UpdateManager.checkAsync(manifestUrl, true);
            assertFalse(download.duplicate.await(200, TimeUnit.MILLISECONDS));
            assertFalse(check.duplicate.await(200, TimeUnit.MILLISECONDS));
            download.release.countDown();
            UpdateManager.View ready = awaitUpdateWork();
            assertEquals(UpdateManager.State.READY_TO_APPLY, ready.state(), ready.detail());
            assertEquals(1, check.requests.get());
            assertEquals(1, download.requests.get());
            Path pending = mods.resolve(fileName + ".pending");
            assertTrue(UpdateFiles.verifyJar(pending, revision, sha));
            Path target = mods.resolve(fileName);
            Path sidecar = mods.resolve(PendingRecord.SIDECAR_NAME);
            startAutomatic(mods, old, oldVersion, Collections.emptyMap());
            assertEquals(UpdateManager.State.READY_TO_APPLY, UpdateManager.view().state());
            UpdateApplier.recordAttempt(sidecar, old, oldSha, pending, sha);
            UpdateApplier.recordAttempt(sidecar, old, oldSha, pending, sha);
            assertTrue(UpdateApplier.hasPreviousAttempt(sidecar));
            // The replacement helper may retain the old pathname on a filesystem that cannot rename it safely.
            assertTrue(UpdateApplier.applyNow(old, pending, target, sha, sidecar, 0L));
            assertFalse(Files.exists(sidecar));
            assertFalse(Files.exists(UpdateApplier.failurePath(sidecar)));
            assertTrue(UpdateFiles.verifyJar(target, revision, sha) || UpdateFiles.verifyJar(old, revision, sha));
            Path rollback = mods.resolve(old.getFileName() + "." + oldSha + ".rollback");
            assertTrue(UpdateFiles.verifyJar(rollback, oldVersion, oldSha));
        } finally {
            check.release.countDown();
            download.release.countDown();
            try { stopUpdateFixture(server); }
            finally {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test void retiredSessionCannotPublishAResponseIntoTheNewSession() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        GatedResponse stale = new GatedResponse(server, "/manifest", (ENTRY + "}").getBytes(StandardCharsets.UTF_8));
        server.start();
        Thread oldWorker = null;
        try {
            UpdateManager.initializeOnStartup(null, null, "2.9-0.4.0", Collections.emptyMap());
            oldWorker = UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            assertNotNull(oldWorker);
            assertTrue(stale.started.await(5, TimeUnit.SECONDS));
            assertEquals(UpdateManager.State.CHECKING, UpdateManager.view().state());
            UpdateManager.initializeOnStartup(null, null, "2.10-0.4.0", Collections.emptyMap());
            stale.release.countDown();
            oldWorker.join(5000L);
            assertFalse(oldWorker.isAlive());
            var fresh = UpdateManager.view();
            assertEquals("2.10-0.4.0", fresh.current());
            assertEquals(UpdateManager.State.IDLE, fresh.state());
            assertNull(fresh.stable());
        } finally {
            stale.release.countDown();
            server.stop(0);
            if (oldWorker != null) oldWorker.join(5000L);
            UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
        }
    }
    @Test void updateFailuresAllowRecheckAndKeepInstalledJarSafe(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", next = "2.9-0.4.2";
        Path old = writeUpdateJar(mods, current);
        byte[] original = Files.readAllBytes(old);
        Path fixture = writeUpdateJar(Files.createDirectory(mods.resolve("fixture")), next);
        String name = fixture.getFileName().toString();
        HttpServer server = serve("/" + name, new byte[]{1});
        try {
            startAutomatic(mods, old, current, Collections.emptyMap());
            String releaseUrl = baseUrl(server) + "/release";
            String manifest = manifestEntry(next, baseUrl(server) + "/" + name, Sha256.computeSha256(fixture), Files.size(fixture))
                .replace("\"requiredMods\":{}", "\"requiredMods\":{\"TConstruct\":{\"min\":\"1.14.123\"}},\"releaseUrl\":\"" + releaseUrl + "\"");
            serve(server, "/bad-manifest", "not-json".getBytes(StandardCharsets.UTF_8));
            serve(server, "/manifest", manifest.getBytes(StandardCharsets.UTF_8));
            UpdateManager.checkAsync(baseUrl(server) + "/bad-manifest", true);
            UpdateManager.View badCheck = awaitUpdateWork();
            assertEquals(UpdateManager.State.CHECK_FAILED, badCheck.state());
            assertTrue(badCheck.state().isError());
            assertTrue(badCheck.getEffectiveTargetVersion().isEmpty());
            UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            UpdateManager.View incompatible = awaitUpdateWork();
            assertEquals(UpdateManager.State.INCOMPATIBLE_UPDATE, incompatible.state(), incompatible.detail());
            assertFalse(incompatible.canDownload(incompatible.stable()));
            UpdateManager.downloadAsync(incompatible.stable());
            assertEquals(UpdateManager.State.INCOMPATIBLE_UPDATE, UpdateManager.view().state());
            assertFalse(Files.exists(mods.resolve(name + ".pending")));
            startAutomatic(mods, old, current, Collections.singletonMap("TConstruct", "1.14.123"));
            UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            UpdateManager.View badAvailable = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, badAvailable.state(), badAvailable.detail());
            UpdateManager.downloadAsync(badAvailable.stable());
            UpdateManager.View badDownload = awaitUpdateWork();
            assertEquals(UpdateManager.State.DOWNLOAD_FAILED, badDownload.state());
            assertTrue(badDownload.state().isError());
            assertSame(badAvailable.stable(), badDownload.active());
            assertEquals(next, badDownload.getEffectiveTargetVersion());
            assertEquals(releaseUrl, badDownload.getEffectiveReleaseUrl());
            assertFalse(Files.exists(mods.resolve(name + ".pending")));
            assertArrayEquals(original, Files.readAllBytes(old));

            server.removeContext("/" + name);
            serve(server, "/" + name, Files.readAllBytes(fixture));
            UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            UpdateManager.View available = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, available.state(), available.detail());
            assertNull(available.active());
            assertFalse(available.canDownload(badAvailable.stable()));
            assertTrue(available.canDownload(available.stable()));
            UpdateManager.downloadAsync(badAvailable.stable());
            assertEquals(available, UpdateManager.view());
            // Parsing equivalent metadata outside the checked result cannot bypass download eligibility.
            UpdateManager.downloadAsync(UpdateManifest.parse(manifest));
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, UpdateManager.view().state());
            UpdateManager.downloadAsync(available.stable());
            UpdateManager.View ready = awaitUpdateWork();
            assertEquals(UpdateManager.State.READY_TO_APPLY, ready.state(), ready.detail());
            Path pending = mods.resolve(name + ".pending");
            assertEquals(next, UpdateManager.view().pending());
            assertTrue(ready.canApply());
            assertFalse(ready.canCheck(true));
            assertFalse(ready.canDownload(ready.stable()));
            Files.write(pending, new byte[]{1});
            UpdateManager.applyAsync(available, false);
            assertEquals(ready, UpdateManager.view(), "A stale selection must not start an installation");
            UpdateManager.applyAsync(ready, false);
            // A simultaneous ordinary shutdown shares the click's task. The pending hash was
            // deliberately invalidated, so neither observer can launch an external process.
            Thread exit = new Thread(UpdateManager::onShutdown, "test-shutdown");
            exit.start();
            try {
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (UpdateManager.view().applying() && System.nanoTime() < deadline) {
                    UpdateManager.finishApplyOnClientThread();
                    Thread.sleep(5);
                }
                assertFalse(UpdateManager.view().applying());
            } finally {
                exit.join(5000);
                assertFalse(exit.isAlive(), "Shutdown observer must finish");
            }
            assertEquals(UpdateManager.State.RECOVERY_FAILED, UpdateManager.view().state());
            assertArrayEquals(original, Files.readAllBytes(old));
            assertFalse(Files.exists(UpdateApplier.failurePath(mods.resolve(PendingRecord.SIDECAR_NAME))));
        } finally {
            stopUpdateFixture(server);
        }
    }

    private static final class GatedResponse {
        final AtomicInteger requests = new AtomicInteger();
        final CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), duplicate = new CountDownLatch(1);

        GatedResponse(HttpServer server, String path, byte[] bytes) {
            server.createContext(path, exchange -> {
                if (requests.incrementAndGet() > 1) duplicate.countDown();
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("Test response gate timed out");
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (java.io.OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally { exchange.close(); }
            });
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
        serve(server, path, bytes);
        server.start();
        return server;
    }

    private static void serve(HttpServer server, String path, byte[] bytes) {
        server.createContext(path, exchange -> {
            exchange.sendResponseHeaders(200, bytes.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
        });
    }

    private static String baseUrl(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String manifestEntry(String version, String url, String sha, long size) {
        return "{\"version\":\"" + version + "\",\"downloadUrl\":\"" + url + "\",\"fileName\":\""
            + VersionRules.parse(version).jarFileName() + "\",\"sha256\":\"" + sha + "\",\"size\":" + size
            + ",\"requiredMods\":{}}";
    }

    private static UpdateManager.View awaitUpdateWork() throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        UpdateManager.View view = UpdateManager.view();
        while (view.state() == UpdateManager.State.CHECKING || view.state() == UpdateManager.State.DOWNLOADING) {
            if (System.nanoTime() >= deadline) fail("Update worker did not finish: " + view.state());
            Thread.sleep(5);
            view = UpdateManager.view();
        }
        return view;
    }

    private static void stopUpdateFixture(HttpServer server) throws InterruptedException {
        server.stop(0);
        // Closing the network fixture unblocks failed requests. Wait for terminal publication
        // before resetting the shared client state, including when a preceding assertion fails.
        awaitUpdateWork();
        UpdateManager.initializeOnStartup(null, null, "", Collections.emptyMap());
    }

    @Test void dependencyBoundsAreInclusive() throws IOException {
        UpdateManifest release = UpdateManifest.parse(ENTRY + ",\"requiredMods\":{\"TConstruct\":{\"min\":\"1.14.123\",\"max\":\"1.14.123.0\"}}}");
        assertNull(release.checkCompatibility(Collections.singletonMap("tconstruct", "1.14.123-GTNH")));
        assertNotNull(release.checkCompatibility(Collections.singletonMap("TConstruct", "1.14.122")));
        assertNotNull(release.checkCompatibility(Collections.singletonMap("TConstruct", "1.14.124")));
        assertThrows(IOException.class, () -> UpdateManifest.parse(ENTRY + ",\"requiredMods\":{\"x\":{\"min\":\"1.10\",\"max\":\"1.9\"}}}"));
        assertThrows(IOException.class, () -> UpdateManifest.parse(ENTRY + ",\"requiredMods\":{\"X\":{},\"x\":{}}}"));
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
