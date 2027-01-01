package gtnhclienttweaks.migration.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class LocalPathsTest {
    @Test void checkingAMissingTargetCreatesNothingAndRejectsNonDirectoryParents(@TempDir Path root) throws IOException {
        Path game = root.resolve("game");
        Path file = game.resolve("config/prefs.cfg");
        assertEquals(file, LocalPaths.checkedPath(game, file));
        assertFalse(Files.exists(game));
        Files.createDirectory(game);
        var boundary = new LocalPaths.RootBoundary(game);
        assertEquals(file, boundary.check(file));
        assertThrows(IOException.class, () -> boundary.check(game.resolve("../other")));
        Files.createFile(game.resolve("config"));
        assertThrows(IOException.class, () -> boundary.check(file));
        assertThrows(IOException.class, () -> boundary.strictCheck(file));
    }

    @Test void observationDetectsDirectoryChangesAndCannotAuthorizeLaterReads(@TempDir Path game) throws IOException {
        for (boolean local : new boolean[]{true, false}) {
            Path directory = game.resolve(local ? "local" : "archive");
            Path file = directory.resolve("map.png");
            var absent = new LocalPaths.PathObservation(game, local);
            assertNull(absent.attributes(file));
            Files.createDirectory(directory);
            assertThrows(IOException.class, absent::finish);

            var present = new LocalPaths.PathObservation(game, local);
            assertNull(present.attributes(file));
            Files.delete(directory);
            Files.createFile(directory);
            assertThrows(IOException.class, () -> present.checkForRead(file));
            assertThrows(IOException.class, present::finish);
        }
    }
}
