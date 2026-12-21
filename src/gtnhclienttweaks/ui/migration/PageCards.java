package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.nio.file.Path;
import java.util.List;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Content for warning, backup and completion views, independent of screen geometry. */
final class PageCards {
    private PageCards() {}

    static DetailRenderer.DetailCard inWorld() {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(
            L10n.tr("gtnhclienttweaks.migration.inWorld.infoTitle"), UiChrome.ACCENT_GOLD);
        card.accentBorder = UiChrome.WARNING_EDGE;
        card.addText(L10n.tr("gtnhclienttweaks.migration.inWorld.infoDesc"), UiChrome.TEXT_SUB);
        return card;
    }

    static DetailRenderer.DetailCard warning(MigrationItem detail) {
        DetailRenderer.DetailCard warnCard = new DetailRenderer.DetailCard(name(detail), UiChrome.ACCENT_GOLD);
        warnCard.accentBorder = UiChrome.WARNING_EDGE;
        warnCard.addPath(L10n.tr("gtnhclienttweaks.migration.warning.locLabel"),
            detail.sourceRelDir, 0xa8a8a8);
        warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.riskLabel"),
            detail.risk(), UiChrome.TEXT_PRIMARY);
        warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.tipTitle"),
            L10n.tr("gtnhclienttweaks.migration.warning.tipDesc"), 0x999999);
        return warnCard;
    }

    static void restore(List<DetailRenderer.DetailCard> cards, Path backup, BackupTransaction.BackupInfo restoreInfo) {
        DetailRenderer.DetailCard restoreDetailCard = backupDetail(backup, restoreInfo);
        if (!restoreInfo.readable && restoreInfo.totalFiles() == 0) {
            restoreDetailCard.add(L10n.tr("gtnhclienttweaks.migration.restore.summaryTitle"),
                backupCardDesc(restoreInfo), UiChrome.TEXT_SUB);
        }
        DetailRenderer.DetailCard noticeCard = new DetailRenderer.DetailCard(
            L10n.tr("gtnhclienttweaks.migration.restore.noticeTitle"), UiChrome.ACCENT_GOLD);
        noticeCard.accentBorder = UiChrome.WARNING_EDGE;
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.overwriteTitle"),
            L10n.tr(restoreInfo.legacy
                ? "gtnhclienttweaks.migration.restore.legacy"
                : "gtnhclienttweaks.migration.restore.overwriteDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.cleanupTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.cleanupDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.restartTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.restartDesc"), 0xe6c87a);
        cards.add(restoreDetailCard);
        cards.add(noticeCard);
    }

    static DetailRenderer.DetailCard done(boolean exporting, ExportForm exportForm, boolean importHadWarnings,
                                    List<String> notes, Path resultDir) {
        DetailRenderer.DetailCard doneCard = new DetailRenderer.DetailCard("", UiChrome.TEXT_PRIMARY);
        doneCard.accentBorder = (!exporting && importHadWarnings) ? UiChrome.WARNING_EDGE : 0xff4f9a4f;
        if (exporting && exportForm.destination != null) {
            exportForm.fillDoneCard(doneCard);
        } else {
            if (notes != null && !notes.isEmpty()) {
                doneCard.add(L10n.tr("gtnhclienttweaks.migration.done.result"), notes.get(0), UiChrome.TEXT_PRIMARY);
                String dirStr = resultDir != null ? resultDir.toString() : "";
                for (int i = 1; i < notes.size(); i++) {
                    String noteLine = notes.get(i);
                    if (noteLine == null || noteLine.isEmpty() || noteLine.equals(dirStr)) continue;
                    doneCard.addSpaced("", noteLine, importHadWarnings ? 0xe6c87a : UiChrome.TEXT_SUB, false, 3);
                }
            }
            if (resultDir != null) {
                doneCard.addPath(L10n.tr("gtnhclienttweaks.migration.done.backupDir"),
                    resultDir.toString(), 0xa8a8a8);
            }
        }
        return doneCard;
    }

    static Row backupRow(Path p, BackupTransaction.BackupInfo info, Runnable open) {
        String cardTitle = info.interrupted
            ? L10n.tr("gtnhclienttweaks.migration.backup.pending", stamp(p)) : stamp(p);
        String opLabel = backupOpLabel(info);
        Row r = new Row(cardTitle, backupCardDesc(info),
            info.interrupted ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY,
            open);
        r.inspectKey = p.toString();
        r.framed = true;
        r.frameBorder = info.interrupted ? UiChrome.WARNING_EDGE : UiChrome.LIST_EDGE;
        r.rightMeta = info.backupBytes > 0L ? opLabel + " | " + size(info.backupBytes) : opLabel;
        r.rightMetaColor = info.interrupted ? 0xffd060 : UiChrome.ACCENT_BLUE;
        r.descColor = 0xb8b8b8;
        r.detailCard = backupDetail(p, info);
        return r;
    }
}
