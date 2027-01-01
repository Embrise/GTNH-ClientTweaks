package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.MigrationProgress.ImportStage;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.transfer.RecoveryNoticeState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class MigrationJobsTest {
    @Test void preparationAndCommitProgressRespectStageBoundariesAndRecovery() {
        var job = new BackgroundJob("start", listener -> null, failure -> fail(failure));
        ImportStage.PREPARE.report(job, "preparing");
        job.onProgress("bookmarks");
        var estimate = new MigrationProgress.ImportEstimate(job, 2);
        estimate.advance();
        int partial = job.progress().importEstimate;
        assertTrue(partial > ImportStage.PREPARE.percent);
        assertEquals("bookmarks", job.progress().message);
        estimate.advance();
        assertTrue(job.progress().importEstimate > partial);
        assertTrue(job.progress().importEstimate < ImportStage.VERIFY_WORLDS.percent);
        ImportStage.VERIFY_WORLDS.report(job, "checking");
        ImportStage.VERIFY_CONFLICTS.report(job, null);
        ImportStage.VERIFY_FILES.report(job, null);
        assertEquals("checking", job.progress().message);
        job.onCommitProgress("commit", 2, 3);
        int publishing = job.progress().importEstimate;
        assertTrue(publishing > ImportStage.VERIFY_FILES.percent && publishing < 100);
        job.onCommitProgress("rollback", -1, 0);
        assertEquals(publishing, job.progress().importEstimate);
        assertEquals("rollback", job.progress().commitMessage);
    }

    @Test void sourceAndPreviewArePublishedOnlyOnCompletion(@TempDir Path root) throws Exception {
        Path game = Files.createDirectories(root.resolve("instance/.minecraft"));
        Files.write(game.resolve("options.txt"), "fullscreen:true\n".getBytes(UTF_8));
        var preview = new AtomicReference<MigrationPreview>();
        Runnable scanned = MigrationJobs.scan(Mode.EXPORT, game, game, "", "2.9.3", preview::set).run(null);
        assertNull(preview.get());
        scanned.run();
        var export = preview.get();
        Path archive = ClientTweaksPaths.packages(game).resolve("test.zip");
        export.exportTo(game, archive, null, "Fixture", "2.9.3", "", export.freeze(), null);

        var selected = new AtomicReference<Path>();
        Runnable located = MigrationJobs.findSources(game, true, (found, instances) -> {
            assertNull(instances);
            assertEquals(1, found.size());
            selected.set(found.get(0).path);
        }).run(null);
        assertNull(selected.get());
        located.run();
        assertEquals(archive, selected.get());
    }

    @Test void changedNoticeAndUnavailableStorageHaveDistinctFailures(@TempDir Path game) {
        Path point = game.resolve("missing");
        var changed = MigrationJobs.acknowledge(game, point, null, state -> fail());
        assertThrows(RecoveryNoticeState.NoticeChanged.class, () -> changed.run(null));
        var unavailable = MigrationJobs.acknowledge(game.resolve("gone"), point, null, state -> fail());
        IOException wrapped = assertThrows(IOException.class, () -> unavailable.run(null));
        assertInstanceOf(IOException.class, wrapped.getCause());
    }
}
