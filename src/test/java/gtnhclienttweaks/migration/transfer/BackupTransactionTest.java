package gtnhclienttweaks.migration.transfer;

import com.sun.nio.file.ExtendedOpenOption;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BackupTransactionTest {
    @Test void unavailableAdditionProofLeavesTheEntireGameUntouched(@TempDir Path game) throws IOException {
        Path options = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path servers = game.resolve("servers.dat");
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(options, new byte[]{2});
            tx.writeNew(servers, new ByteArrayInputStream(new byte[]{3}));
            try (var staging = Files.newDirectoryStream(ClientTweaksPaths.temp(game), "txn-*")) {
                Files.createFile(staging.iterator().next().resolve("link-check"));
            }
            assertThrows(IOException.class, () -> tx.commit(null));
            assertNull(tx.dir);
        }
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(options));
        assertFalse(Files.exists(servers));
        assertTrue(BackupCatalog.list(game).isEmpty());
    }

    @Test @EnabledOnOs(OS.WINDOWS)
    void brieflyOpenChildDoesNotLeaveAPartialWorld(@TempDir Path game) throws IOException {
        var release = Executors.newSingleThreadScheduledExecutor();
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            Files.write(tx.newTree("journeymap/data/sp/Home").resolve("map"), new byte[]{1});
            Path level = Files.write(tx.newTree("saves/Home").resolve("level.dat"), new byte[]{2});
            try (var held = FileChannel.open(level, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_DELETE)) {
                tx.commit(null, () -> release.schedule(() -> {
                    held.close();
                    return null;
                }, 100, TimeUnit.MILLISECONDS));
            }
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(game.resolve("journeymap/data/sp/Home/map")));
            assertArrayEquals(new byte[]{2}, Files.readAllBytes(game.resolve("saves/Home/level.dat")));
            assertTrue(Files.exists(tx.dir.resolve("complete")));
        } finally {
            release.shutdownNow();
        }
    }

    @Test void firstWorldMarkerFailureRollsBackSettingsBeforeAnyMove(@TempDir Path game) throws IOException {
        Path options = Files.write(game.resolve("options.txt"), new byte[]{1});
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(options, new byte[]{2});
            Files.write(tx.newTree("saves/first").resolve("level.dat"), new byte[]{3});
            assertThrows(IOException.class, () -> tx.commit(null, () -> Files.createFile(tx.dir.resolve("tree-0.starting"))));
            assertTrue(Files.exists(tx.dir.resolve("rolled-back")));
        }
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(options));
        assertFalse(Files.exists(game.resolve("saves/first")));
        assertTrue(BackupCatalog.list(game).isEmpty());
    }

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
                BackupRestore.restore(game, backup, null);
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
        BackupRestore.Result restored = BackupRestore.restore(game, backup, null);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
        BackupRestore.restore(game, restored.undoBackup(), null);
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(first));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(second));
        assertArrayEquals(new byte[]{7}, Files.readAllBytes(world));
    }

    private static void assertCorruptOriginalRejected(Path game, Path backup, Path first, Path target) throws IOException {
        Path original = backup.resolve("files").resolve(game.relativize(target));
        byte[] intact = Files.readAllBytes(original), before = Files.readAllBytes(target);
        Files.write(original, new byte[]{9});
        assertThrows(IOException.class, () -> BackupRestore.restore(game, backup, null));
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

    @Test void restoreOnlyAcceptsThePublishedPointAndItsJournal(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path point;
        try (BackupTransaction tx = new BackupTransaction(game, "import", "old instance")) {
            tx.write(target, new byte[]{2});
            tx.commit(null);
            point = tx.dir;
        }
        assertEquals("old instance", BackupCatalog.inspect(point).sourceLabel);
        assertEquals(1, BackupCatalog.inspect(point).backupBytes);
        Path root = ClientTweaksPaths.backups(game);
        Path ignored = Files.createDirectory(root.resolve("other"));
        Path nested = Files.createDirectory(point.resolve(point.getFileName()));
        Path external = Files.createDirectory(game.resolve(point.getFileName()));
        for (Path invalid : Arrays.asList(ignored, nested, external)) {
            assertFalse(BackupCatalog.contains(game, invalid));
            assertThrows(IOException.class, () -> BackupRestore.restore(game, invalid, null));
        }
        assertEquals(List.of(point), BackupCatalog.list(game));
        Path damaged = Files.createDirectory(point.resolve("rolled-back"));
        assertTrue(BackupCatalog.inspect(point).invalid);
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
        Files.delete(damaged);
        Files.write(point.resolve("changes.json"), new byte[]{1});
        assertTrue(BackupCatalog.inspect(point).invalid);
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(target));
    }

    @Test void publishedWorldNotesAndAcknowledgementTrackTheActualInterruption(@TempDir Path game) throws IOException {
        Path file = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path point;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(file, new byte[]{2});
            for (String name : List.of("moved", "uncertain", "pending"))
                Files.write(tx.newTree("saves/" + name).resolve("level.dat"), new byte[]{3});
            assertThrows(IOException.class, () -> tx.commit(null, () -> Files.createFile(tx.dir.resolve("tree-1.starting"))));
            point = tx.dir;
        }
        BackupCatalog.BackupInfo info = BackupCatalog.inspect(point);
        assertTrue(info.interrupted);
        assertEquals(BackupCatalog.InterruptedRecord.INCOMPLETE, info.notice.kind);
        assertEquals(List.of(
            L10n.tr("gtnhclienttweaks.migration.world.tree.moved", "saves/moved"),
            L10n.tr("gtnhclienttweaks.migration.world.tree.uncertain", "saves/uncertain"),
            L10n.tr("gtnhclienttweaks.migration.world.tree.pending", "saves/pending")), info.treeNotes);
        assertFalse(RecoveryNoticeState.read(game).acknowledged(info.notice));
        assertTrue(RecoveryNoticeState.pending(game).contains(BackupCatalog.InterruptedRecord.INCOMPLETE));
        RecoveryNoticeState.acknowledge(game, point, info.notice);
        assertTrue(RecoveryNoticeState.pending(game).isEmpty());
        assertTrue(RecoveryNoticeState.read(game).acknowledged(info.notice));
        Files.createFile(point.resolve("tree-1.moved"));
        assertThrows(RecoveryNoticeState.NoticeChanged.class, () -> RecoveryNoticeState.acknowledge(game, point, info.notice));
        assertFalse(RecoveryNoticeState.read(game).acknowledged(BackupCatalog.noticeSnapshot(point)));
        List<String> notes = BackupCatalog.inspect(point).treeNotes;
        BackupRestore.Result result = BackupRestore.restore(game, point, null);
        assertTrue(result.summary().endsWith(String.join(" ", notes)));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(file));
        assertEquals(BackupCatalog.InterruptedRecord.NONE, BackupCatalog.noticeSnapshot(point).kind);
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
            assertTrue(Files.isSameFile(tx.dir.resolve("proof/0"), missing));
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
            assertFalse(Files.isSameFile(tx.dir.resolve("proof/0"), newlyCreated));
        }
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(existing));
        assertArrayEquals(new byte[]{5}, Files.readAllBytes(newlyCreated));
    }

    @Test void onlyUnchangedOwnedAdditionsAreRemovedAndCanBeRestored(@TempDir Path game) throws IOException {
        Path created = game.resolve("options.txt");
        Path recreated = game.resolve("servers.dat");
        Path unknown = game.resolve("screenshots/unknown.png");
        Path deleted = game.resolve("screenshots/deleted.png");
        Path edited = game.resolve("screenshots/edited.png");
        byte[] bytes = {7, 8, 9};
        Path point;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            for (Path path : List.of(created, recreated, unknown, deleted, edited))
                tx.writeNew(path, new ByteArrayInputStream(bytes));
            tx.commit(null);
            point = tx.dir;
        }
        Files.delete(recreated);
        Files.write(recreated, bytes);
        Files.delete(point.resolve("proof/2"));
        Files.delete(deleted);
        Files.write(edited, new byte[]{1});
        BackupRestore.Result result = BackupRestore.restore(game, point, null);
        assertEquals(L10n.tr("gtnhclienttweaks.migration.backup.restored", 0, 1, 4), result.summary());
        assertTrue(Files.notExists(created));
        assertArrayEquals(bytes, Files.readAllBytes(recreated));
        assertArrayEquals(bytes, Files.readAllBytes(unknown));
        assertTrue(Files.notExists(deleted));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(edited));
        BackupRestore.restore(game, result.undoBackup(), null);
        assertArrayEquals(bytes, Files.readAllBytes(created));
        assertTrue(Files.notExists(deleted));
    }

    @Test void interruptedRemovalRequiresPositiveDeletionEvidence(@TempDir Path game) throws IOException {
        Path target = game.resolve("options.txt");
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.writeNew(target, new ByteArrayInputStream(new byte[]{7}));
            tx.commit(null);
            backup = tx.dir;
        }
        Path undo = BackupRestore.restore(game, backup, null).undoBackup();
        Files.delete(undo.resolve("removed-0"));
        Files.delete(undo.resolve("complete"));
        assertNull(BackupRestore.restore(game, undo, null).undoBackup());
        assertTrue(Files.notExists(target));
    }

    @Test void identicalReplacementAndDeletedTargetsArePreserved(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path missing = Files.write(game.resolve("servers.dat"), new byte[]{2});
        Path backup;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(target, new byte[]{3});
            tx.write(missing, new byte[]{4});
            tx.commit(null);
            backup = tx.dir;
        }
        Files.delete(missing);
        Path replacement = Files.write(game.resolve("unrelated"), new byte[]{3});
        Files.setLastModifiedTime(replacement, java.nio.file.attribute.FileTime.fromMillis(1600000000000L));
        Files.move(replacement, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertNull(BackupRestore.restore(game, backup, null).undoBackup());
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(target));
        assertTrue(Files.notExists(missing));
    }

    @Test void failedOverwritePreservesEarlierAdditionOwnership(@TempDir Path game) throws IOException {
        Path target = game.resolve("options.txt");
        Path earlier;
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.writeNew(target, new ByteArrayInputStream(new byte[]{1}));
            tx.commit(null);
            earlier = tx.dir;
        }
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(target, new byte[]{2});
            assertThrows(IOException.class, () -> tx.commit(null, () -> { throw new IOException("cancel"); }));
            assertTrue(Files.isSameFile(earlier.resolve("proof/0"), target));
        }
        BackupRestore.restore(game, earlier, null);
        assertTrue(Files.notExists(target));
    }

    @Test void rollbackDoesNotOverwriteAnUnrelatedReplacement(@TempDir Path game) throws IOException {
        Path target = Files.write(game.resolve("options.txt"), new byte[]{1});
        Path other = Files.write(game.resolve("other"), new byte[]{2});
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(target, new byte[]{2});
            assertThrows(IOException.class, () -> tx.commit(null, () -> {
                Files.move(other, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                throw new IOException("cancel");
            }));
            assertArrayEquals(new byte[]{2}, Files.readAllBytes(target));
            assertTrue(BackupCatalog.inspect(tx.dir).interrupted);
        }
    }

    @Test void damagedJournalIsVisibleButCannotAuthorizeRestore(@TempDir Path game) throws IOException {
        assertTrue(RecoveryNoticeState.pending(game).isEmpty());
        assertTrue(Files.notExists(ClientTweaksPaths.backups(game)));
        Path point = Files.createDirectories(ClientTweaksPaths.backups(game).resolve("20261231-150000-123-1.point"));
        Files.write(point.resolve("changes.json"), new byte[]{1, 2});
        assertTrue(RecoveryNoticeState.pending(game).contains(BackupCatalog.InterruptedRecord.DAMAGED));
        BackupCatalog.BackupInfo damaged = BackupCatalog.inspect(point);
        assertTrue(damaged.invalid);
        RecoveryNoticeState.acknowledge(game, point, damaged.notice);
        assertTrue(RecoveryNoticeState.pending(game).isEmpty());
        assertTrue(BackupCatalog.list(game).contains(point));
        Files.write(point.resolve("changes.json"), new byte[]{3, 4});
        assertTrue(RecoveryNoticeState.pending(game).contains(BackupCatalog.InterruptedRecord.DAMAGED));
        assertThrows(IOException.class, () -> BackupRestore.restore(game, point, null));
    }

    @Test void globalBookmarksAreIndependentOfWorldSaves(@TempDir Path game) throws IOException {
        Path path = Files.createDirectories(game.resolve("saves/NEI/global")).resolve("bookmarks.ini");
        Files.write(path, new byte[]{1});
        try (BackupTransaction tx = new BackupTransaction(game, "import")) {
            tx.write(path, new byte[]{2});
            tx.commit(null);
        }
        BackupRestore.restore(game, BackupCatalog.list(game).get(0), null);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(path));
    }
}
