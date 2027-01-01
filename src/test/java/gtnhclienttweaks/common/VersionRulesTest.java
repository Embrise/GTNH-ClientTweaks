package gtnhclienttweaks.common;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VersionRulesTest {
    private static final String SNAPSHOT = "snapshot-202701011113-UTC+8-5e92748";

    @Test void releaseOrderAndTracks() {
        String[] versions = {"2.9-0.4.0", "2.9-0.4.1-pre1", "2.9-0.4.1-beta1",
            "2.9-0.4.1-beta10", "2.9-0.4.1-rc1", "2.9-0.4.1", "2.9-0.4.1-stage1"};
        for (int i = 1; i < versions.length; i++) {
            assertTrue(VersionRules.isNewerOnSameTrack(versions[i], versions[i - 1]), versions[i]);
        }
        assertFalse(VersionRules.isNewerOnSameTrack("2.10-1.0.0", "2.9-0.4.1"));
        assertFalse(VersionRules.isNewerOnSameTrack("3.0-broken", "2.9-0.4.1"));
        assertTrue(VersionRules.isSameStableRelease("2.9-0.4.1", "2.9-0.4.1"));
        assertFalse(VersionRules.isSameStableRelease("2.10-0.4.1", "2.9-0.4.1"));
    }

    @Test void releaseParserRejectsOverflowAndKeepsVersionKindsSeparate() {
        for (String invalid : new String[]{"2.9-2147483648.0.0", "2147483648.9-0.4.1",
                "2.9-0.4.1-rc2147483648", "2.9-0.4.1-rc0", "2.9-0.4.1\n", "3.0-broken"}) {
            assertNull(VersionRules.parse(invalid), invalid);
        }
        assertTrue(VersionRules.parse("2.9-2147483647.0.0-rc2147483647").isPrerelease());
        assertTrue(VersionRules.parse("2.9-0.4.1").isStable());
        assertTrue(VersionRules.parse("2.9-0.4.1-beta1-dev2-abcdeff-UTC+8-202612292230").isDevelopment());
    }

    private static void checkVersion(String tag, String machine, String display, String channel) {
        VersionRules.Parsed version = VersionRules.parseTag(tag);
        assertNotNull(version, tag);
        assertEquals(machine, version.value());
        assertEquals(tag, VersionRules.parse(machine).tag());
        assertEquals(display, version.displayVersion());
        assertEquals(channel, version.releaseChannel());
    }

    @Test void flatTagsPreserveVersionDirectionWhileMachineFieldsUseHyphens() {
        checkVersion("2.9/v0.4.1-pre1", "2.9-0.4.1-pre1", "v0.4.1-pre1", "prerelease");
        checkVersion("2.9/v0.4.1-beta2", "2.9-0.4.1-beta2", "v0.4.1-beta2", "prerelease");
        checkVersion("2.9/v0.4.1-rc1", "2.9-0.4.1-rc1", "v0.4.1-rc1", "prerelease");
        checkVersion("2.9/v0.4.1", "2.9-0.4.1", "v0.4.1", "stable");
        checkVersion("2.9/v0.4.1+rev1", "2.9-0.4.1-rev1", "v0.4.1+rev1", "stable");
        checkVersion("2.9/v0.4.1+stage1", "2.9-0.4.1-stage1", "2.9/v0.4.1+stage1", "internal");
        checkVersion("2.9/v0.4.1-beta2+stage1", "2.9-0.4.1-beta2-stage1", "2.9/v0.4.1-beta2+stage1", "internal");
        checkVersion("2.9/v0.4.1+rev1+stage2", "2.9-0.4.1-rev1-stage2", "2.9/v0.4.1+rev1+stage2", "internal");
        assertEquals("2.9/v0.4.1", VersionRules.parseExistingTag("2.9/v0.4.1/stable").tag());
        assertEquals("2.9/v0.4.1-beta2", VersionRules.parseExistingTag("2.9/v0.4.1/beta2").tag());
        for (String tag : Arrays.asList("2.9/v0.4.1/stable", "2.9/v0.4.1/beta2", "2.9/0.4.1/beta2",
                "2.9/v0.4.1-rev1", "2.9/v0.4.1-stage1", "2.9/v0.4.1+beta1", "2.9/v0.4.1+dev1",
                "2.9/v0.4.1-beta1+stage1+stage2", "2.9/v0.4.1-dev1-abcdef0-UTC+8-202701011113"))
            assertNull(VersionRules.parseTag(tag), tag);
    }

    @Test void generatesOnlyCanonicalIdentities() {
        VersionRules.Parsed revision = VersionRules.parseTag("2.9.3/v0.4.1+rev10");
        assertEquals("2.9.3-0.4.1-rev10", revision.value());
        assertEquals("v0.4.1+rev10", revision.displayVersion());
        assertEquals("2.9.3/v0.4.1+rev10", revision.tag());
        assertTrue(revision.isStable());
        assertTrue(revision.isRevision());
        assertTrue(VersionRules.isNewerOnSameTrack(revision.value(), "2.9.3-0.4.1"));
        assertTrue(VersionRules.isNewerOnSameTrack("2.9.3-0.4.2-pre1", revision.value()));
        assertTrue(VersionRules.isNewerOnSameTrack(revision.value(), "2.9.3-0.4.1-rev2"));
        VersionRules.Parsed stage = VersionRules.parseTag("2.9.3/v0.4.1+rev10+stage10");
        assertEquals("2.9.3/v0.4.1+rev10+stage10", stage.displayVersion());
        assertTrue(stage.isStage());
        VersionRules.Parsed dev = VersionRules.developmentVersion(stage, "config-editor", 0,
            "2026-12-29T06:30:12-08:00", "a1b2c3d", true);
        assertEquals("2.9.3-0.4.1-rev10-stage10-dev0-config-editor-a1b2c3d-UTC+8-202612292230-dirty", dev.value());
        assertTrue(dev.isDevelopment());
        assertTrue(dev.isDev());
        assertFalse(dev.isStage());
        assertNull(dev.tag());
        assertEquals("2.9.3/v0.4.1+rev10+stage10+dev0", dev.canonicalVersion());
        assertEquals("internal", dev.releaseChannel());
        assertEquals(revision.value(), dev.publicBase());
        assertEquals(0, dev.compareProductVersion(stage));
        assertTrue(dev.compareProductVersion(revision) > 0);
        assertEquals("2.9.3/dev0-config-editor-a1b2c3d", ModVersion.displayVersion(dev.value()));
        assertEquals("Based on v0.4.1+rev10+stage10 · 2026-12-29 22:30 (UTC+8) · §6Dirty",
            ModVersion.header(dev.value(), null).detail());
        assertNull(VersionRules.parse("v2.9-0.4.1"));
        assertNull(VersionRules.parse("0.4.1"));
        assertNull(VersionRules.parseTag("2.9-0.4.1"));
        for (String invalid : Arrays.asList("+fix1", "+revision1", "-preview1", "-beta01", "-beta1-rev1",
                "-rev0", "-rev01", "-rev1-rev2", "-stage0", "+rev1", "+stage1", "+dev2.abcdeff",
                "-dev1_UTC8_20261229_2230_a1b2c3d", "+dev1_UTC8_20261229_2230_a1b2c3d",
                "-dev01-a1b2c3d-UTC+8-202612292230", "-dev1-a1b2c3d-UTC+8-202602292230",
                "-dev1-a1b2c3d-UTC+8-202612292400", "-dev1-a1b2c3d-UTC+8-202612292230.dirty",
                "-dev1-abc123-UTC+8-202612292230", "-dev1-a1b2c3d-UTC+8-202612292230-dirty-dirty"))
            assertNull(VersionRules.parse("2.9-0.4.1" + invalid), invalid);
    }

    @Test void snapshotTagUsesTheBuildMinuteAndTheJarKeepsTheCommit() {
        VersionRules.Parsed version = VersionRules.snapshotVersion("2.9", "5e92748", "2027-01-01T03:13:59Z");
        assertEquals(SNAPSHOT, version.value());
        assertEquals("5e92748", version.commit());
        assertEquals("2.9/snapshot-202701011113", version.tag());
        assertEquals("GTNH-ClientTweaks-snapshot-202701011113-UTC+8-5e92748.jar", version.jarFileName());
        assertEquals("2.9/" + SNAPSHOT, version.displayVersion());
        assertEquals(SNAPSHOT, ModVersion.displayVersion(version.value()));
        assertEquals("snapshot", version.releaseChannel());
        assertTrue(version.isSnapshot());
        assertFalse(version.isTrackedRelease());
        assertEquals(SNAPSHOT, VersionRules.parseInstalledJarName(version.jarFileName()).value());
        assertNull(VersionRules.parseReleaseJarName(version.jarFileName()));
        assertEquals(0, version.compareProductVersion(VersionRules.parse("2.9-0.4.2")));
        assertNull(VersionRules.parseTag(version.tag()));
        assertEquals(SNAPSHOT, VersionRules.parseTag(version.tag(), version.commit()).value());
        for (String tag : Arrays.asList("2.9/snapshot-202402290000", "2.9.3/snapshot-202612312359", version.tag()))
            assertEquals(tag, VersionRules.parseTag(tag, version.commit()).tag());
        assertEquals("2.10/snapshot-202701010000",
            VersionRules.snapshotVersion("2.10", "abc1234c", "2026-12-31T16:00:00Z").tag());
        for (String bad : Arrays.asList("202602290000", "202613011113", "202701012400", "202701011160",
                "20270101113", "20270101111300", "202701011113/1")) {
            assertNull(VersionRules.parseTag("2.9/snapshot-" + bad, version.commit()), bad);
            assertNull(VersionRules.parse("snapshot-" + bad + "-UTC+8-5e92748"), bad);
        }
        assertNull(VersionRules.parseTag("2.9/snapshot/202701011113", version.commit()));
        assertNull(VersionRules.parseTag("2.9/snapshot-5e92748-UTC+8-202701011113", version.commit()));
        for (String bad : Arrays.asList("20261231", "20261231.2", "202701011113", "202701011113-UTC+8",
                "202701011113-UTC8-5e92748", "202701011113-UTC-8-5e92748", "202701011113-UTC+8-5e9274",
                "202701011113-UTC+8-5e92748-dirty", "5e92748-UTC+8-202701011113", "202701011113-UTC+8-ABCDEF0")) {
            assertNull(VersionRules.parse("snapshot-" + bad), bad);
        }
        assertNull(VersionRules.parse("2.9-" + SNAPSHOT));
        assertNull(VersionRules.parse("2.9/" + SNAPSHOT));
        assertNull(VersionRules.parseTag("2.9/" + SNAPSHOT, version.commit()));
        assertNull(VersionRules.parseTag("2.9/vsnapshot-5e92748-UTC+8-202701011113"));
        assertNull(VersionRules.parseTag("2.9/0.4.2"));
    }

    @Test void snapshotTrackComesFromTheBuildOrTagAndOldJarsKeepTheirNames() {
        VersionRules.Parsed bare = VersionRules.parse(SNAPSHOT);
        assertNull(bare.tag());
        assertFalse(VersionRules.sameTrack(bare, bare));
        assertEquals("", VersionRules.extractTrack(SNAPSHOT));
        assertThrows(IllegalArgumentException.class, () -> VersionRules.snapshotVersion("", "abcdef0", "2027-01-01T03:13Z"));
        VersionRules.Parsed known = VersionRules.parseBuild(SNAPSHOT);
        assertFalse(VersionRules.sameTrack(known, VersionRules.parseTag("2.10/snapshot-202701011113", known.commit())));
        String oldName = "GTNH-ClientTweaks-2.9-snapshot-5e92748-UTC+8-202701011113.jar";
        VersionRules.Parsed old = VersionRules.parseInstalledJarName(oldName);
        assertEquals(oldName, old.jarFileName());
        assertEquals(known.displayVersion(), old.displayVersion());
        assertEquals(known.tag(), old.tag());
        assertNull(VersionRules.parseReleaseJarName(oldName));
    }

    @Test void snapshotCreditsShowBuildTimeAndUpdatesKeepTheFullVersion() {
        String beta = "2.9-0.4.2-beta1";
        String credit = "Provided by GTNH-ClientTweaks SNAPSHOT";
        String time = "2027-01-01 11:13 (UTC+8)";
        assertEquals(new ModVersion.Header(credit, "Based on v0.4.2-beta1 · Built at " + time),
            ModVersion.header(SNAPSHOT, beta, true));
        assertEquals(new ModVersion.Header(credit, time), ModVersion.header(SNAPSHOT, null, true));
        assertEquals(new ModVersion.Header("2.9/" + SNAPSHOT, "Based on v0.4.2-beta1"),
            ModVersion.header(SNAPSHOT, beta));
        assertEquals(new ModVersion.Header("2.9/" + SNAPSHOT, ""), ModVersion.header(SNAPSHOT, null));
    }

    @Test void headersKeepIdentityTogetherAndShowTheApplicableBaseAndTime() {
        String beta = "2.9-0.4.2-beta1";
        String dev = "2.9-0.4.2-beta1-dev3-ac10f3c-UTC+8-202612312056";
        assertEquals(new ModVersion.Header("Provided by GTNH-ClientTweaks v0.4.2-beta1", ""), ModVersion.header(beta, beta, true));
        assertEquals("v0.4.2-beta1", ModVersion.displayVersion(beta));
        assertEquals(new ModVersion.Header("2.9/dev3-ac10f3c", "Based on v0.4.2-beta1 · 2026-12-31 20:56 (UTC+8)"),
            ModVersion.header(dev, null));
        String task = "2.9-0.4.2-beta1-stage1-dev34-migration-5e92748-UTC+8-202701011303-dirty";
        assertEquals(new ModVersion.Header("2.9/dev34-migration-5e92748",
            "Based on v0.4.2-beta1+stage1 · 2027-01-01 13:03 (UTC+8) · §6Dirty"), ModVersion.header(task, task));
        for (String version : Arrays.asList(beta, "2.9-0.4.2-beta1-stage1", "2.9-0.4.2", "2.9-0.4.2-rev1"))
            assertEquals(new ModVersion.Header(ModVersion.displayVersion(version), ""), ModVersion.header(version, version));
        assertTrue(VersionRules.isNewerOnSameTrack(dev, beta));
        assertFalse(VersionRules.isNewerOnSameTrack(dev.replace("dev3", "dev4"), dev));
        assertTrue(VersionRules.isNewerOnSameTrack("2.9-0.4.2-beta2", dev));
        assertFalse(VersionRules.isPrerelease(dev));
        assertFalse(VersionRules.parse(dev).isStable());
    }

    @Test void releaseJarNamesRejectUnsafeNamesAndMismatchedVersions() {
        String version = "2.9-0.4.1";
        assertEquals("GTNH-ClientTweaks-2.9-0.4.1.jar", VersionRules.parse(version).jarFileName());
        assertTrue(VersionRules.matchesReleaseJarName(version, "GTNH-ClientTweaks-2.9-0.4.1.jar"));
        assertFalse(VersionRules.matchesReleaseJarName(version, "GTNH-ClientTweaks-2.9-0.4.2.jar"));
        for (String name : new String[]{"GTNH-ClientTweaks-../mod.jar", "GTNH-ClientTweaks-2.9-0.4.1.jar.ct-update",
                "GTNH-ClientTweaks-0.4.1.jar", "GTNH-ClientTweaks-2.9-0.4.1-stage1.jar"}) {
            assertNull(VersionRules.parseReleaseJarName(name), name);
        }
    }
}
