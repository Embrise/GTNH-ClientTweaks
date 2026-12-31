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
import java.util.function.BiConsumer;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import net.minecraft.client.gui.FontRenderer;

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

    void renderList(PageLayout frame, ItemList list, PageControls controls, Runnable restore,
                    BiConsumer<Path, BackupCatalog.NoticeSnapshot> acknowledge, Runnable openDirectory) {
        list.interaction = ItemList.Interaction.ENTRY;
        frame.title = L10n.tr("gtnhclienttweaks.migration.backups.title");
        frame.hint = L10n.tr(prioritize ? "gtnhclienttweaks.migration.backups.hintAttention"
            : "gtnhclienttweaks.migration.backups.hint");
        if (!entries.isEmpty()) frame.rowH = 42;
        for (BackupInfo info : entries) {
            Path path = info.path;
            Row row = PageCards.backupRow(path, info, () -> {
                offset = list.offset;
                selected = info;
                restore.run();
            });
            if (info.notice != null && info.notice.fingerprint != null) {
                String prefix = "gtnhclienttweaks.migration.recoveryNotice.";
                if (acknowledged != null && acknowledged.acknowledged(path, info.notice))
                    row.detailCard.addText(L10n.tr(prefix + "acknowledged"), UiChrome.TEXT_SUB);
                else row.detailCard.addLink("", L10n.tr(prefix + "acknowledge"), UiChrome.ACCENT_BLUE,
                    () -> acknowledge.accept(path, info.notice));
            }
            list.rows.add(row);
        }
        if (list.rows.isEmpty()) list.rows.add(new Row(L10n.tr("gtnhclienttweaks.migration.backups.emptyTitle"),
            L10n.tr("gtnhclienttweaks.migration.backups.emptyDesc"), UiChrome.TEXT_PRIMARY, null));
        if (!list.fullDetail || frame.useSidePanel)
            controls.add(frame.actionRight - 96, frame.footerY, 96, L10n.tr("gtnhclienttweaks.migration.btn.openBackups"),
                !controls.busy(), openDirectory);
    }

    void renderRestore(PageLayout frame, ItemList list, FontRenderer font, PageControls controls,
                       String currentClient, Runnable confirm) {
        frame.title = L10n.tr("gtnhclienttweaks.migration.restore.title");
        frame.hint = L10n.tr("gtnhclienttweaks.migration.restore.hint", DetailContent.stamp(selected.path), currentClient);
        PageCards.restore(frame.pageCards, selected.path, selected);
        int footer = frame.compact(font, list);
        controls.back(frame.left, footer, 76, frame.backLabel, !controls.busy());
        controls.next(frame.right - frame.nextWidth, footer, frame.nextWidth,
            L10n.tr("gtnhclienttweaks.migration.btn.confirmRestore"), !controls.busy() && !selected.invalid, confirm);
    }
    static BackupBrowser scan(Path game, boolean prioritize, String label, MigrationProgress.Listener listener)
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
