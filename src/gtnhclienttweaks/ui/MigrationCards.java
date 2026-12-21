package gtnhclienttweaks.ui;

import static gtnhclienttweaks.ui.MigrationDetails.*;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.MigrationBackup;
import gtnhclienttweaks.migration.MigrationItem;
import gtnhclienttweaks.ui.MigrationList.Row;
import java.nio.file.Path;
import java.util.List;

/** Content for warning, backup and completion views, independent of screen geometry. */
final class MigrationCards {
    private MigrationCards() {}

    static UiChrome.DetailCard inWorld() {
        UiChrome.DetailCard card = new UiChrome.DetailCard(
            L10n.tr("gtnhclienttweaks.migration.inWorld.infoTitle"), UiChrome.ACCENT_GOLD);
        card.accentBorder = 0xffb8862b;
        card.addText(L10n.tr("gtnhclienttweaks.migration.inWorld.infoDesc"), UiChrome.TEXT_SUB);
        return card;
    }

    static UiChrome.DetailCard warning(MigrationItem detail) {
        UiChrome.DetailCard warnCard = new UiChrome.DetailCard(name(detail), UiChrome.ACCENT_GOLD);
        warnCard.accentBorder = 0xffb8862b;
        warnCard.addPath(L10n.tr("gtnhclienttweaks.migration.warning.locLabel"),
            detail.sourceRelDir, 0xa8a8a8);
        warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.riskLabel"),
            detail.risk(), UiChrome.TEXT_PRIMARY);
        warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.tipTitle"),
            L10n.tr("gtnhclienttweaks.migration.warning.tipDesc"), 0x999999);
        return warnCard;
    }

    static void restore(List<UiChrome.DetailCard> cards, Path backup, MigrationBackup.BackupInfo restoreInfo) {
        UiChrome.DetailCard restoreDetailCard = backupDetail(backup, restoreInfo);
        if (!restoreInfo.readable && restoreInfo.totalFiles() == 0) {
            restoreDetailCard.add(L10n.tr("gtnhclienttweaks.migration.restore.summaryTitle"),
                backupCardDesc(restoreInfo), UiChrome.TEXT_SUB);
        }
        UiChrome.DetailCard noticeCard = new UiChrome.DetailCard(
            L10n.tr("gtnhclienttweaks.migration.restore.noticeTitle"), UiChrome.ACCENT_GOLD);
        noticeCard.accentBorder = 0xffb8862b;
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.overwriteTitle"),
            L10n.tr(MigrationBackup.isLegacy(backup)
                ? "gtnhclienttweaks.migration.restore.legacy"
                : "gtnhclienttweaks.migration.restore.overwriteDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.cleanupTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.cleanupDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.restartTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.restartDesc"), 0xe6c87a);
        cards.add(restoreDetailCard);
        cards.add(noticeCard);
    }

    static UiChrome.DetailCard done(boolean exporting, ExportForm exportForm, boolean importHadWarnings,
                                    List<String> notes, Path resultDir) {
        UiChrome.DetailCard doneCard = new UiChrome.DetailCard("", UiChrome.TEXT_PRIMARY);
        doneCard.accentBorder = (!exporting && importHadWarnings) ? 0xffb8862b : 0xff4f9a4f;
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

    static Row backupRow(Path p, MigrationBackup.BackupInfo info, Runnable open) {
        String cardTitle = info.interrupted
            ? L10n.tr("gtnhclienttweaks.migration.backup.pending", stamp(p)) : stamp(p);
        String opLabel = backupOpLabel(info);
        Row r = new Row(cardTitle, backupCardDesc(info),
            info.interrupted ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY,
            open, "", null);
        r.inspectKey = p.toString();
        r.framed = true;
        r.frameBorder = info.interrupted ? 0xffb8862b : 0xff3e3e3e;
        r.rightMeta = info.backupBytes > 0L ? opLabel + " | " + size(info.backupBytes) : opLabel;
        r.rightMetaColor = info.interrupted ? 0xffd060 : 0x7ec8e3;
        r.descColor = 0xb8b8b8;
        r.detailCard = backupDetail(p, info);
        return r;
    }
}
