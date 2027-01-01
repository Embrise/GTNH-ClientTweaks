package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.ClientTweaksPaths;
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
