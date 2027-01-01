package gtnhclienttweaks.update;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.ModVersion;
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
import java.net.URI;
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
    private static final String SNAPSHOT = "2.9-snapshot-UTC8-202701011113";
    private static final String ENTRY = manifestEntry("2.9-0.4.1", "https://example.org/download",
        String.join("", Collections.nCopies(64, "a")), 123);

    private static String feed(String stable) {
        return "{\"stable\":" + stable + ",\"history\":{}}";
    }

    private static String feed(String stable, String preview) {
        return "{\"stable\":" + stable + ",\"prerelease\":" + preview + ",\"history\":{}}";
    }

    private static UpdateManifest stable(String entry) throws IOException {
        return UpdateManifest.offers(feed(entry), "2.9-0.4.0", null).stable();
    }

    @Test void onlyTheNewFeedOnTheExactTrackIsAccepted() throws IOException {
        for (String suffix : Arrays.asList("", "-pre1", "-beta1", "-rc1", "+rev1", "+stage1"))
            assertEquals(VersionRules.MANIFEST_BASE_URL + "2.9/manifest.json",
                VersionRules.manifestUrlForVersion("2.9-0.4.2" + suffix));
        assertEquals(VersionRules.MANIFEST_BASE_URL + "2.9.3/manifest.json", VersionRules.manifestUrlForVersion("2.9.3-0.4.2"));
        assertNull(VersionRules.manifestUrlForVersion("0.4.2"));
        assertEquals("2.9-0.4.1", stable(ENTRY).version);
        for (String invalid : Arrays.asList(ENTRY, feed(ENTRY.replace("2.9-", "2.9.3-")),
                feed(ENTRY.replace("0.4.1", "0.4.2-beta1")), feed(ENTRY).replace("history", "legacy"),
                feed(ENTRY).replace("1.7.10", "1.12.2"), feed(ENTRY).replace("https://", "http://"))) {
            assertThrows(IOException.class, () -> UpdateManifest.offers(invalid, "2.9-0.4.0", null), invalid);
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
        for (String excluded : new String[]{"2.9-0.4.1+stage1", "2.9-0.4.1+dev2_UTC8_20261229_2230_abcdeff",
                SNAPSHOT}) {
            VersionRules.Parsed parsed = VersionRules.parse(excluded);
            assertNotNull(parsed, excluded);
            assertFalse(parsed.isTrackedRelease(), excluded);
            String entry = ENTRY.replace("2.9-0.4.1", excluded);
            assertThrows(IOException.class, () -> stable(entry));
            assertThrows(IOException.class, () -> UpdateManifest.offers(feed(ENTRY, entry), "2.9-0.4.0", null));
        }
        assertTrue(VersionRules.parse("2.9-2147483647.0.0-rc2147483647").isPrerelease());
        assertTrue(VersionRules.parse("2.9-0.4.1").isStable());
        assertTrue(VersionRules.parse("2.9-0.4.1-beta1+dev2_UTC8_20261229_2230_abcdeff").isDevelopment());
    }

    @Test void versionTagsSeparateTheReleasePhaseWithoutChangingTheProductVersion() {
        String[] labels = {"pre1", "beta2", "beta2+stage1", "rc1", "stable", "stable+stage1", "stable+rev1"};
        String[] suffixes = {"-pre1", "-beta2", "-beta2+stage1", "-rc1", "", "+stage1", "+rev1"};
        for (int i = 0; i < labels.length; i++) {
            String tag = "2.9/v0.4.1/" + labels[i];
            VersionRules.Parsed version = VersionRules.parseTag(tag);
            assertEquals("2.9-0.4.1" + suffixes[i], version.value());
            assertEquals(tag, version.tag());
            assertEquals((version.isStage() ? "2.9/" : "") + "v0.4.1" + suffixes[i], version.displayVersion());
        }
        for (String tag : Arrays.asList("2.9/v0.4.1", "2.9/v0.4.1-beta2", "2.9/0.4.1/beta2",
                "2.9/v0.4.1/stable-beta2", "2.9/v0.4.1/beta2/stage1", "2.9/v0.4.1/dev1"))
            assertNull(VersionRules.parseTag(tag), tag);
    }

    @Test void generatesOnlyCanonicalIdentities() {
        VersionRules.Parsed revision = VersionRules.parseTag("2.9.3/v0.4.1/stable+rev10");
        assertEquals("2.9.3-0.4.1+rev10", revision.value());
        assertEquals("v0.4.1+rev10", revision.displayVersion());
        assertEquals("2.9.3/v0.4.1/stable+rev10", revision.tag());
        assertTrue(revision.isStable());
        assertTrue(revision.isRevision());
        assertTrue(VersionRules.isNewerOnSameTrack(revision.value(), "2.9.3-0.4.1"));
        assertTrue(VersionRules.isNewerOnSameTrack("2.9.3-0.4.2-pre1", revision.value()));
        assertTrue(VersionRules.isNewerOnSameTrack(revision.value(), "2.9.3-0.4.1+rev2"));
        VersionRules.Parsed stage = VersionRules.parseTag("2.9.3/v0.4.1/stable+rev10+stage10");
        assertEquals("2.9.3/v0.4.1+rev10+stage10", stage.displayVersion());
        assertTrue(stage.isStage());
        VersionRules.Parsed dev = VersionRules.developmentVersion(revision, "config-editor", 0,
            "2026-12-29T06:30:12-08:00", "a1b2c3d", true);
        assertEquals("2.9.3-0.4.1+rev10+dev0_config-editor_UTC8_20261229_2230_a1b2c3d_dirty", dev.value());
        assertTrue(dev.isDevelopment());
        assertTrue(dev.isDev());
        assertFalse(dev.isStage());
        assertNull(dev.tag());
        assertEquals(revision.value(), dev.publicBase());
        assertEquals(0, dev.compareProductVersion(stage));
        assertTrue(dev.compareProductVersion(revision) > 0);
        assertEquals("2.9.3/v0.4.1+rev10+dev0", ModVersion.displayVersion(dev.value()));
        assertEquals("2026/12/29 22:30 (UTC+8) · a1b2c3d · config-editor · §6Dirty", ModVersion.header(dev.value(), null).detail());
        assertNull(VersionRules.parse("v2.9-0.4.1"));
        assertNull(VersionRules.parse("0.4.1"));
        assertNull(VersionRules.parseTag("2.9-0.4.1"));
        for (String invalid : Arrays.asList("+fix1", "+revision1", "-preview1", "-beta01", "-beta1+rev1",
                "+rev0", "+rev01", "+rev1+rev2", "+stage0",
                "-dev1_UTC8_20261229_2230_a1b2c3d", "+snapshot1_UTC8_20261229_2230_a1b2c3d",
                "-snapshot1_UTC8_20261229_2230_a1b2c3d", "+dev2.abcdeff", "+dev1.UTC8.202612292230.a1b2c3d", "+dev1", "+dev1_abcdef0",
                "+dev01_UTC8_20261229_2230_a1b2c3d", "+dev1_UTC8_20260229_2230_a1b2c3d",
                "+dev1_UTC8_20261229_2400_a1b2c3d", "+dev1_UTC8_20261229_2230_a1b2c3d.dirty",
                "+dev1_UTC8_20261229_2230_abc123", "+dev1_UTC8_20261229_2230_a1b2c3d_dirty_dirty"))
            assertNull(VersionRules.parse("2.9-0.4.1" + invalid), invalid);
    }

    @Test void snapshotUsesTheMinuteInItsTagAndDoesNotOrderProductVersions() {
        for (String stamp : Arrays.asList("UTC8-202402290000", "UTC8-202612312359", "UTC8-202701011113")) {
            String tag = "2.9/snapshot/" + stamp;
            VersionRules.Parsed version = VersionRules.parseTag(tag);
            assertNotNull(version, tag);
            assertEquals("2.9-snapshot-" + stamp, version.value());
            assertTrue(version.isSnapshot());
            assertFalse(version.isTrackedRelease());
            assertEquals(tag, version.tag());
            assertEquals("snapshot-" + stamp, ModVersion.displayVersion(version.value()));
            assertEquals("GTNH-ClientTweaks-2.9-snapshot-" + stamp + ".jar", version.jarFileName());
            assertEquals(version.value(), VersionRules.parseInstalledJarName(version.jarFileName()).value());
            assertFalse(SourceInfo.isNewerModVersion(version.value(), "2.9-0.4.2"));
            assertFalse(SourceInfo.isNewerModVersion("2.9-0.4.2", version.value()));
            assertNull(VersionRules.parseReleaseJarName(version.jarFileName()));
        }
        for (String bad : Arrays.asList("20261231", "20261231.2", "202701011113", "UTC8-202701011113.2",
                "UTC8-202602291113", "UTC8-202613011113", "UTC8-202701012400", "UTC8-202701011160",
                "UTC8-20270101113", "UTC8-20270101111300", "UTC8-20270101-1113",
                "UTC9-202701011113", "utc8-202701011113", "UTC+8-202701011113")) {
            assertNull(VersionRules.parse("2.9-snapshot-" + bad), bad);
            assertNull(VersionRules.parseTag("2.9/snapshot/" + bad), bad);
        }
        assertNull(VersionRules.parseTag("2.9/snapshot-UTC8-202701011113"));
        assertNull(VersionRules.parseTag("2.9/snapshot/UTC8/202701011113"));
        assertNull(VersionRules.parseTag("2.9/vsnapshot-UTC8-202701011113"));
        assertNull(VersionRules.parseTag("2.9/0.4.2"));
    }

    @Test void headersKeepTheSnapshotBaseSeparateFromTheTimestampAndDevDetails() {
        String beta = "2.9-0.4.2-beta1";
        String dev = beta + "+dev3_UTC8_20261231_2056_ac10f3c";
        assertEquals(new ModVersion.Header("2.9/snapshot", "Based on v0.4.2-beta1 · 2027/01/01 11:13 (UTC+8)"),
            ModVersion.header(SNAPSHOT, beta));
        assertEquals(new ModVersion.Header("2.9/snapshot", "2027/01/01 11:13 (UTC+8)"),
            ModVersion.header(SNAPSHOT, null));
        assertEquals("v0.4.2-beta1", ModVersion.displayVersion(beta));
        assertEquals("2.9/v0.4.2-beta1+dev3", ModVersion.displayVersion(dev));
        assertEquals(new ModVersion.Header("2.9/v0.4.2-beta1+dev3", "2026/12/31 20:56 (UTC+8) · ac10f3c"),
            ModVersion.header(dev, null));
        for (String version : Arrays.asList(beta, beta + "+stage1", "2.9-0.4.2", "2.9-0.4.2+rev1"))
            assertEquals(new ModVersion.Header(ModVersion.displayVersion(version), ""), ModVersion.header(version, version));
        assertTrue(VersionRules.isNewerOnSameTrack(dev, beta));
        assertFalse(VersionRules.isNewerOnSameTrack(dev.replace("dev3", "dev4"), dev));
        assertTrue(VersionRules.isNewerOnSameTrack("2.9-0.4.2-beta2", dev));
        assertFalse(VersionRules.isPrerelease(dev));
        assertFalse(VersionRules.parse(dev).isStable());
    }

    @Test void archiveWarningsOnlyCompareCanonicalVersionsOnOurTrack() {
        assertTrue(SourceInfo.isNewerModVersion("2.9-0.4.2", "2.9-0.4.1"));
        for (String other : Arrays.asList("0.4.2", "2.10-0.4.2", "3.0-broken", "2.9-2147483648.0.0"))
            assertFalse(SourceInfo.isNewerModVersion(other, "2.9-0.4.1"));
    }

    @Test void cumulativeReleaseUsesTheSameSingleStableTarget() throws IOException {
        String revision = "2.9-0.4.1+rev10";
        String entry = ENTRY.replace("2.9-0.4.1", revision);
        assertEquals(revision, stable(entry).version);
        for (String invalid : Arrays.asList(entry.replace("2.9-0.4.1", "2.8-0.4.1"),
                entry.replace("+rev10", "-rc10"), entry.replace(revision + ".jar", "2.9-0.4.1.jar"),
                entry.replace("https://", "file://"), entry.replace("123", "1.5"), entry.replace("123", "20971521"),
                entry.replace("https://example.org/download", "https:///missing-host")))
            assertThrows(IOException.class, () -> stable(invalid), invalid);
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
            assertEquals(true, pendingName.invoke(null, "GTNH-ClientTweaks-2.9-0.4.1+rev1.jar.ct-update"));
            assertEquals(false, pendingName.invoke(null, "GTNH-ClientTweaks-2.9-0.4.1+stage1.jar.ct-update"));
            Method matchesSha = helper.getDeclaredMethod("matchesSha256", Path.class, String.class);
            matchesSha.setAccessible(true);
            Path helperClass = dir.resolve("gtnhclienttweaks/update/UpdateApplier.class");
            assertEquals(true, matchesSha.invoke(null, helperClass, Sha256.computeSha256(helperClass)));
            assertEquals(false, matchesSha.invoke(null, helperClass, String.join("", Collections.nCopies(64, "0"))));
            String version = "2.9-0.4.2", sha = String.join("", Collections.nCopies(64, "a"));
            Path sidecar = records.resolve(PendingRecord.SIDECAR_NAME), proof = records.resolve("proof");
            Path pending = records.resolve(VersionRules.parse(version).jarFileName() + PendingRecord.SUFFIX);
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
            Path pending = Files.move(fixture, fixture.resolveSibling(fixture.getFileName() + PendingRecord.SUFFIX));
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
            Path pending = Files.move(writeUpdateJar(mods, next), target.resolveSibling(target.getFileName() + PendingRecord.SUFFIX));
            String oldSha = Sha256.computeSha256(old), sha = Sha256.computeSha256(pending);
            byte[] invalid = defect.equals("mismatch") ? pendingRecord("2.9-0.4.3", sha)
                : defect.equals("sha") ? pendingRecord(next, String.join("", Collections.nCopies(64, "0")))
                : defect.equals("malformed") ? "version=\\uZZZZ".getBytes(StandardCharsets.UTF_8)
                : new byte[2 * 1024 * 1024 + 1];
            Path sidecar = Files.write(mods.resolve(PendingRecord.SIDECAR_NAME), invalid);
            try {
                // A record referring to another valid file may be retired as stale if that file
                // is absent. Keep its payload present but unverified to exercise the mismatch.
                if (defect.equals("mismatch")) Files.write(mods.resolve(VersionRules.parse("2.9-0.4.3").jarFileName() + PendingRecord.SUFFIX), new byte[]{1});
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
                assertTrue(UpdateFiles.verifyJar(mods.resolve(old.getFileName() + "." + oldSha + UpdateApplier.ROLLBACK_SUFFIX), current, oldSha), defect);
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
        Path pending = Files.move(target, target.resolveSibling(target.getFileName() + PendingRecord.SUFFIX));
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
        Path pending = Files.move(target, target.resolveSibling(target.getFileName() + PendingRecord.SUFFIX));
        byte[] payload = Files.readAllBytes(pending), original = Files.readAllBytes(old);
        String release = "https://example.org/release";
        byte[] record = pendingRecord(next, Sha256.computeSha256(pending));
        Path sidecar = Files.write(mods.resolve(PendingRecord.SIDECAR_NAME), record);
        HttpServer server = serve("/manifest", feed(ENTRY.replace(current, next)).getBytes(StandardCharsets.UTF_8));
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
            .replace("\"requiredMods\":{}", "\"requiredMods\":{\"TConstruct\":{}}");
        String doc = feed(ENTRY, preview);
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
        UpdateManifest target = stable(ENTRY);
        UpdateManager.View exiting = new UpdateManager.View(UpdateManager.State.EXITING, target, target,
            target, null, "2.9-0.4.0", "2.9-0.4.0", "", target.version, target.releaseUrl, true, true, false, 0, 0);
        assertFalse(exiting.canCheck(true));
        assertFalse(exiting.canCheck(false));
        assertFalse(exiting.canOfferPreview());
        assertFalse(exiting.canDownload(target));
        assertFalse(exiting.canApply());
    }

    private static byte[] pendingRecord(String version, String sha) {
        return ("version=" + version + "\nsha256=" + sha + "\nrequiredMods={}\nreleaseUrl=https://example.org/release\n")
            .getBytes(StandardCharsets.UTF_8);
    }

    @Test void notesExcludeUnrelatedPreviewsAndShowIntermediateReleasesInOrder() throws IOException {
        String json = feed(ENTRY).replace("\"history\":{}", "\"history\":{"
            + "\"2.9-0.4.0\":\"stable\",\"2.9-0.4.1-rc1\":\"preview\",\"2.9-0.4.0+rev1\":\"fix\"}");
        UpdateManifest release = UpdateManifest.offers(json, "2.9-0.3.0", null).stable();
        assertEquals(Arrays.asList("2.9-0.4.1", "2.9-0.4.0+rev1", "2.9-0.4.0"),
            new ArrayList<>(release.notesSince("2.9-0.3.0").keySet()));
        assertThrows(IOException.class, () -> UpdateManifest.offers(json.replace("2.9-0.4.0", "2.8-0.4.0"), "2.9-0.3.0", null));
    }

    @Test void onlyNewerPreviewsOnTheSameTrackAreOffered() throws IOException {
        String version = "2.9-0.4.2-rc1";
        String preview = feed(ENTRY, ENTRY.replace("2.9-0.4.1", version));
        assertEquals(version, UpdateManifest.offers(preview, "2.9-0.4.2-beta1", null).preview().version);
        assertNull(UpdateManifest.offers(preview, version, null).preview());
        UpdateManifest offered = UpdateManifest.offers(preview, "2.9-0.4.0", null).preview();
        assertEquals(Arrays.asList(version, "2.9-0.4.1"), new ArrayList<>(offered.notesSince("2.9-0.4.0").keySet()));
        for (String invalid : Arrays.asList(preview.replace("2.9-0.4.2", "2.10-0.4.2"),
                preview.replace(version + ".jar", "2.9-0.4.2.jar"), preview.replace(version, "2.9-0.4.1-rc1")))
            assertThrows(IOException.class, () -> UpdateManifest.offers(invalid, "2.9-0.4.1", null));
        String first = "{\"history\":{},\"prerelease\":" + ENTRY.replace("2.9-0.4.1", version) + "}";
        assertEquals(version, UpdateManifest.offers(first, "2.9-0.4.1", null).preview().version);
    }

    @Test void currentPreviewOnFirstReleaseIsUpToDate() throws Exception {
        String version = "2.9-0.4.2-beta1";
        String feed = "{\"history\":{},\"prerelease\":" + ENTRY.replace("2.9-0.4.1", version) + "}";
        HttpServer server = serve("/manifest", feed.getBytes(StandardCharsets.UTF_8));
        try {
            UpdateManager.initializeOnStartup(null, null, version, Collections.emptyMap());
            UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            var view = awaitUpdateWork();
            assertEquals(UpdateManager.State.UP_TO_DATE, view.state(), view.detail());
            assertNull(view.preview());
            assertNull(view.stable());
        } finally {
            stopUpdateFixture(server);
        }
    }

    @Test void prereleaseUsersReturnToStableBeforeStartingANewCycle() throws Exception {
        String stable = ENTRY.replace("0.4.1", "0.4.2"), next = ENTRY.replace("0.4.1", "0.4.3-pre1");
        String doc = feed(stable, next);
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

    @Test void retentionOnlyCountsOurVerifiedBackups(@TempDir Path mods) throws IOException {
        Path[] backups = new Path[4];
        for (int i = 0; i < backups.length; i++) {
            Path jar = writeUpdateJar(mods, "2.9-0.4." + (i + 1));
            String base = jar.getFileName() + "." + Sha256.computeSha256(jar);
            backups[i] = Files.move(jar, mods.resolve(base + UpdateApplier.ROLLBACK_SUFFIX));
            Files.setLastModifiedTime(backups[i], java.nio.file.attribute.FileTime.fromMillis(10000 + i * 5000L));
        }
        Path other = Files.copy(backups[0], mods.resolve(backups[0].getFileName().toString()
            .replace(UpdateApplier.ROLLBACK_SUFFIX, ".ct-rollback")));
        Files.setLastModifiedTime(other, java.nio.file.attribute.FileTime.fromMillis(5000));
        Path old = writeUpdateJar(mods, "2.9-0.4.0");
        byte[] original = Files.readAllBytes(old);
        Path legacyRollback = Files.copy(old, mods.resolve(old.getFileName() + "." + Sha256.computeSha256(old) + ".rollback"));
        Path legacyCopy = Files.move(old, mods.resolve(old.getFileName() + ".old"));
        Files.setLastModifiedTime(legacyRollback, java.nio.file.attribute.FileTime.fromMillis(1000));
        Files.setLastModifiedTime(legacyCopy, java.nio.file.attribute.FileTime.fromMillis(1000));
        UpdateFiles.pruneRollbacks(mods, "2.9-0.4.5");
        assertArrayEquals(original, Files.readAllBytes(legacyRollback));
        assertArrayEquals(original, Files.readAllBytes(legacyCopy));
        assertTrue(Files.exists(other));
        assertFalse(Files.exists(backups[0]));
        for (int i = 1; i < backups.length; i++) assertTrue(Files.exists(backups[i]));
    }

    @Test void directUpdateLeavesEarlierRecordsAndPayloadsUntouched(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", ordinary = "2.9-0.4.2", revision = "2.9-0.4.2+rev2";
        Path original = writeUpdateJar(mods, current);
        Path releases = Files.createDirectory(mods.resolve("fixtures"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        try {
            String root = feed(serveJar(server, releases, ordinary));
            String manifest = feed(serveJar(server, releases, revision));
            serve(server, "/manifest", manifest.getBytes(StandardCharsets.UTF_8));
            String name = VersionRules.parse(revision).jarFileName();
            Path previous = Files.copy(releases.resolve(name), mods.resolve(name + ".pending"));
            String sha = Sha256.computeSha256(previous);
            Path oldRecord = mods.resolve(".gtnh-clienttweaks-pending.properties");
            byte[] bytes = ("version=" + revision + "\nfileName=" + name + "\nsha256=" + sha + "\nrequiredMods={}\n")
                .getBytes(StandardCharsets.UTF_8);
            Files.write(oldRecord, bytes);
            Path oldAttempt = Files.write(UpdateApplier.failurePath(oldRecord), new byte[]{1});
            Path recovery = Files.createTempDirectory(mods, "gtnh-update-recovery-");
            Path guide = Files.write(recovery.resolve("RECOVERY.txt"), new byte[]{3});
            Path held = Files.copy(previous, recovery.resolve("incoming.held"));
            Path other = Files.write(mods.resolve(".gtnh-clienttweaks-update.properties"), bytes);
            Path otherAttempt = Files.write(UpdateApplier.failurePath(other), new byte[]{2});
            startAutomatic(mods, original, current, Collections.emptyMap());
            assertEquals(UpdateManager.State.IDLE, UpdateManager.view().state());
            assertFalse(UpdateApplier.applyNow(original, previous, mods.resolve(name), sha, oldRecord, 0L));
            UpdateManager.checkAsync(baseUrl(server) + "/manifest", true);
            UpdateManager.View offer = awaitUpdateWork();
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, offer.state(), offer.detail());
            assertEquals(revision, offer.stable().version);
            UpdateManager.downloadAsync(offer.stable());
            assertEquals(UpdateManager.State.READY_TO_APPLY, awaitUpdateWork().state());
            Path latest = applyStaged(original, offer.stable());
            assertTrue(UpdateFiles.verifyJar(previous, revision, sha));
            assertArrayEquals(bytes, Files.readAllBytes(oldRecord));
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(oldAttempt));
            assertArrayEquals(new byte[]{3}, Files.readAllBytes(guide));
            assertEquals(sha, Sha256.computeSha256(held));
            assertArrayEquals(bytes, Files.readAllBytes(other));
            assertArrayEquals(new byte[]{2}, Files.readAllBytes(otherAttempt));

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

    @Test void unknownRecordOrLoosePayloadCannotBeAdoptedByRedownload(@TempDir Path mods) throws Exception {
        String current = "2.9-0.4.1", next = "2.9-0.4.2";
        Path old = writeUpdateJar(mods, current);
        Path releases = Files.createDirectory(mods.resolve("fixtures"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        try {
            String document = feed(serveJar(server, releases, next));
            UpdateManifest offer = UpdateManifest.offers(document, current, URI.create(baseUrl(server))).stable();
            UpdateInstallation installation = new UpdateInstallation(mods, old, current, Collections.emptyMap(), true);
            Path sidecar = mods.resolve(PendingRecord.SIDECAR_NAME);
            Path loose = Files.copy(releases.resolve(offer.fileName), mods.resolve(offer.fileName + PendingRecord.SUFFIX));
            assertThrows(IOException.class, () -> installation.download(offer, (n, total) -> {}));
            assertFalse(Files.exists(sidecar));
            assertTrue(UpdateFiles.verifyJar(loose, next, offer.sha256));
            byte[] unknown = "other=unowned\n".getBytes(StandardCharsets.UTF_8);
            Files.write(sidecar, unknown);
            assertThrows(IOException.class, () -> installation.download(offer, (n, total) -> {}));
            assertArrayEquals(unknown, Files.readAllBytes(sidecar));
            assertTrue(UpdateFiles.verifyJar(loose, next, offer.sha256));
        } finally {
            server.stop(0);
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
        Path pending = current.resolveSibling(update.fileName + PendingRecord.SUFFIX);
        Path sidecar = current.resolveSibling(PendingRecord.SIDECAR_NAME);
        UpdateApplier.recordAttempt(sidecar, current, Sha256.computeSha256(current), pending, update.sha256);
        assertTrue(UpdateApplier.applyNow(current, pending, target, update.sha256, sidecar, 0L));
        assertFalse(Files.exists(sidecar));
        Path installed = Files.exists(target) ? target : current;
        assertTrue(UpdateFiles.verifyJar(installed, update.version, update.sha256));
        return installed;
    }

    @Test void devAndSnapshotsWithoutAValidBaselineLeaveTheUpdaterIdle(@TempDir Path mods) throws Exception {
        Path untouched = Files.write(mods.resolve(PendingRecord.SIDECAR_NAME), new byte[]{1});
        for (String base : Arrays.asList(null, "2.10-0.4.2", "2.9-snapshot-UTC8-202612301220", "2.9-0.4.1+stage1", "dev")) {
            String version = "dev".equals(base) ? "2.9-0.4.1+dev3_UTC8_20261229_2230_a1b2c3d" : SNAPSHOT;
            Path jar = writeUpdateJar(mods, version, base);
            UpdateManager.initializeOnStartup(mods, jar, version, Collections.emptyMap());
            assertNull(UpdateManager.checkAsync("http://127.0.0.1/", false));
            assertNull(UpdateManager.checkAsync("http://127.0.0.1/", true));
            assertEquals(UpdateManager.State.IDLE, UpdateManager.view().state());
            assertFalse(UpdateManager.view().canReplace());
            assertEquals(UpdateManager.Badge.NONE, UpdateManager.badge());
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(untouched));
        }
    }

    @Test void snapshotCanOnlyMoveToANewerRegularRelease(@TempDir Path mods) throws Exception {
        String base = "2.9-0.4.2-beta1";
        Path current = writeUpdateJar(mods, SNAPSHOT, base);
        Path fixtures = Files.createDirectory(mods.resolve("fixtures"));
        HttpServer server = serve("/old", feed(ENTRY, ENTRY.replace("2.9-0.4.1", base)).getBytes(StandardCharsets.UTF_8));
        try {
            String beta = "2.9-0.4.2-beta2", stable = "2.9-0.4.2";
            serve(server, "/beta", feed(ENTRY, serveJar(server, fixtures, beta)).getBytes(StandardCharsets.UTF_8));
            serve(server, "/stable", feed(serveJar(server, fixtures, stable)).getBytes(StandardCharsets.UTF_8));
            startAutomatic(mods, current, SNAPSHOT, Collections.emptyMap());
            assertEquals(SNAPSHOT, UpdateManager.view().current());
            assertEquals(base, UpdateManager.view().updateBase());
            assertNotNull(UpdateManager.checkAsync(baseUrl(server) + "/old", false));
            UpdateManager.View view = awaitUpdateWork();
            assertEquals(UpdateManager.State.UP_TO_DATE, view.state(), view.detail());
            assertEquals("", view.getEffectiveTargetVersion());
            assertEquals(UpdateManifest.RELEASES_URL, view.getEffectiveReleaseUrl());
            assertNull(view.preview());
            UpdateManager.checkAsync(baseUrl(server) + "/stable", true);
            view = awaitUpdateWork();
            assertEquals(stable, view.getEffectiveTargetVersion());
            assertTrue(view.canDownload(view.stable()));
            UpdateManager.checkAsync(baseUrl(server) + "/beta", true);
            view = awaitUpdateWork();
            assertTrue(view.hasTrackedPrereleaseUpdate(), view.detail());
            assertEquals(beta, view.getEffectiveTargetVersion());
            assertTrue(view.canDownload(view.preview()));
            UpdateManager.downloadAsync(view.preview());
            assertEquals(UpdateManager.State.READY_TO_APPLY, awaitUpdateWork().state());
            startAutomatic(mods, current, SNAPSHOT, Collections.emptyMap());
            assertTrue(UpdateManager.view().canApply());
            applyStaged(current, view.preview());
        } finally {
            stopUpdateFixture(server);
        }
    }

    @Test void installerRechecksTheSnapshotBaseline(@TempDir Path mods) throws IOException {
        String base = "2.9-0.4.2-beta1";
        Path old = writeUpdateJar(mods, SNAPSHOT, base);
        for (String next : Arrays.asList("2.9-0.4.1", base, "2.9-snapshot-UTC8-202701011114", "2.10-0.4.2")) {
            Path jar = writeUpdateJar(mods, next);
            Path pending = Files.move(jar, jar.resolveSibling(jar.getFileName() + PendingRecord.SUFFIX));
            assertFalse(UpdateApplier.applyNow(old, pending, jar, Sha256.computeSha256(pending), null, 0L));
            assertTrue(Files.exists(old));
            assertTrue(Files.exists(pending));
        }
    }

    @Test void stageCheckLeavesPendingUpdateAndShowsOnlyStableInformation(@TempDir Path mods) throws Exception {
        Path untouched = Files.write(mods.resolve("GTNH-ClientTweaks-2.9-0.4.1+rev1.jar.ct-update"), new byte[]{1});
        String internal = "2.9-0.4.1+stage1";
        HttpServer server = serve("/unexpected-download", new byte[]{1});
        try {
            String entry = ENTRY.replace("https://example.org/download", baseUrl(server) + "/unexpected-download");
            String json = feed(entry, entry.replace("2.9-0.4.1", "2.9-0.4.2-rc1"));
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
        String downloadUrl = baseUrl(server) + "/releases/download/2.9%2Fv0.4.1%2Fstable%2Brev10/" + fileName.replace("+", "%2B");
        String manifest = feed(manifestEntry(revision, downloadUrl, sha, bytes.length));
        GatedResponse check = new GatedResponse(server, "/manifest", manifest.getBytes(StandardCharsets.UTF_8));
        GatedResponse download = new GatedResponse(server, "/releases/download/2.9/v0.4.1/stable+rev10/" + fileName, bytes);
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
            Path pending = mods.resolve(fileName + PendingRecord.SUFFIX);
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
            Path rollback = mods.resolve(old.getFileName() + "." + oldSha + UpdateApplier.ROLLBACK_SUFFIX);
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
        GatedResponse stale = new GatedResponse(server, "/manifest", feed(ENTRY).getBytes(StandardCharsets.UTF_8));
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
            String releaseUrl = "https://example.org/release";
            String manifest = feed(manifestEntry(next, baseUrl(server) + "/" + name, Sha256.computeSha256(fixture), Files.size(fixture))
                .replace("\"requiredMods\":{}", "\"requiredMods\":{\"TConstruct\":{\"min\":\"1.14.123\"}}"));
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
            assertFalse(Files.exists(mods.resolve(name + PendingRecord.SUFFIX)));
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
            assertFalse(Files.exists(mods.resolve(name + PendingRecord.SUFFIX)));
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
            UpdateManager.downloadAsync(UpdateManifest.offers(manifest, current, URI.create(baseUrl(server))).stable());
            assertEquals(UpdateManager.State.UPDATE_AVAILABLE, UpdateManager.view().state());
            UpdateManager.downloadAsync(available.stable());
            UpdateManager.View ready = awaitUpdateWork();
            assertEquals(UpdateManager.State.READY_TO_APPLY, ready.state(), ready.detail());
            Path pending = mods.resolve(name + PendingRecord.SUFFIX);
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
        return writeUpdateJar(folder, version, null);
    }

    private static Path writeUpdateJar(Path folder, String version, String base) throws IOException {
        Path file = folder.resolve(VersionRules.parse(version).jarFileName());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            if (base != null) {
                out.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
                out.write(("Manifest-Version: 1.0\r\nGTNH-Update-Base: " + base + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            }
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
            + ",\"mcVersion\":\"1.7.10\",\"gtnhRange\":\"2.9.0–2.9.3\",\"summary\":\"Notes\""
            + ",\"releaseUrl\":\"https://example.org/release\",\"requiredMods\":{}}";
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
        UpdateManifest release = stable(ENTRY.replace("\"requiredMods\":{}", "\"requiredMods\":{\"TConstruct\":{\"min\":\"1.14.123\",\"max\":\"1.14.123.0\"}}"));
        assertNull(release.checkCompatibility(Collections.singletonMap("tconstruct", "1.14.123-GTNH")));
        assertNotNull(release.checkCompatibility(Collections.singletonMap("TConstruct", "1.14.122")));
        assertNotNull(release.checkCompatibility(Collections.singletonMap("TConstruct", "1.14.124")));
        assertThrows(IOException.class, () -> stable(ENTRY.replace("\"requiredMods\":{}", "\"requiredMods\":{\"x\":{\"min\":\"1.10\",\"max\":\"1.9\"}}")));
        assertThrows(IOException.class, () -> stable(ENTRY.replace("\"requiredMods\":{}", "\"requiredMods\":{\"X\":{},\"x\":{}}")));
        assertThrows(IOException.class, () -> stable(ENTRY.replace("\"requiredMods\":{}", "\"requiredMods\":{\"x\":{\"max\":42}}")));
    }

    @Test void releaseJarNamesRejectUnsafeNamesAndMismatchedVersions() {
        String version = "2.9-0.4.1";
        assertEquals("GTNH-ClientTweaks-2.9-0.4.1.jar", VersionRules.parse(version).jarFileName());
        assertTrue(VersionRules.matchesReleaseJarName(version, "GTNH-ClientTweaks-2.9-0.4.1.jar"));
        assertFalse(VersionRules.matchesReleaseJarName(version, "GTNH-ClientTweaks-2.9-0.4.2.jar"));
        for (String name : new String[]{"GTNH-ClientTweaks-../mod.jar", "GTNH-ClientTweaks-2.9-0.4.1.jar.ct-update",
                "GTNH-ClientTweaks-0.4.1.jar", "GTNH-ClientTweaks-2.9-0.4.1+stage1.jar"}) {
            assertNull(VersionRules.parseReleaseJarName(name), name);
        }
        assertFalse(UpdateFiles.isHttpUrl("file:///tmp/x.jar"));
    }
}
