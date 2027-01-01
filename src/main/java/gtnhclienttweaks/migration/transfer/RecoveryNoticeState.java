package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.BackupCatalog.InterruptedRecord;
import gtnhclienttweaks.migration.transfer.BackupCatalog.NoticeSnapshot;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Acknowledging a prompt only records its fingerprint in the local cache. */
public final class RecoveryNoticeState {
    private final Set<String> acknowledged;

    private RecoveryNoticeState(Set<String> acknowledged) {
        this.acknowledged = acknowledged;
    }

    private static Path directory(Path game) {
        return ClientTweaksPaths.cache(game).resolve("restore-notices");
    }

    public static RecoveryNoticeState read(Path game) {
        Set<String> known = new HashSet<>();
        try {
            Path cache = DataSource.checkedPath(game, directory(game));
            if (Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS)) {
                try (DirectoryStream<Path> entries = Files.newDirectoryStream(cache)) {
                    for (Path entry : entries) {
                        String name = entry.getFileName().toString();
                        if (name.matches("[0-9a-f]{64}") && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
                                && Files.size(entry) == 0) known.add(name);
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException unavailable) {
            known.clear();
        }
        return new RecoveryNoticeState(known);
    }

    public boolean acknowledged(NoticeSnapshot snapshot) {
        return snapshot != null && snapshot.fingerprint != null && acknowledged.contains(snapshot.fingerprint);
    }

    public static EnumSet<InterruptedRecord> pending(Path game) throws IOException {
        EnumSet<InterruptedRecord> pending = EnumSet.noneOf(InterruptedRecord.class);
        RecoveryNoticeState known = read(game);
        for (Path point : BackupCatalog.list(game)) {
            MigrationProgress.checkCancelled();
            NoticeSnapshot notice = BackupCatalog.noticeSnapshot(point);
            if (notice.kind != InterruptedRecord.NONE && !known.acknowledged(notice)) pending.add(notice.kind);
            if (pending.contains(InterruptedRecord.INCOMPLETE) && pending.contains(InterruptedRecord.DAMAGED)) break;
        }
        return pending;
    }

    public static final class NoticeChanged extends IOException {
        private NoticeChanged() { super(L10n.tr("gtnhclienttweaks.migration.recoveryNotice.ackChanged")); }
    }

    public static RecoveryNoticeState acknowledge(Path game, Path point, NoticeSnapshot expected) throws IOException {
        Path root = game.toAbsolutePath().normalize();
        Path real = root.toRealPath();
        DataSource.RootBoundary boundary = new DataSource.RootBoundary(root);
        if (expected == null || expected.fingerprint == null || !BackupCatalog.contains(root, point)) throw new NoticeChanged();
        Path cache = boundary.check(directory(root));
        Files.createDirectories(cache);
        NoticeSnapshot fresh = BackupCatalog.noticeSnapshot(boundary.check(point));
        if (fresh.kind != expected.kind || !expected.fingerprint.equals(fresh.fingerprint)
                || !root.toRealPath().equals(real)) throw new NoticeChanged();
        Path marker = boundary.check(cache.resolve(fresh.fingerprint));
        try { Files.createFile(marker); }
        catch (FileAlreadyExistsException exists) {
            if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) != 0) throw new NoticeChanged();
        }
        return read(root);
    }
}
