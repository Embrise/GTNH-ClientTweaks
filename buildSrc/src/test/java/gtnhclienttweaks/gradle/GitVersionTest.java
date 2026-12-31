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

    private void git(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=Version Test",
            "-c", "user.email=test@example.invalid", "-c", "core.hooksPath=.git/no-hooks"));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
        builder.environment().keySet().removeIf(key -> key.startsWith("GIT_"));
        builder.environment().put("GIT_CONFIG_GLOBAL", directory.resolve(".git/no-global-config").toString());
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        Process process = builder.start();
        String log = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), log);
    }

    private void commit(String message) throws Exception {
        git("commit", "--allow-empty", "-m", message);
    }

    private String version(String tag) {
        return GitVersion.resolve(directory.toFile(), "2.9-0.4.1", tag);
    }

    private void rejected(String tag, String reason) {
        GradleException error = assertThrows(GradleException.class, () -> version(tag));
        assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    @Test void proposedTagIsReservedEvenBeforeTheRemoteCheck() throws Exception {
        String tag = "2.9/v0.4.2";
        git("tag", tag);
        GradleException error = assertThrows(GradleException.class,
            () -> ReleaseCheck.verify(tag, directory.toFile(), false));
        assertTrue(error.getMessage().contains("Local tag already exists"));
        assertEquals("2.9-0.4.2", version(tag));
    }

    @Test void ordinaryTagAndEveryRevisionMustBeReachable() throws Exception {
        git("tag", "-a", "2.9-v0.4.2", "-m", "historical release");
        git("switch", "-c", "revision");
        commit("first revision");
        git("tag", "2.9/v0.4.2+rev1");
        assertEquals("2.9-0.4.2+rev1", version("2.9/v0.4.2+rev1"));
        git("switch", "main");
        git("merge", "--no-ff", "revision", "-m", "second revision");
        git("tag", "2.9/v0.4.2+rev2");
        assertEquals("2.9-0.4.2+rev2", version("2.9/v0.4.2+rev2"));
        assertTrue(version("").startsWith("2.9-0.4.2+rev2+dev0.UTC8."));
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

    @Test void unmergedTagsReserveNamesButCannotSupplyARevision() throws Exception {
        git("tag", "2.9/v0.4.2");
        git("switch", "-c", "other");
        commit("unmerged");
        git("tag", "2.9/v0.4.2+rev1");
        git("tag", "2.9-v0.4.3-beta1");
        git("switch", "main");
        assertTrue(version("").startsWith("2.9-0.4.2+dev0.UTC8."));
        git("tag", "2.9/v0.4.2+rev2");
        rejected("2.9/v0.4.2+rev2", "preceding revision");
        git("tag", "2.9/v0.4.3-beta1");
        rejected("2.9/v0.4.3-beta1", "Version already has a tag");
    }

    @Test void stagesKeepTheirBaselineAndDevelopmentUsesTheNearestTag() throws Exception {
        git("switch", "-c", "dev/2.9-config-editor");
        assertTrue(version("").startsWith("2.9-0.4.1+dev.config-editor.0.UTC8."));
        git("tag", "2.9/v0.4.1+stage1");
        assertEquals("2.9-0.4.1+stage1", version("2.9/v0.4.1+stage1"));
        git("tag", "2.9/v0.4.1+stage2");
        git("tag", "2.10/v9.9.9");
        assertTrue(version("").startsWith("2.9-0.4.1+stage2+dev.config-editor.0.UTC8."));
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
        assertTrue(version("").startsWith("2.9-0.4.1+dev0.UTC8."));
    }

    @Test void releaseTagsMustAdvanceAndPointToCleanHead() throws Exception {
        git("tag", "2.9/v0.4.2-beta1");
        assertEquals("2.9-0.4.2-beta1", version("2.9/v0.4.2-beta1"));
        commit("later");
        rejected("2.9/v0.4.2-beta1", "point to HEAD");
        git("tag", "2.9/v0.4.2-pre2");
        rejected("2.9/v0.4.2-pre2", "backwards");
        git("tag", "2.9/v0.4.2-rc1");
        Files.writeString(directory.resolve("untracked.txt"), "dirty");
        rejected("2.9/v0.4.2-rc1", "clean worktree");
        assertTrue(version("").endsWith(".dirty"));
    }
}
