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

    @Test void onlyDirectManagedRecordsCanBeRecovered(@TempDir Path game) throws IOException {
        Path root = Files.createDirectories(ClientTweaksPaths.backups(game));
        Path complete = Files.createDirectory(root.resolve("20261230-090000-123-1"));
        Files.createFile(complete.resolve("complete"));
        Path cancelled = Files.createDirectory(root.resolve("20261230-090000-123-2"));
        Files.createFile(cancelled.resolve("rolled-back"));
        Path damaged = Files.createDirectory(root.resolve("20261230-090000-123-3"));
        Files.createDirectory(damaged.resolve("rolled-back"));
        Path nested = Files.createDirectory(complete.resolve("20261230-090000-123-4"));
        Path external = Files.createDirectory(game.resolve("20261230-090000-123-5"));
        Path previous = Files.createDirectory(root.resolve("20261230-090000-123-6-v1"));
        Path unrelated = Files.createDirectory(root.resolve("not-a-backup"));
        Path outside = Files.createDirectories(game.resolve("gtnh-migration-backups/20261230-090000-123-7"));
        List<Path> listed = BackupCatalog.list(game);
        assertEquals(Arrays.asList(damaged, complete), listed);
        for (Path entry : listed) {
            assertTrue(BackupCatalog.contains(game, entry));
            assertTrue(BackupCatalog.inspect(entry).invalid);
            assertThrows(IOException.class, () -> BackupRestore.restore(game, entry));
        }
        for (Path entry : Arrays.asList(cancelled, nested, external, previous, unrelated, outside)) {
            assertFalse(BackupCatalog.contains(game, entry));
            assertThrows(IOException.class, () -> BackupRestore.restore(game, entry));
        }
    }

    @Test void unversionedFilesAreNeverUsedAsRestoreInput(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{7});
        Path backup = Files.createDirectories(ClientTweaksPaths.backups(game).resolve("20261230-090000-123-456"));
        Files.write(backup.resolve("options.txt"), new byte[]{1});
        Files.createFile(backup.resolve("added.tsv"));
        assertTrue(BackupCatalog.inspect(backup).invalid);
        assertThrows(IOException.class, () -> BackupRestore.restore(game, backup));
        assertArrayEquals(new byte[]{7}, Files.readAllBytes(target));
        assertTrue(Files.notExists(backup.resolve("complete")));
    }

    @Test void manifestBudgetCountsEachChangeAndTreeBeforeEncoding() {
        var change = new BackupManifest.Change(java.nio.file.Paths.get("options.txt"), "-", "digest");
        assertThrows(IOException.class, () -> BackupManifest.encode("import", "",
            Collections.nCopies(MiniJson.MAX_VALUES / 4, change), List.of()));
        assertThrows(IOException.class, () -> BackupManifest.encode("import", "",
            List.of(), Collections.nCopies(MiniJson.MAX_VALUES, "saves/test")));
    }

    private static Map<String, Object> metadata(Path backup) throws IOException {
        return MiniJson.asObject(MiniJson.parseMetadata(new String(
            Files.readAllBytes(backup.resolve("manifest.json")), StandardCharsets.UTF_8)));
    }

    private static void replaceMetadata(Path backup, Map<String, Object> fields) throws IOException {
        Path manifest = Files.write(backup.resolve("manifest.json"), MiniJson.toJson(fields, false).getBytes(StandardCharsets.UTF_8));
        Files.write(backup.resolve("manifest.sha256"), BackupTransaction.digest(manifest).getBytes(StandardCharsets.US_ASCII));
    }

    @Test void writableBackupAlwaysUsesOneSchemaIncludingUndo(@TempDir Path game) throws IOException {
        Path settings = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path addition = game.resolve("saves/NEI/global/bookmarks.ini");
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(settings, new byte[]{2});
            tx.writeNew(addition, new ByteArrayInputStream(new byte[]{3}));
            tx.commit(null);
            backup = tx.dir;
        }
        assertTrue(backup.getFileName().toString().matches("\\d{8}-\\d{6}-\\d{3}-\\d+"));
        Map<String, Object> imported = metadata(backup);
        assertEquals("3", imported.get("formatVersion").toString());
        assertFalse(imported.containsKey("ownedAdds"));
        assertTrue(BackupTransaction.digest(settings).matches("[0-9a-f]{64}"));
        assertEquals(BackupTransaction.digest(backup.resolve("manifest.json")),
            new String(Files.readAllBytes(backup.resolve("manifest.sha256")), StandardCharsets.US_ASCII));
        assertTrue(Files.isSameFile(addition, backup.resolve("added/saves/NEI/global/bookmarks.ini")));
        var result = BackupRestore.restoreResult(game, backup, null);
        assertEquals(L10n.tr("gtnhclienttweaks.migration.backup.restored", 1, 1, 0), result.summary);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(settings));
        assertTrue(Files.notExists(addition));
        Map<String, Object> undo = metadata(result.undoBackup);
        assertEquals(imported.keySet(), undo.keySet());
        assertEquals(imported.get("formatVersion"), undo.get("formatVersion"));
        assertEquals("restore", undo.get("operation"));
        BackupRestore.restore(game, result.undoBackup);
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(settings));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(addition));
    }

    @Test void malformedOrDifferentSchemaWithValidChecksumCannotChangeFiles(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(target, new byte[]{2});
            tx.commit(null);
            backup = tx.dir;
        }
        Map<String, Object> fields = metadata(backup);
        assertEquals("3", fields.get("formatVersion").toString());
        for (Object version : Arrays.asList(1, 2, 4, "3", 3.0, null)) {
            fields.put("formatVersion", version);
            replaceMetadata(backup, fields);
            assertTrue(BackupCatalog.inspect(backup).invalid);
            assertThrows(IOException.class, () -> BackupRestore.restore(game, backup));
        }
        fields.put("formatVersion", 3);
        Object producer = fields.get("modVersion");
        for (String version : Arrays.asList("0.5.0", "2.10-0.5.0", "bad")) {
            fields.put("modVersion", version);
            replaceMetadata(backup, fields);
            assertTrue(BackupCatalog.inspect(backup).invalid);
            assertThrows(IOException.class, () -> BackupRestore.restore(game, backup));
        }
        fields.put("modVersion", producer);
        String digest = BackupTransaction.digest(target);
        var row = List.of("options.txt", "-", digest);
        for (Object changes : Arrays.asList(List.of(row, row), List.of(List.of("../options.txt", "-", digest)),
                List.of(List.of("options.txt", "-", "-")), List.of(List.of("options.txt", "wrong", digest)))) {
            fields.put("changes", changes);
            replaceMetadata(backup, fields);
            assertTrue(BackupCatalog.inspect(backup).invalid);
            assertThrows(IOException.class, () -> BackupRestore.restore(game, backup));
        }
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(target));
        assertEquals(List.of(backup), BackupCatalog.list(game));
    }

    @Test void completionNotesKeepPublishedPendingAndUncertainTrees(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(target, new byte[]{2});
            tx.commit(null);
            backup = tx.dir;
        }
        Map<String, Object> fields = metadata(backup);
        fields.put("worldTrees", Arrays.asList("saves/moved", "saves/uncertain", "saves/pending"));
        replaceMetadata(backup, fields);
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
            }
            assertFalse(Files.exists(ClientTweaksPaths.temp(game)));
            for (Path rejected : Arrays.asList(missing, occupied)) {
                assertThrows(IOException.class, () -> tx.write(rejected, new byte[]{4}));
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

    @Test void failedLinkProbeStopsMixedTransactionBeforePublication(@TempDir Path game) throws IOException {
        Path existing = Files.write(game.resolve("options.txt"), new byte[]{3});
        Path absent = game.resolve("servers.dat");
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(existing, new byte[]{4});
            tx.writeNew(absent, new ByteArrayInputStream(new byte[]{5}));
            // Force link creation to fail even on a filesystem that supports hard links.
            try (var dirs = Files.newDirectoryStream(ClientTweaksPaths.temp(game), "txn-*")) {
                Files.createDirectory(dirs.iterator().next().resolve("link-check"));
            }
            assertThrows(IOException.class, () -> tx.commit(null));
            assertNull(tx.dir);
            assertTrue(Files.notExists(ClientTweaksPaths.backups(game)));
            assertArrayEquals(new byte[]{3}, Files.readAllBytes(existing));
            assertTrue(Files.notExists(absent));
        }
    }

    @Test void restoreKeepsDirectoriesThatReplacedFilesAndUndoKeepsLaterEdits(@TempDir Path game) throws IOException {
        Path edited = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path replaced = Files.write(game.resolve("servers.dat"), new byte[]{2});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(edited, new byte[]{3});
            tx.write(replaced, new byte[]{4});
            tx.commit(null);
            backup = tx.dir;
        }
        Files.delete(replaced);
        Path child = Files.write(Files.createDirectory(replaced).resolve("later.dat"), new byte[]{5});
        var result = BackupRestore.restoreResult(game, backup, null);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(edited));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(child));
        Files.write(edited, new byte[]{6});
        assertNull(BackupRestore.restoreResult(game, result.undoBackup, null).undoBackup);
        assertArrayEquals(new byte[]{6}, Files.readAllBytes(edited));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(child));
    }

    @Test void interruptedRestoreKeepsOwnershipForRetryAndSkipsIdenticalReplacement(@TempDir Path game) throws IOException {
        Path owned = game.resolve("screenshots/owned.png"), replaced = game.resolve("screenshots/replaced.png");
        byte[] contents = {1, 2, 3};
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.writeNew(owned, new ByteArrayInputStream(contents));
            tx.writeNew(replaced, new ByteArrayInputStream(contents));
            tx.commit(null);
            backup = tx.dir;
        }
        assertEquals(2, BackupCatalog.inspect(backup).addedCount);
        Files.delete(replaced);
        Files.write(replaced, contents);
        assertFalse(Files.isSameFile(replaced, backup.resolve("added/screenshots/replaced.png")));

        var failure = new IllegalStateException("Interrupted after removing the owned file");
        IOException interrupted = assertThrows(IOException.class, () -> BackupRestore.restore(game, backup, message -> {
            if (Files.notExists(owned)) throw failure;
        }));
        assertSame(failure, interrupted.getCause());
        assertTrue(Files.isSameFile(owned, backup.resolve("added/screenshots/owned.png")));
        BackupRestore.restore(game, backup);
        assertTrue(Files.notExists(owned));
        assertArrayEquals(contents, Files.readAllBytes(replaced));
    }

    @Test void missingAnchorAndInPlaceEditsAreKeptEvenDuringRecovery(@TempDir Path game) throws IOException {
        Path missing = game.resolve("screenshots/missing.png");
        Path edited = game.resolve("screenshots/edited.png");
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.writeNew(missing, new ByteArrayInputStream(new byte[]{1}));
            tx.writeNew(edited, new ByteArrayInputStream(new byte[]{2}));
            tx.commit(null);
            backup = tx.dir;
        }
        Files.delete(backup.resolve("complete"));
        Files.delete(backup.resolve("added/screenshots/missing.png"));
        Files.write(edited, new byte[]{3});
        assertTrue(Files.isSameFile(edited, backup.resolve("added/screenshots/edited.png")));
        var record = BackupCatalog.noticeSnapshot(backup);
        assertEquals(BackupCatalog.InterruptedRecord.INCOMPLETE, record.kind);
        assertTrue(BackupCatalog.inspect(backup).interrupted);
        var result = BackupRestore.restoreResult(game, backup, null);
        assertNull(result.undoBackup);
        assertEquals(L10n.tr("gtnhclienttweaks.migration.backup.restored", 0, 0, 2), result.summary);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(missing));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(edited));
        assertEquals(BackupCatalog.InterruptedRecord.NONE, BackupCatalog.noticeSnapshot(backup).kind);
    }

    @Test void changedStagedContentCannotBePublished(@TempDir Path root) throws IOException {
        for (String location : List.of("next/options.txt", "backup/files/options.txt")) {
            Path game = Files.createDirectory(root.resolve(location.substring(0, location.indexOf('/'))));
            Path settings = Files.write(game.resolve("options.txt"), new byte[]{1});
            try (BackupTransaction tx = new BackupTransaction(game, "import")) {
                tx.write(settings, new byte[]{2});
                try (var dirs = Files.newDirectoryStream(ClientTweaksPaths.temp(game), "txn-*")) {
                    Files.write(dirs.iterator().next().resolve(location), new byte[]{3});
                }
                assertThrows(IOException.class, () -> tx.commit(null));
            }
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(settings));
            assertTrue(BackupCatalog.list(game).isEmpty());
        }
    }
}
