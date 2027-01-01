package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.VersionRules;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class GitVersionTest {
    @TempDir Path directory;

    @BeforeEach void createRepository() throws Exception {
        git("init", "-b", "main");
        commit("root");
    }

    private String git(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=Version Test",
            "-c", "user.email=test@example.invalid", "-c", "core.hooksPath=.git/no-hooks"));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
        builder.environment().keySet().removeIf(key -> key.startsWith("GIT_"));
        builder.environment().put("GIT_CONFIG_GLOBAL", directory.resolve(".git/no-global-config").toString());
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        builder.environment().put("GIT_COMMITTER_DATE", "2026-12-31T16:05:00+00:00");
        Process process = builder.start();
        String log = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), log);
        return log;
    }

    private void commit(String message) throws Exception {
        git("commit", "--allow-empty", "-m", message);
    }

    private String version(String tag) {
        return GitVersion.resolve(directory.toFile(), "2.9", "2.9-0.4.1", tag).version();
    }

    private void rejected(String tag, String reason) {
        GradleException error = assertThrows(GradleException.class, () -> version(tag));
        assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    @Test void proposedTagIsReservedEvenBeforeTheRemoteCheck() throws Exception {
        String tag = "2.9/v0.4.2/stable";
        git("tag", tag);
        GradleException error = assertThrows(GradleException.class,
            () -> ReleaseCheck.verify(tag, directory.toFile(), false));
        assertTrue(error.getMessage().contains("Local tag already exists"));
        assertEquals("2.9-0.4.2", version(tag));
    }

    @Test void tagBuildExcludesOnlyItsOwnExactPublicRef() throws Exception {
        String tag = "2.9/v0.4.2/stable", prior = "2.9-v0.4.2-beta1";
        git("tag", prior);
        git("tag", tag);
        List<String> light = git("ls-remote", "--tags", "--refs", ".").lines().toList();
        assertTrue(ReleaseCheck.otherPublicTags(directory.toFile(), tag, false, light).contains(tag));
        assertEquals(List.of(prior), ReleaseCheck.otherPublicTags(directory.toFile(), tag, true, light));
        assertThrows(GradleException.class,
            () -> ReleaseCheck.otherPublicTags(directory.toFile(), tag, true, List.of()));

        // The same commit under a different tag object must not pass as the pushed ref.
        git("tag", "-d", tag);
        git("tag", "-a", tag, "-m", "release");
        List<String> annotated = git("ls-remote", "--tags", "--refs", ".").lines().toList();
        assertThrows(GradleException.class,
            () -> ReleaseCheck.otherPublicTags(directory.toFile(), tag, true, light));
        assertEquals(List.of(prior), ReleaseCheck.otherPublicTags(directory.toFile(), tag, true, annotated));
        commit("different checkout");
        assertThrows(GradleException.class,
            () -> ReleaseCheck.otherPublicTags(directory.toFile(), tag, true, annotated));
    }

    @Test void ordinaryTagAndEveryRevisionMustBeReachable() throws Exception {
        git("tag", "-a", "2.9/v0.4.2/stable", "-m", "release");
        git("switch", "-c", "revision");
        commit("first revision");
        git("tag", "2.9/v0.4.2/stable+rev1");
        assertEquals("2.9-0.4.2+rev1", version("2.9/v0.4.2/stable+rev1"));
        git("switch", "main");
        git("merge", "--no-ff", "revision", "-m", "second revision");
        git("tag", "2.9/v0.4.2/stable+rev2");
        assertEquals("2.9-0.4.2+rev2", version("2.9/v0.4.2/stable+rev2"));
        assertTrue(version("").startsWith("2.9-0.4.2+rev2+dev0_UTC8_"));
    }

    @Test void bootstrapAndOtherTracksCannotReplaceTheOrdinaryTag() throws Exception {
        git("tag", "2.9.3/v0.4.1/stable");
        git("tag", "2.9/v0.4.1/stable+rev1");
        rejected("2.9/v0.4.1/stable+rev1", "ordinary stable tag");
    }

    @Test void gapsAreRejectedEvenWhenTheImmediatePredecessorExists() throws Exception {
        git("tag", "2.9/v0.4.2/stable");
        git("tag", "v2.9-0.4.2");
        git("tag", "2.9/v0.4.2/stable+rev2");
        rejected("2.9/v0.4.2/stable+rev2", "preceding revision");
        commit("third revision");
        git("tag", "2.9/v0.4.2/stable+rev3");
        rejected("2.9/v0.4.2/stable+rev3", "preceding revision");
    }

    @Test void unmergedTagsCannotSupplyARevision() throws Exception {
        git("tag", "2.9/v0.4.2/stable");
        git("switch", "-c", "other");
        commit("unmerged");
        git("tag", "2.9/v0.4.2/stable+rev1");
        git("tag", "2.9-v0.4.3-beta1");
        git("switch", "main");
        assertTrue(version("").startsWith("2.9-0.4.2+dev0_UTC8_"));
        git("tag", "2.9/v0.4.2/stable+rev2");
        rejected("2.9/v0.4.2/stable+rev2", "preceding revision");
        assertNull(VersionRules.parseTag("2.9-v0.4.3-beta1"));
        assertNull(VersionRules.parse("0.4.3-beta1"));
    }

    @Test void existingReleasesAnchorDevWithoutReservingTheNextVersion() throws Exception {
        assertThrows(GradleException.class, () -> GitVersion.resolve(directory.toFile(), "2.9", "", ""));
        git("tag", "v2.9-0.4.0");
        assertTrue(version("").startsWith("2.9-0.4.0+dev0_UTC8_"));
        commit("published beta");
        git("tag", "-a", "2.9-v0.4.2-beta1", "-m", "beta");
        commit("development");
        String dev = GitVersion.resolve(directory.toFile(), "2.9", "", "").version();
        assertTrue(dev.startsWith("2.9-0.4.2-beta1+dev1_UTC8_"), dev);
        assertEquals(dev, version(""));
        rejected("2.9-v0.4.2-beta1", "Invalid release tag");
    }

    @Test void devAlwaysUsesPlusAndRestartsAtARelease() throws Exception {
        commit("before first release");
        assertTrue(version("").startsWith("2.9-0.4.1+dev1_UTC8_"));
        git("tag", "2.10/v1.0.0/stable");
        commit("still no tag for this track");
        assertTrue(version("").startsWith("2.9-0.4.1+dev2_UTC8_"));
        git("tag", "2.9/v0.4.1/beta1");
        assertTrue(version("").startsWith("2.9-0.4.1-beta1+dev0_UTC8_"));
        commit("after beta");
        assertTrue(version("").startsWith("2.9-0.4.1-beta1+dev1_UTC8_"));
        git("tag", "2.9/v0.4.1/stable");
        assertTrue(version("").startsWith("2.9-0.4.1+dev0_UTC8_"));
    }

    @Test void snapshotsCannotUseAnUnpublishedOrForeignBaseline() throws Exception {
        git("tag", "2.10/v0.4.2/stable");
        git("tag", "2.9/snapshot/UTC8-202701011113");
        rejected("2.9/snapshot/UTC8-202701011113", "reachable release");
    }

    @Test void snapshotsUseTheirTaggedMinuteAndNeverResetDev() throws Exception {
        git("tag", "2.9-v0.4.2-beta1");
        commit("development");
        String tag = "2.9/snapshot/UTC8-202701011113";
        String dev = version("");
        git("tag", "-a", tag, "-m", "snapshot");
        assertEquals(new GitVersion.Identity("2.9-snapshot-UTC8-202701011113", "2.9-0.4.2-beta1"),
            GitVersion.resolve(directory.toFile(), "2.9", "", tag));
        assertEquals(dev, version(""));
        assertThrows(GradleException.class, () -> ReleaseCheck.verify(tag, directory.toFile(), false));
        commit("later");
        rejected(tag, "point to HEAD");
        String later = "2.9/snapshot/UTC8-202701011114";
        git("tag", later);
        assertEquals("2.9-snapshot-UTC8-202701011114", version(later));
        assertTrue(version("").startsWith("2.9-0.4.2-beta1+dev2_UTC8_"));
        Files.writeString(directory.resolve("untracked.txt"), "dirty");
        rejected(later, "clean worktree");
    }

    @Test void developmentCountsAllCommitsOutsideEachTaggedHistory() throws Exception {
        git("switch", "-c", "side");
        commit("side baseline");
        git("tag", "2.9/v0.4.1/stable");
        git("tag", "2.9/v0.4.1/stable+stage9");
        commit("side tip");
        git("switch", "main");
        commit("main tip");
        git("tag", "2.9/v0.4.3/stable");
        git("merge", "--no-ff", "side", "-m", "merge side");

        // Both tag..HEAD ranges contain three commits. Public version takes precedence over stage.
        assertTrue(version("").startsWith("2.9-0.4.3+dev3_UTC8_"));
        // Both tips are parents of HEAD, but only main's commit and the merge are outside side.
        git("tag", "-a", "2.9/v0.4.2/stable", "-m", "release", "side");
        assertTrue(version("").startsWith("2.9-0.4.2+dev2_UTC8_"));
    }

    @Test void stageTagsRequireTheirBaselineAndDoNotResetDev() throws Exception {
        git("switch", "-c", "dev/2.9-config-editor");
        String build = "_UTC8_20270101_0005_" + git("rev-parse", "--short=7", "HEAD").trim();
        assertEquals("2.9-0.4.1+dev0_config-editor" + build, version(""));
        git("tag", "2.9/v0.4.1/stable+stage1");
        rejected("2.9/v0.4.1/stable+stage1", "public baseline");
        assertEquals("2.9-0.4.1+dev0_config-editor" + build, version(""));
        git("tag", "2.9/v0.4.1/stable");
        assertEquals("2.9-0.4.1+stage1", version("2.9/v0.4.1/stable+stage1"));
        git("tag", "2.9/v0.4.1/stable+stage9");
        git("tag", "2.9/v0.4.1/stable+stage10");
        git("tag", "2.10/v9.9.9/stable");
        assertEquals("2.9-0.4.1+dev0_config-editor" + build, version(""));
        assertNull(VersionRules.parseTag("2.9/v0.4.1/stable+dev0_config-editor" + build));
        commit("advance");
        git("tag", "2.9/v0.4.2/stable+stage1");
        rejected("2.9/v0.4.2/stable+stage1", "public baseline");
    }

    @Test void explicitBranchTracksMustAgreeWithBootstrap() throws Exception {
        for (String branch : List.of("2.10", "dev/2.9.3"))
            assertThrows(IllegalArgumentException.class, () -> VersionRules.taskForBranch("2.9", branch), branch);
        for (String branch : List.of("2.9", "dev/2.9", "feature/unrelated"))
            assertEquals("", VersionRules.taskForBranch("2.9", branch), branch);

        git("switch", "-c", "dev/2.10-task");
        rejected("", "compatibility track");
        git("switch", "--detach");
        assertTrue(version("").startsWith("2.9-0.4.1+dev0_UTC8_"));
    }

    @Test void releaseTagsMustAdvanceAndPointToCleanHead() throws Exception {
        git("tag", "2.9/v0.4.2/beta1");
        assertEquals("2.9-0.4.2-beta1", version("2.9/v0.4.2/beta1"));
        commit("later");
        rejected("2.9/v0.4.2/beta1", "point to HEAD");
        git("tag", "2.9/v0.4.2/pre2");
        rejected("2.9/v0.4.2/pre2", "backwards");
        git("tag", "2.9/v0.4.2/rc1");
        String clean = version("");
        Files.writeString(directory.resolve("untracked.txt"), "dirty");
        rejected("2.9/v0.4.2/rc1", "clean worktree");
        assertEquals(clean + "_dirty", version(""));
    }
}
