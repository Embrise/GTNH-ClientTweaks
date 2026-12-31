package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BackupTransactionTest {
    @Test void cancellationBeforePublicationAndRealMarkerFailureHaveDistinctRecovery(@TempDir Path root) throws IOException {
        for (boolean cancel : new boolean[]{true, false}) {
            Path game = Files.createDirectory(root.resolve(Boolean.toString(cancel)));
            Path options = Files.write(game.resolve("options.txt"), new byte[]{1});
            Path backup;
            try (BackupTransaction tx = new BackupTransaction(game, "import")) {
                tx.write(options, new byte[]{2});
                Files.write(tx.newTree("saves/first").resolve("level.dat"), new byte[]{3});
                Files.write(tx.newTree("saves/second").resolve("level.dat"), new byte[]{4});
                try {
                    assertThrows(IOException.class, () -> tx.commit(null, () -> {
                        if (cancel) Thread.currentThread().interrupt();
                        else Files.createFile(tx.dir.resolve("tree-1.starting"));
                    }));
                } finally {
                    Thread.interrupted();
                }
                assertFalse(Files.exists(tx.dir.resolve("complete")));
                assertFalse(Files.exists(game.resolve("saves/second")));
                assertEquals(cancel, Files.exists(tx.dir.resolve("rolled-back")));
                assertEquals(!cancel, Files.exists(game.resolve("saves/first/level.dat")));
                assertArrayEquals(new byte[]{(byte)(cancel ? 1 : 2)}, Files.readAllBytes(options));
                backup = tx.dir;
            }
            if (!cancel) {
                assertTrue(BackupCatalog.list(game).contains(backup));
                BackupRestore.restore(game, backup);
                assertArrayEquals(new byte[]{1}, Files.readAllBytes(options));
                assertArrayEquals(new byte[]{3}, Files.readAllBytes(game.resolve("saves/first/level.dat")));
            }
        }
    }

    @Test void publicationFinishesBundleDespiteLateFeedback(@TempDir Path root) throws IOException {
        for (boolean interrupt : new boolean[]{false, true}) {
            Path game = Files.createDirectory(root.resolve(Boolean.toString(interrupt)));
            Path options = Files.write(game.resolve("options.txt"), new byte[]{1});
            try (BackupTransaction tx = new BackupTransaction(game, "import")) {
                tx.write(options, new byte[]{2});
                Files.write(tx.newTree("saves/first").resolve("level.dat"), new byte[]{3});
                Files.write(tx.newTree("saves/second").resolve("level.dat"), new byte[]{4});
                java.util.concurrent.atomic.AtomicBoolean notified = new java.util.concurrent.atomic.AtomicBoolean();
                var progress = new gtnhclienttweaks.migration.MigrationProgress.Listener() {
                    @Override public void onProgress(String message) {
                        if (Files.exists(game.resolve("saves/first/level.dat")) && notified.compareAndSet(false, true)) {
                            if (interrupt) Thread.currentThread().interrupt();
                            else throw new IllegalStateException("observer failed");
                        }
                    }
                };
                try {
                    tx.commit(progress);
                    assertEquals(interrupt, Thread.interrupted());
                    assertTrue(notified.get());
                    assertArrayEquals(new byte[]{2}, Files.readAllBytes(options));
                    assertArrayEquals(new byte[]{3}, Files.readAllBytes(game.resolve("saves/first/level.dat")));
                    assertArrayEquals(new byte[]{4}, Files.readAllBytes(game.resolve("saves/second/level.dat")));
                    assertTrue(Files.exists(tx.dir.resolve("complete")));
                    assertFalse(Files.exists(tx.dir.resolve("rolled-back")));
                } finally {
                    Thread.interrupted();
                }
            }
        }
    }

    @Test void restoreKeepsLaterEditsAndCanItselfBeUndone(@TempDir Path game) throws IOException {
        Path first = Files.write(game.resolve("servers.dat"), new byte[]{1});
        Path second = Files.write(game.resolve("options.txt"), new byte[]{2});
        Path world = Files.write(Files.createDirectories(game.resolve("saves/world")).resolve("level.dat"), new byte[]{6});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(first, new byte[]{3});
            tx.write(second, new byte[]{4});
            tx.write(world, new byte[]{7});
            tx.commit(null);
            backup = tx.dir;
        }
        assertTrue(BackupCatalog.list(game).contains(backup));
        assertFalse(BackupCatalog.inspect(backup).invalid);
        assertCorruptOriginalRejected(game, backup, first, second);
        Files.write(second, new byte[]{5});
        assertCorruptOriginalRejected(game, backup, first, second); // changed target would be kept
        assertCorruptOriginalRejected(game, backup, first, world);  // protected world would be kept
        BackupRestore.RestoreResult restored = BackupRestore.restoreResult(game, backup, null);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
        BackupRestore.restore(game, restored.undoBackup);
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
        assertArrayEquals(new byte[]{7}, Files.readAllBytes(world));
    }

    private static void assertCorruptOriginalRejected(Path game, Path backup, Path first, Path target) throws IOException {
        Path original = backup.resolve("files").resolve(game.relativize(target));
        byte[] intact = Files.readAllBytes(original), before = Files.readAllBytes(target);
        Files.write(original, new byte[]{9});
        assertThrows(IOException.class, () -> BackupRestore.restoreResult(game, backup, null));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(first));
        assertArrayEquals(before, Files.readAllBytes(target));
        assertEquals(Arrays.asList(backup), BackupCatalog.list(game));
        Files.write(original, intact);
    }

    @Test void changedSecondTargetRollsBackFirstWrite(@TempDir Path root) throws IOException {
        for (boolean directory : new boolean[]{false, true}) {
            Path game = Files.createDirectory(root.resolve(Boolean.toString(directory)));
            Path first = Files.write(game.resolve("servers.dat"), new byte[]{1});
            Path second = Files.write(game.resolve("options.txt"), new byte[]{2});
            try (BackupTransaction tx = new BackupTransaction(game, "import")) {
                tx.write(first, new byte[]{3});
                tx.write(second, new byte[]{4});
                Path changed = second;
                if (directory) {
                    Files.delete(second);
                    changed = Files.createDirectory(second).resolve("unknown.bin");
                }
                Files.write(changed, new byte[]{5});
                assertThrows(IOException.class, () -> tx.commit(null));
                assertTrue(Files.exists(tx.dir.resolve("rolled-back")));
                assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
                assertArrayEquals(new byte[]{5}, Files.readAllBytes(changed));
            }
        }
    }

    @Test void selectedBackupLookupMatchesListAndPreservesMarkerPolicy(@TempDir Path game) throws IOException {
        Path managed = Files.createDirectories(ClientTweaksPaths.backups(game));
        Path legacy = Files.createDirectories(game.resolve("gtnh-migration-backups"));
        Path valid = Files.createDirectory(managed.resolve("20261230-090000-v1"));
        Files.createFile(valid.resolve("complete"));
        Path older = Files.createDirectory(legacy.resolve("20261230-090001"));
        Path legacyInCurrent = Files.createDirectory(managed.resolve("20261230-090002"));
        Path rolledBack = Files.createDirectory(managed.resolve("20261230-090003-v1"));
        Files.createFile(rolledBack.resolve("rolled-back"));
        Path brokenMarker = Files.createDirectory(managed.resolve("20261230-090004-v1"));
        Files.createDirectory(brokenMarker.resolve("rolled-back"));
        Path nested = Files.createDirectory(valid.resolve("20261230-090005-v1"));
        Path external = Files.createDirectory(game.resolve("20261230-090006-v1"));
        Path wrongName = Files.createDirectory(managed.resolve("not-a-backup"));
        Path oldRolledBack = Files.createDirectory(legacy.resolve("20261230-090007"));
        Files.createDirectory(oldRolledBack.resolve("rolled-back"));

        List<Path> listed = BackupCatalog.list(game);
        for (Path selected : Arrays.asList(valid, older, legacyInCurrent, brokenMarker)) {
            assertTrue(listed.contains(selected));
            assertTrue(BackupCatalog.contains(game, selected));
        }
        for (Path rejected : Arrays.asList(rolledBack, nested, external, wrongName, oldRolledBack)) {
            assertFalse(listed.contains(rejected));
            assertFalse(BackupCatalog.contains(game, rejected));
            assertThrows(IOException.class, () -> BackupRestore.restoreResult(game, rejected, null));
        }
        // Damaged modern markers remain visible for diagnostics, but cannot authorize restore.
        assertThrows(IOException.class, () -> BackupRestore.restoreResult(game, brokenMarker, null));
    }

    @Test void legacyRestoreProtectsWorldsButRestoresOptionsAndGlobalNei(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{7});
        Path world = Files.createDirectories(game.resolve("saves/world"));
        Files.write(world.resolve("level.dat"), new byte[]{1});
        Path backup = Files.createDirectories(game.resolve("gtnh-migration-backups/20261230-090000"));
        Files.write(backup.resolve("options.txt"), new byte[]{2});
        Path oldWorld = Files.createDirectories(backup.resolve("saves/world"));
        Files.write(oldWorld.resolve("level.dat"), new byte[]{3});
        Files.write(oldWorld.resolve("level.dat_old"), new byte[]{4});
        Files.write(Files.createDirectories(backup.resolve("saves/NEI/global")).resolve("bookmarks.ini"), new byte[]{5});

        assertTrue(BackupCatalog.contains(game, backup));
        BackupRestore.RestoreResult result = BackupRestore.restoreResult(game, backup, null);
        assertEquals(L10n.tr("gtnhclienttweaks.migration.backup.restored", 2, 0, 2), result.summary);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(world.resolve("level.dat")));
        assertTrue(Files.notExists(world.resolve("level.dat_old")));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(target));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(game.resolve("saves/NEI/global/bookmarks.ini")));
    }

    @Test void manifestBudgetIncludesOwnershipEntriesWithoutCreatingFiles() {
        int additions = MiniJson.MAX_VALUES / 5;
        Map<String, Object> meta = Map.of(
            "changes", Collections.nCopies(additions, List.of("options.txt", "-", "digest")),
            "ownedAdds", Collections.nCopies(additions, "options.txt"));
        assertThrows(IOException.class, () -> BackupTransaction.manifestBytes(meta));
    }

    @Test void completionNotesKeepPublishedPendingAndUncertainTrees(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(target, new byte[]{2});
            tx.commit(null);
            backup = tx.dir;
        }
        // Synthetic historic world publication evidence; no world directories or payloads needed.
        Path manifest = backup.resolve("manifest.json");
        Map<String, Object> fields = MiniJson.asObject(MiniJson.parseMetadata(
            new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8)));
        fields.put("worldTrees", Arrays.asList("saves/moved", "saves/uncertain", "saves/pending"));
        Files.write(manifest, MiniJson.toJson(fields, false).getBytes(StandardCharsets.UTF_8));
        Files.write(backup.resolve("manifest.sha256"), BackupTransaction.digest(manifest).getBytes(StandardCharsets.US_ASCII));
        Files.createFile(backup.resolve("tree-0.moved"));
        Files.createFile(backup.resolve("tree-1.starting"));

        List<String> notes = BackupCatalog.inspect(backup).treeNotes;
        assertEquals(3, notes.size());
        BackupRestore.RestoreResult restored = BackupRestore.restoreResult(game, backup, null);
        assertTrue(restored.summary.endsWith(String.join(" ", notes)), restored.summary);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(target));
    }

    @Test void ordinaryWritesRejectInvalidTargetsAndExplicitAdditionKeepsIdentity(@TempDir Path root) throws IOException {
        Path game = Files.createDirectory(root.resolve("game"));
        Path outside = Files.write(root.resolve("options.txt"), new byte[]{1});
        Path unsupported = Files.write(game.resolve("not-migratable.txt"), new byte[]{2});
        Path missing = game.resolve("options.txt");
        Path occupied = Files.createDirectory(game.resolve("servers.dat"));
        Path marker = Files.write(occupied.resolve("unknown.bin"), new byte[]{3});
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            for (Path rejected : Arrays.asList(outside, unsupported)) {
                assertThrows(IOException.class, () -> tx.write(rejected, new byte[]{4}));
                assertThrows(IOException.class, () -> tx.remove(rejected));
            }
            assertFalse(Files.exists(ClientTweaksPaths.temp(game)));
            for (Path rejected : Arrays.asList(missing, occupied)) {
                assertThrows(IOException.class, () -> tx.write(rejected, new byte[]{4}));
                assertThrows(IOException.class, () -> tx.remove(rejected));
            }
            tx.commit(null);
            assertNull(tx.dir);
        }
        assertTrue(Files.notExists(missing));
        assertTrue(BackupCatalog.list(game).isEmpty());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(outside));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(unsupported));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(marker));

        long modified = 1600000000000L;
        List<String> warnings = new ArrayList<>();
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.writeNew(missing, new ByteArrayInputStream(new byte[]{1}));
            tx.preserveAdditionDate(missing, modified, warnings);
            tx.commit(null);
            assertTrue(Files.isSameFile(tx.dir.resolve("added/options.txt"), missing));
            assertFalse(BackupCatalog.inspect(tx.dir).invalid);
        }
        assertTrue(warnings.isEmpty());
        assertEquals(modified, Files.getLastModifiedTime(missing).toMillis());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(missing));
    }

    @Test void explicitAdditionDoesNotReplaceExistingOrLaterCompetingFile(@TempDir Path game) throws IOException {
        Path existing = Files.write(game.resolve("options.txt"), new byte[]{3});
        Path newlyCreated = game.resolve("servers.dat");
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            assertThrows(IOException.class, () -> tx.writeNew(existing, new ByteArrayInputStream(new byte[]{4})));
            tx.writeNew(newlyCreated, new ByteArrayInputStream(new byte[]{5}));
            Files.write(newlyCreated, new byte[]{5});
            assertThrows(IOException.class, () -> tx.commit(null));
            assertTrue(Files.exists(tx.dir.resolve("rolled-back")));
            assertFalse(Files.isSameFile(tx.dir.resolve("added/servers.dat"), newlyCreated));
        }
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(existing));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(newlyCreated));
    }

    @Test void historicalManifestWithoutOwnedAdditionCanStillBeRestoredAndUndone(@TempDir Path game) throws IOException {
        byte[] contents = {7, 8, 9};
        Path target = Files.write(game.resolve("options.txt"), contents);
        Path backup = Files.createDirectories(ClientTweaksPaths.backups(game).resolve("20261230-090000-v1"));
        String manifest = "{\"formatVersion\":1,\"changes\":[[\"options.txt\",\"-\",\""
            + BackupTransaction.digest(target) + "\"]]}";
        Path metadata = Files.write(backup.resolve("manifest.json"), manifest.getBytes(StandardCharsets.UTF_8));
        Files.write(backup.resolve("manifest.sha256"), BackupTransaction.digest(metadata).getBytes(StandardCharsets.US_ASCII));
        Files.createFile(backup.resolve("complete"));

        BackupRestore.RestoreResult restored = BackupRestore.restoreResult(game, backup, null);
        assertTrue(Files.notExists(target));
        assertNotNull(restored.undoBackup);
        BackupRestore.restoreResult(game, restored.undoBackup, null);
        assertArrayEquals(contents, Files.readAllBytes(target));
    }

}
