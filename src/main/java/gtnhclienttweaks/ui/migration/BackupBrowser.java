package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.transfer.BackupCatalog;
import gtnhclienttweaks.migration.transfer.BackupCatalog.BackupInfo;
import gtnhclienttweaks.migration.transfer.RecoveryNoticeState;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** A single background scan supplies both the backup list and its restore details. */
final class BackupBrowser {
    final List<BackupInfo> entries;
    final boolean prioritize;
    RecoveryNoticeState acknowledged;
    BackupInfo selected;
    int offset;

    private BackupBrowser(List<BackupInfo> entries, boolean prioritize, RecoveryNoticeState acknowledged) {
        this.entries = Collections.unmodifiableList(entries);
        this.prioritize = prioritize;
        this.acknowledged = acknowledged;
    }

    static BackupBrowser scan(Path game, boolean prioritize, String label, MigrationItem.ProgressListener listener)
            throws IOException {
        List<Path> paths = BackupCatalog.list(game);
        RecoveryNoticeState known = RecoveryNoticeState.read(game);
        List<BackupInfo> entries = new ArrayList<>(paths.size());
        for (Path path : paths) {
            MigrationProgress.checkCancelled();
            listener.onProgress(label, entries.size() + 1, paths.size());
            entries.add(BackupCatalog.inspect(path));
        }
        if (prioritize) entries.sort(Comparator.comparingInt(PageCards::backupAttentionRank));
        return new BackupBrowser(entries, prioritize, known);
    }
}
