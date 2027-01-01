package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.VersionRules;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import static org.junit.jupiter.api.Assertions.*;

@Execution(ExecutionMode.CONCURRENT)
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

    private String devVersion() {
        return VersionRules.parse(version("")).canonicalVersion();
    }

    @Test void snapshotRetryPreservesTheExactTagAndNotes() throws Exception {
        String head = git("rev-parse", "HEAD").strip();
        String tag = "2.9/snapshot-202701011234";
        var release = VersionRules.parseTag(tag, shortHead());
        var snapshot = new Snapshot(directory.toFile(), "2.9.0–2.9.3");
        assertEquals("", snapshot.pending(release, head, "修复书签"));
        git("tag", "-a", tag, "-m", "修复书签");
        assertEquals(git("rev-parse", tag).strip(), snapshot.pending(release, head, "修复书签"));
        assertThrows(GradleException.class, () -> snapshot.pending(release, head, "其他改动"));
        var refs = git("ls-remote", ".", "refs/heads/2.9", "refs/tags/2.9/snapshot-*").lines().toList();
        var remote = new ArrayList<>(refs);
        remote.add(head + "\trefs/heads/2.9");
        assertEquals(tag, Snapshot.remote(remote, "2.9", head));
        assertEquals(tag, Snapshot.remote(List.of(head + "\trefs/heads/2.9", head + "\trefs/tags/" + tag), "2.9", head));
        assertThrows(GradleException.class, () -> Snapshot.remote(refs, "2.9", head));
        var later = VersionRules.snapshotVersion("2.9", release.commit(), "2027-01-01T12:35:00+08:00");
        assertThrows(GradleException.class, () -> snapshot.pending(later, head, "修复书签"));
        Path template = Files.createDirectories(directory.resolve("releases")).resolve("snapshot.md");
        Files.writeString(template, "{snapshot}\n{notes} {version} {built} {short}");
        String body = snapshot.render(release, VersionRules.parse("2.9-0.4.2-beta1"), head, "修复书签 {snapshot}");
        assertEquals(tag + "-UTC+8-" + release.commit() + "\n修复书签 {snapshot} v0.4.2-beta1 2027 年 1 月 1 日 12:34（UTC+8） "
            + release.commit(), body);
    }

    @Test void onlyOneUnexpiredArtifactFromTheExactMainlineCommitCanBeTagged() throws Exception {
        String head = git("rev-parse", "HEAD").strip();
        var tag = VersionRules.snapshotVersion("2.9", shortHead(), "2027-01-01T12:34:00+08:00");
        var row = Map.of("name", tag.value(), "expired", false,
            "workflow_run", Map.of("head_sha", head, "head_branch", "2.9"));
        assertEquals(tag.tag(), Snapshot.candidate(List.of(row), "2.9", head).tag());
        assertThrows(GradleException.class, () -> Snapshot.candidate(List.of(), "2.9", head));
        assertThrows(GradleException.class, () -> Snapshot.candidate(List.of(row, row), "2.9", head));
        assertThrows(GradleException.class, () -> Snapshot.candidate(List.of(row), "2.9", head.substring(0, 8)));
        assertThrows(GradleException.class, () -> Snapshot.candidate(List.of(row), "2.10", head));
        var legacy = Map.of("name", "2.9-snapshot-" + tag.commit() + "-UTC+8-202701011234",
            "expired", false, "workflow_run", row.get("workflow_run"));
        assertThrows(GradleException.class, () -> Snapshot.candidate(List.of(legacy), "2.9", head));
        assertThrows(GradleException.class, () -> Snapshot.candidate(
            List.of(Map.of("name", tag.value(), "expired", true, "workflow_run", row.get("workflow_run"))), "2.9", head));
    }

    @Test void snapshotRequiresSafeNotesAndTheCorrectPushRun() {
        assertThrows(GradleException.class, () -> Snapshot.notes("  "));
        assertThrows(IllegalArgumentException.class, () -> Snapshot.notes(String.join("/", "C:", "Users", "example")));
        var run = Map.of("event", "push", "head_sha", "abc", "head_branch", "2.9", "conclusion", "failure");
        Map<String, Object> response = Map.of("workflow_runs", List.of(run));
        assertTrue(GitHub.runFor(response, "abc", "2.10").isEmpty());
        assertTrue(GitHub.runFor(response, "def", "2.9").isEmpty());
        assertEquals(run, GitHub.runFor(response, "abc", "2.9"));
    }

    private void rejected(String tag, String reason) {
        GradleException error = assertThrows(GradleException.class, () -> version(tag));
        assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    @Test void proposedTagIsReservedEvenBeforeTheRemoteCheck() throws Exception {
        String tag = "2.9/v0.4.2";
        git("tag", tag);
        var error = assertThrows(IllegalArgumentException.class,
            () -> ReleaseCheck.verify(tag, GitVersion.localTags(directory.toFile()), ""));
        assertTrue(error.getMessage().contains("Local tag already exists"));
        assertEquals("2.9-0.4.2", version(tag));
    }

    @Test void tagBuildExcludesOnlyItsOwnExactPublicRef() throws Exception {
        String tag = "2.9/v0.4.2", prior = "2.9-v0.4.2-beta1";
        git("tag", prior);
        git("tag", tag);
        List<String> light = git("ls-remote", ".", "refs/tags/*").lines().toList();
        String oid = GitVersion.resolve(directory.toFile(), "2.9", "", tag).tagObject();
        assertEquals(git("rev-parse", "HEAD").strip(), oid);
        assertTrue(ReleaseCheck.otherPublicTags(tag, "", light).contains(tag));
        assertEquals(List.of(prior), ReleaseCheck.otherPublicTags(tag, oid, light));
        assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.otherPublicTags(tag, oid, List.of()));

        // The same commit under a different tag object must not pass as the pushed ref.
        git("tag", "-d", tag);
        git("tag", "-a", tag, "-m", "release");
        List<String> annotated = git("ls-remote", ".", "refs/tags/*").lines().toList();
        String object = GitVersion.resolve(directory.toFile(), "2.9", "", tag).tagObject();
        assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.otherPublicTags(tag, object, light));
        assertEquals(List.of(prior), ReleaseCheck.otherPublicTags(tag, object, annotated));
        commit("different checkout");
        rejected(tag, "point to HEAD");
    }

    @Test void ordinaryTagAndEveryRevisionMustBeReachable() throws Exception {
        git("tag", "-a", "2.9/v0.4.2", "-m", "release");
        git("switch", "-c", "revision");
        commit("first revision");
        git("tag", "2.9/v0.4.2+rev1");
        assertEquals("2.9-0.4.2-rev1", version("2.9/v0.4.2+rev1"));
        git("switch", "main");
        git("merge", "--no-ff", "revision", "-m", "second revision");
        git("tag", "2.9/v0.4.2+rev2");
        assertEquals("2.9-0.4.2-rev2", version("2.9/v0.4.2+rev2"));
        assertEquals("2.9/v0.4.2+rev2+dev0", devVersion());
    }

    @Test void bootstrapAndOtherTracksCannotReplaceTheOrdinaryTag() throws Exception {
        git("tag", "2.9.3/v0.4.1");
        git("tag", "2.9/v0.4.1+rev1");
        rejected("2.9/v0.4.1+rev1", "ordinary stable tag");
    }

    @Test void gapsAreRejectedEvenWhenTheImmediatePredecessorExists() throws Exception {
        git("tag", "2.9/v0.4.2");
        git("tag", "v2.9-0.4.2");
        git("tag", "2.9/v0.4.2+rev2");
        rejected("2.9/v0.4.2+rev2", "preceding revision");
        commit("third revision");
        git("tag", "2.9/v0.4.2+rev3");
        rejected("2.9/v0.4.2+rev3", "preceding revision");
    }

    @Test void unmergedTagsCannotSupplyARevision() throws Exception {
        git("tag", "2.9/v0.4.2");
        git("switch", "-c", "other");
        commit("unmerged");
        git("tag", "2.9/v0.4.2+rev1");
        git("tag", "2.9-v0.4.3-beta1");
        git("switch", "main");
        assertEquals("2.9/v0.4.2+dev0", devVersion());
        git("tag", "2.9/v0.4.2+rev2");
        rejected("2.9/v0.4.2+rev2", "preceding revision");
        assertNull(VersionRules.parseTag("2.9-v0.4.3-beta1"));
        assertNull(VersionRules.parse("0.4.3-beta1"));
    }

    @Test void existingReleasesAnchorDevWithoutReservingTheNextVersion() throws Exception {
        assertThrows(GradleException.class, () -> GitVersion.resolve(directory.toFile(), "2.9", "", ""));
        git("tag", "v2.9-0.4.0");
        assertEquals("2.9/v0.4.0+dev0", devVersion());
        commit("published beta");
        git("tag", "-a", "2.9-v0.4.2-beta1", "-m", "beta");
        commit("development");
        String dev = GitVersion.resolve(directory.toFile(), "2.9", "", "").version();
        assertEquals("2.9/v0.4.2-beta1+dev1", VersionRules.parse(dev).canonicalVersion());
        assertEquals(dev, version(""));
        rejected("2.9-v0.4.2-beta1", "Invalid release tag");
    }

    @Test void devRestartsAtARelease() throws Exception {
        commit("before first release");
        assertEquals("2.9/v0.4.1+dev1", devVersion());
        git("tag", "2.10/v1.0.0");
        commit("still no tag for this track");
        assertEquals("2.9/v0.4.1+dev2", devVersion());
        git("tag", "2.9/v0.4.1-beta1");
        assertEquals("2.9/v0.4.1-beta1+dev0", devVersion());
        commit("after beta");
        assertEquals("2.9/v0.4.1-beta1+dev1", devVersion());
        git("tag", "2.9/v0.4.1");
        assertEquals("2.9/v0.4.1+dev0", devVersion());
    }

    private String shortHead() throws Exception {
        return git("rev-parse", "--short=7", "HEAD").trim();
    }

    private GitVersion.Identity mainline() {
        return GitVersion.resolve(directory.toFile(), "2.9", "", "", "2027-01-01T11:13:00+08:00");
    }

    private void finalizeNotes(String tag) throws Exception {
        Path release = Files.createDirectories(directory.resolve("releases/" + tag));
        Files.writeString(release.resolve("notes.md"), "说明");
        git("add", "releases");
        commit("prepare " + tag);
    }

    @Test void mainlineBuildsOnlyThePendingReleaseAndReturnsToSnapshotsAfterTagging() throws Exception {
        git("tag", "2.9/v0.4.1");
        finalizeNotes("2.10/v1.0.0");
        assertTrue(VersionRules.parse(mainline().version()).isSnapshot());
        for (String tag : List.of("2.9/v0.4.2-beta1", "2.9/v0.4.2", "2.9/v0.4.2+rev1")) {
            finalizeNotes(tag);
            var tested = mainline();
            assertEquals(VersionRules.parseTag(tag).value(), tested.version());
            assertNull(tested.snapshotBase());
            assertEquals(git("rev-parse", "HEAD").strip(), tested.checkout().head());
            assertTrue(VersionRules.parse(version("")).isDev());
            git("tag", "-a", tag, "-m", "release");
            assertEquals(tested, mainline());
            assertEquals(tested.version(), version(tag));
        }
        commit("more development");
        assertEquals("2.9-0.4.2-rev1", mainline().snapshotBase());
    }

    @Test void ambiguousOrOutOfOrderNotesCannotAuthorizeABuild() throws Exception {
        git("tag", "2.9/v0.4.1");
        finalizeNotes("2.9/v0.4.1+rev2");
        assertTrue(assertThrows(GradleException.class, this::mainline).getMessage().contains("preceding revision"));
        finalizeNotes("2.9/v0.4.2");
        assertTrue(assertThrows(GradleException.class, this::mainline).getMessage().contains("Multiple pending releases"));
    }

    @Test void nestedDirectoriesAndDirtyWorktreesCannotMasqueradeAsCleanCheckouts() throws Exception {
        git("tag", "2.9/v0.4.1");
        Path nested = Files.createDirectories(directory.resolve("nested"));
        assertThrows(GradleException.class, () -> GitVersion.resolve(nested.toFile(), "2.9", "", ""));
        var git = new GitVersion.Git(directory.toFile());
        var before = git.checkout();
        assertEquals("main", before.branch());
        assertFalse(before.dirty());
        Files.writeString(nested.resolve("new"), "dirty");
        assertTrue(git.checkout().dirty());
        assertThrows(GradleException.class, this::mainline);
    }

    @Test void snapshotsCannotUseAnUnpublishedOrForeignBaseline() throws Exception {
        git("tag", "2.10/v0.4.2");
        String tag = VersionRules.snapshotVersion("2.9", shortHead(), "2027-01-01T11:13:00+08:00").tag();
        git("tag", tag);
        rejected(tag, "reachable release");
    }

    @Test void snapshotsBindTheCommitAndMinuteWithoutChangingEitherBase() throws Exception {
        git("tag", "2.9/v0.4.2-beta1");
        commit("stage");
        git("tag", "2.9/v0.4.2-beta1+stage1");
        commit("development");
        String created = "2027-01-01T11:13:00+08:00";
        String hash = shortHead();
        var snapshot = VersionRules.snapshotVersion("2.9", hash, created);
        var tested = GitVersion.resolve(directory.toFile(), "2.9", "", "", created);
        assertEquals(snapshot.value(), tested.version());
        assertEquals("2.9-0.4.2-beta1", tested.snapshotBase());
        assertThrows(GradleException.class, () -> GitVersion.resolve(directory.toFile(), "2.9", "", snapshot.tag(), created));
        String dev = version("");
        assertEquals(hash, VersionRules.parse(dev).commit());
        assertEquals("2.9/v0.4.2-beta1+stage1+dev1", VersionRules.parse(dev).canonicalVersion());
        git("tag", "-a", snapshot.tag(), "-m", "snapshot");
        var tagged = GitVersion.resolve(directory.toFile(), "2.9", "", snapshot.tag());
        assertEquals(tested.version(), tagged.version());
        assertEquals(tested.snapshotBase(), tagged.snapshotBase());
        assertEquals(tested.checkout(), tagged.checkout());
        assertEquals(git("rev-parse", snapshot.tag()).strip(), tagged.tagObject());
        assertEquals(dev, version(""));
        assertThrows(IllegalArgumentException.class, () -> ReleaseCheck.verify(snapshot.tag(), "", ""));
        var later = VersionRules.snapshotVersion("2.9", hash, "2027-01-01T11:14:00+08:00");
        git("tag", later.tag());
        assertEquals(later.value(), version(later.tag()));
        commit("next snapshot");
        rejected(snapshot.tag(), "point to HEAD");
        var sameMinute = VersionRules.snapshotVersion("2.9", shortHead(), created);
        assertEquals(snapshot.tag(), sameMinute.tag());
        assertNotEquals(snapshot.jarFileName(), sameMinute.jarFileName());
        String head = git("rev-parse", "HEAD").strip();
        var publisher = new Snapshot(directory.toFile(), "2.9.0–2.9.3");
        assertThrows(IllegalStateException.class, () -> publisher.pending(sameMinute, head, "snapshot"));
        var other = VersionRules.snapshotVersion("2.9", shortHead(), "2027-01-01T11:15:00+08:00");
        git("tag", other.tag());
        assertEquals(other.value(), version(other.tag()));
        assertEquals("2.9/v0.4.2-beta1+stage1+dev2", devVersion());
        Files.writeString(directory.resolve("untracked.txt"), "dirty");
        rejected(other.tag(), "clean worktree");
        assertThrows(GradleException.class, () -> GitVersion.resolve(directory.toFile(), "2.9", "", "", created));
    }

    @Test void stageNumbersReplaceEachOtherAndRestartWithinTheNextPublicBase() throws Exception {
        git("tag", "2.9/v0.4.2/beta1");
        commit("first stage");
        git("tag", "2.9/v0.4.2/beta1+stage1");
        commit("after first stage");
        assertEquals("2.9/v0.4.2-beta1+stage1+dev1", devVersion());
        git("tag", "2.9/v0.4.2-beta1+stage2");
        assertEquals("2.9-0.4.2-beta1-stage2", version("2.9/v0.4.2-beta1+stage2"));
        commit("after second stage");
        assertEquals("2.9/v0.4.2-beta1+stage2+dev1", devVersion());
        git("tag", "2.9/v0.4.2-beta2");
        assertEquals("2.9/v0.4.2-beta2+dev0", devVersion());
        commit("new stage");
        git("tag", "2.9/v0.4.2-beta2+stage1");
        assertEquals("2.9-0.4.2-beta2-stage1", version("2.9/v0.4.2-beta2+stage1"));
    }

    @Test void developmentCountsAllCommitsOutsideEachTaggedHistory() throws Exception {
        git("switch", "-c", "side");
        commit("side baseline");
        git("tag", "2.9/v0.4.1");
        git("tag", "2.9/v0.4.1+stage9");
        commit("side tip");
        git("switch", "main");
        commit("main tip");
        git("tag", "2.9/v0.4.3");
        git("merge", "--no-ff", "side", "-m", "merge side");

        // Both tag..HEAD ranges contain three commits. Public version takes precedence over stage.
        assertEquals("2.9/v0.4.3+dev3", devVersion());
        // Both tips are parents of HEAD, but only main's commit and the merge are outside side.
        git("tag", "-a", "2.9/v0.4.2", "-m", "release", "side");
        assertEquals("2.9/v0.4.2+dev2", devVersion());
    }

    @Test void onlyReachableStagesOfTheSelectedReleaseResetDev() throws Exception {
        git("switch", "-c", "dev/2.9-config-editor");
        String initial = version("");
        assertEquals("2.9/v0.4.1+dev0", VersionRules.parse(initial).canonicalVersion());
        assertEquals("2027-01-01 00:05 (UTC+8)", VersionRules.parse(initial).buildInfo());
        git("tag", "2.9/v0.4.1+stage1");
        rejected("2.9/v0.4.1+stage1", "public baseline");
        assertEquals(initial, version(""));
        git("tag", "2.9/v0.4.1");
        assertEquals("2.9-0.4.1-stage1", version("2.9/v0.4.1+stage1"));
        git("tag", "2.9/v0.4.1+stage9");
        git("tag", "2.9/v0.4.1+stage10");
        git("tag", "2.10/v9.9.9");
        var dev = VersionRules.parse(version(""));
        assertEquals("2.9/v0.4.1+stage10+dev0", dev.canonicalVersion());
        assertTrue(dev.displayVersion().contains("config-editor"));
        assertNull(VersionRules.parseTag(dev.canonicalVersion()));
        commit("advance");
        git("tag", "2.9/v0.4.2+stage1");
        rejected("2.9/v0.4.2+stage1", "public baseline");
    }

    @Test void explicitBranchTracksMustAgreeWithBootstrap() throws Exception {
        for (String branch : List.of("2.10", "dev/2.9.3"))
            assertThrows(IllegalArgumentException.class, () -> VersionRules.taskForBranch("2.9", branch), branch);
        for (String branch : List.of("2.9", "dev/2.9", "feature/unrelated"))
            assertEquals("", VersionRules.taskForBranch("2.9", branch), branch);

        git("switch", "-c", "dev/2.10-task");
        rejected("", "compatibility track");
        git("switch", "--detach");
        assertEquals("2.9/v0.4.1+dev0", devVersion());
    }

    @Test void releaseTagsMustAdvanceAndPointToCleanHead() throws Exception {
        git("tag", "2.9/v0.4.2-beta1");
        assertEquals("2.9-0.4.2-beta1", version("2.9/v0.4.2-beta1"));
        commit("later");
        rejected("2.9/v0.4.2-beta1", "point to HEAD");
        git("tag", "2.9/v0.4.2-pre2");
        rejected("2.9/v0.4.2-pre2", "backwards");
        git("tag", "2.9/v0.4.2-rc1");
        String clean = version("");
        Files.writeString(directory.resolve("untracked.txt"), "dirty");
        rejected("2.9/v0.4.2-rc1", "clean worktree");
        assertFalse(VersionRules.parse(clean).isDirty());
        assertTrue(VersionRules.parse(version("")).isDirty());
    }
}
