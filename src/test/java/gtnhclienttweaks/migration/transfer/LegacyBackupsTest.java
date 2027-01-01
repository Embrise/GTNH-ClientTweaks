package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.LegacyPreferences;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class LegacyBackupsTest {
    @TempDir Path game;
    private static final String POINT = "clienttweaks/backups/20260101-101010-123-89-v1";
    private static final String EARLY = "gtnh-migration-backups/20260101-101010-123-76";

    private static String digest(String text) {
        return Base64.getEncoder().encodeToString(Sha256.sha256Digest().digest(text.getBytes(UTF_8)));
    }

    private static Path put(Path dir, String name, String data) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.write(file, data.getBytes(UTF_8));
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), UTF_8);
    }

    private static void publish(Path point, List<?> changes, String... owned) throws IOException {
        Map<String,Object> data = new LinkedHashMap<>();
        data.put("formatVersion", owned.length == 0 ? 1 : 2);
        data.put("operation", "import");
        data.put("source", "GTNH");
        data.put("modVersion", "2.9-0.4.1");
        data.put("changes", changes);
        if (owned.length > 0) data.put("ownedAdds", Arrays.asList(owned));
        writeManifest(point, data);
        put(point, "complete", "");
    }

    private static void writeManifest(Path point, Map<String,Object> data) throws IOException {
        String body = MiniJson.toJson(data, false);
        put(point, "manifest.json", body);
        put(point, "manifest.sha256", digest(body));
    }

    @Test void restoresOnlyUnchangedFilesAndUndoUsesCurrentFormat() throws IOException {
        Path point = game.resolve(POINT);
        Path options = put(game, "options.txt", "installed");
        Path server = put(game, "servers.dat", "later edit");
        Path world = put(game, "saves/local/level.dat", "played");
        Path addition = put(game, "screenshots/new.png", "same");
        put(point, "files/options.txt", "original");
        put(point, "files/servers.dat", "before");
        put(point, "files/saves/local/level.dat", "before");
        publish(point, List.of(
            List.of("options.txt", digest("original"), digest("installed")),
            List.of("servers.dat", digest("before"), digest("installed")),
            List.of("saves/local/level.dat", digest("before"), digest("played")),
            List.of("screenshots/new.png", "-", digest("same"))));
        assertEquals(List.of(point), BackupCatalog.list(game));
        var info = BackupCatalog.inspect(point);
        assertTrue(info.readable);
        assertEquals(3, info.overwrittenCount);
        assertEquals(1, info.addedCount);
        assertTrue(RecoveryNoticeState.pending(game).isEmpty());
        var result = BackupRestore.restore(game, point, null);
        assertEquals(1, result.restored());
        assertEquals(3, result.kept());
        assertEquals("original", read(options));
        assertEquals("later edit", read(server));
        assertEquals("played", read(world));
        assertEquals("same", read(addition));
        assertEquals(ClientTweaksPaths.backups(game), result.undoBackup().getParent());
        BackupRestore.restore(game, result.undoBackup(), null);
        assertEquals("installed", read(options));
        assertEquals("original", read(point.resolve("files/options.txt")));
    }

    @Test void ownershipNeedsTheOriginalLinkEvenWhenContentsMatch() throws IOException {
        Path point = game.resolve(POINT);
        String owned = "screenshots/a.png", replaced = "screenshots/b.png";
        Path a = put(game, owned, "same"), b = put(game, replaced, "same");
        Files.createDirectories(point.resolve("added/screenshots"));
        Files.createLink(point.resolve("added").resolve(owned), a);
        put(point.resolve("added"), replaced, "same");
        publish(point, List.of(List.of(owned, "-", digest("same")), List.of(replaced, "-", digest("same"))), owned, replaced);
        var result = BackupRestore.restore(game, point, null);
        assertEquals(1, result.removed());
        assertEquals(1, result.kept());
        assertFalse(Files.exists(a));
        assertEquals("same", read(b));
        BackupRestore.restore(game, result.undoBackup(), null);
        assertEquals("same", read(a));
    }

    @Test void earlyBackupsCanFillGapsButNeverReplaceOrDelete() throws IOException {
        Path point = game.resolve(EARLY);
        put(point, "options.txt", "before");
        put(point, "servers.dat", "old");
        put(point, "added.tsv", digest("new") + "\tscreenshots/post.png\n");
        Path added = put(game, "screenshots/post.png", "new");
        Path current = put(game, "options.txt", "edited");
        assertTrue(BackupCatalog.list(game).contains(point));
        assertTrue(BackupCatalog.inspect(point).readable);
        var result = BackupRestore.restore(game, point, null);
        assertEquals(1, result.restored());
        assertEquals(2, result.kept());
        assertEquals("old", read(game.resolve("servers.dat")));
        assertEquals("edited", read(current));
        assertEquals("new", read(added));
        BackupRestore.restore(game, result.undoBackup(), null);
        assertFalse(Files.exists(game.resolve("servers.dat")));
        assertEquals("old", read(point.resolve("servers.dat")));
    }

    @Test void oldSettingsRestoreOnlyIfTheUpgradedCopyStillMatches() throws IOException {
        String previous = "checkUpdates=false\n", imported = "checkUpdates=true\n";
        Path point = game.resolve(POINT);
        Path old = put(game, LegacyPreferences.FILE, imported);
        Path file = put(game, ConfigStore.FILE, "updates.check=true\n");
        put(point.resolve("files"), LegacyPreferences.FILE, previous);
        publish(point, List.of(List.of(LegacyPreferences.FILE, digest(previous), digest(imported))));
        var result = BackupRestore.restore(game, point, null);
        assertEquals(1, result.restored());
        assertFalse(ConfigStore.load(file).enabled(ConfigStore.Toggle.UPDATES));
        assertEquals(imported, read(old));
        BackupRestore.restore(game, result.undoBackup(), null);
        ConfigStore.edit(file, value -> value.withHalfBase(3));
        assertEquals(1, BackupRestore.restore(game, point, null).kept());
        assertEquals(3, ConfigStore.load(file).halfBase);
    }

    @Test void interruptedRestoreNeedsEvidenceAndDoesNotCompleteOldRecord() throws IOException {
        Path point = game.resolve(POINT);
        Path options = put(game, "options.txt", "installed");
        Path world = put(game, "saves/local/level.dat", "played");
        put(point, "files/options.txt", "before");
        put(point, "files/servers.dat", "removed");
        put(point, "tree-0.starting", "");
        Map<String,Object> data = new LinkedHashMap<>();
        data.put("formatVersion", 1);
        data.put("modVersion", "2.9-0.4.1");
        data.put("operation", "restore");
        data.put("changes", List.of(List.of("options.txt", digest("before"), digest("installed")),
            List.of("servers.dat", digest("removed"), "-")));
        data.put("worldTrees", List.of("saves/local"));
        writeManifest(point, data);
        var info = BackupCatalog.inspect(point);
        assertTrue(info.interrupted);
        assertEquals(1, info.treeNotes.size());
        assertTrue(RecoveryNoticeState.pending(game).isEmpty());
        var result = BackupRestore.restore(game, point, null);
        assertEquals(1, result.restored());
        assertEquals(1, result.kept());
        assertEquals("before", read(options));
        assertEquals("played", read(world));
        assertFalse(Files.exists(game.resolve("servers.dat")));
        assertFalse(Files.exists(point.resolve("complete")));
        put(point, "complete", "");
        assertEquals(1, BackupRestore.restore(game, point, null).restored());
        assertEquals("removed", read(game.resolve("servers.dat")));
    }

    @Test void changedManifestCancelsStagedWrites() throws IOException {
        Path point = game.resolve(POINT);
        Path file = put(game, "options.txt", "now");
        put(point, "files/options.txt", "old");
        publish(point, List.of(List.of("options.txt", digest("old"), digest("now"))));
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, message ->
            assertDoesNotThrow(() -> put(point, "manifest.sha256", "changed"))));
        assertEquals("now", read(file));
        assertEquals(List.of(point), BackupCatalog.list(game));
    }

    @Test void damageTraversalOrForeignPointsCannotWriteAnything() throws IOException {
        Path file = put(game, "options.txt", "now");
        Path point = game.resolve(POINT);
        var row = List.of("options.txt", digest("old"), digest("now"));
        publish(point, List.of(row));
        put(point, "files/options.txt", "corrupt");
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
        put(point, "files/options.txt", "old");
        put(point, "manifest.sha256", "bad");
        assertTrue(BackupCatalog.inspect(point).invalid);
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
        for (String name : List.of("../options.txt", "mods/other.jar", "options.txt", ConfigStore.FILE)) {
            publish(point, List.of(row, List.of(name, "-", digest("now"))));
            assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
        }
        publish(point, List.of(row));
        assertThrows(IOException.class, () -> BackupRestore.restore(game.resolve("different"), point, null));
        Files.createFile(point.resolve("rolled-back"));
        assertFalse(BackupCatalog.list(game).contains(point));
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
        assertEquals("now", read(file));
        assertFalse(Files.exists(ClientTweaksPaths.backups(game)));
    }
}
