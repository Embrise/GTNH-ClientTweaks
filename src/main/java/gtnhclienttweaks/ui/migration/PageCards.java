package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.transfer.BackupCatalog;
import gtnhclienttweaks.ui.shared.UiChrome;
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

    static DetailRenderer.DetailCard warning(MigrationItem detail, boolean exporting) {
        DetailRenderer.DetailCard warnCard = new DetailRenderer.DetailCard(name(detail), UiChrome.ACCENT_GOLD);
        warnCard.accentBorder = UiChrome.WARNING_EDGE;
        warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.riskLabel"),
            detail.risk(), UiChrome.ACCENT_GOLD);
        String action = detail.category.online() ? onlinePolicy(detail.category, exporting)
            : detail.category == MigrationItem.Category.NEI_GLOBAL
                ? L10n.tr(exporting ? "gtnhclienttweaks.migration.detail.exportAction"
                    : "gtnhclienttweaks.migration.policy.neiGlobal") : "";
        warnCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"), action, UiChrome.TEXT_PRIMARY);
        warnCard.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"),
            detail.sourceRelDir, UiChrome.TEXT_SUB);
        if (detail.category == MigrationItem.Category.VP_CLIENT && detail.prospecting().playerUuid() != null)
            warnCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.playerUuid"),
                detail.prospecting().playerUuid(), UiChrome.TEXT_SUB);
        if (detail.detailSummary != null && !detail.detailSummary.equals(name(detail)))
            warnCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"),
                detail.detailSummary, UiChrome.TEXT_SUB);
        warnCard.divide().add(L10n.tr("gtnhclienttweaks.migration.warning.tipTitle"),
            L10n.tr("gtnhclienttweaks.migration.warning.tipDesc"), UiChrome.TEXT_SUB);
        return warnCard;
    }

    static void restore(List<DetailRenderer.DetailCard> cards, Path backup, BackupCatalog.BackupInfo restoreInfo) {
        DetailRenderer.DetailCard restoreDetailCard = backupDetail(backup, restoreInfo);
        DetailRenderer.DetailCard noticeCard = new DetailRenderer.DetailCard(
            L10n.tr("gtnhclienttweaks.migration.restore.noticeTitle"), UiChrome.ACCENT_GOLD);
        noticeCard.accentBorder = UiChrome.WARNING_EDGE;
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.overwriteTitle"),
            L10n.tr(restoreInfo.legacy
                ? "gtnhclienttweaks.migration.restore.legacy"
                : "gtnhclienttweaks.migration.restore.overwriteDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.cleanupTitle"),
            L10n.tr(restoreInfo.legacy
                ? "gtnhclienttweaks.migration.restore.legacyCleanup" : "gtnhclienttweaks.migration.restore.cleanupDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.undoTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.undoDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.restartTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.restartDesc"), 0xe6c87a);
        cards.add(restoreDetailCard);
        cards.add(noticeCard);
    }

    static DetailRenderer.DetailCard done(boolean exporting, MigrationJobs.ExportReceipt receipt, boolean importHadWarnings,
                                    List<String> notes, Path resultDir, Path restoreSource, Path restoreUndo) {
        DetailRenderer.DetailCard doneCard = new DetailRenderer.DetailCard("", UiChrome.TEXT_PRIMARY);
        doneCard.accentBorder = (!exporting && importHadWarnings) ? UiChrome.WARNING_EDGE : 0xff4f9a4f;
        if (exporting) {
            fillExportReceipt(doneCard, receipt);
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
            if (restoreSource != null) {
                doneCard.addPath(L10n.tr("gtnhclienttweaks.migration.done.restoreSourceDir"),
                    restoreSource.toString(), 0xa8a8a8);
                if (restoreUndo != null) doneCard.addPath(L10n.tr("gtnhclienttweaks.migration.done.restoreUndoDir"),
                    restoreUndo.toString(), 0xa8a8a8);
                else doneCard.addText(L10n.tr("gtnhclienttweaks.migration.done.restoreNoUndo"), UiChrome.TEXT_SUB);
            } else if (resultDir != null) {
                doneCard.addPath(L10n.tr("gtnhclienttweaks.migration.done.backupDir"),
                    resultDir.toString(), 0xa8a8a8);
            }
        }
        return doneCard;
    }

    // The startup list and its visible state share the same priority classification.
    static int backupAttentionRank(BackupCatalog.BackupInfo info) {
        if (info.invalid || !info.readable) return 1;
        return info.interrupted ? 0 : 2;
    }

    static Row backupRow(Path p, BackupCatalog.BackupInfo info, Runnable open) {
        int rank = backupAttentionRank(info);
        String cardTitle = rank == 1
            ? L10n.tr("gtnhclienttweaks.migration.backup.unverified", stamp(p))
            : rank == 0 ? L10n.tr("gtnhclienttweaks.migration.backup.pending", stamp(p)) : stamp(p);
        String opLabel = backupOpLabel(info);
        String desc = rank == 0 ? L10n.tr("gtnhclienttweaks.migration.backup.interruptedDetail")
            : backupCardDesc(info);
        Row r = new Row(cardTitle, desc, rank < 2 ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY,
            info.invalid ? null : open);
        r.inspectKey = p.toString();
        r.framed = true;
        r.frameBorder = rank < 2 ? UiChrome.WARNING_EDGE : UiChrome.LIST_EDGE;
        r.rightMeta = info.readable && !info.invalid && info.backupBytes > 0L
            ? opLabel + " | " + size(info.backupBytes) : opLabel;
        r.rightMetaColor = rank < 2 ? 0xffd060 : UiChrome.ACCENT_BLUE;
        r.descColor = 0xb8b8b8;
        r.detailCard = backupDetail(p, info);
        return r;
    }
    private static void fillExportReceipt(DetailRenderer.DetailCard card, MigrationJobs.ExportReceipt receipt) {
        Path file = receipt.file;
        String fileLine = file.getFileName().toString() + (receipt.bytes > 0L ? " (" + size(receipt.bytes) + ")" : "");
        card.add(L10n.tr("gtnhclienttweaks.migration.done.exportFile"), fileLine, UiChrome.TEXT_PRIMARY);
        if (file.getParent() != null)
            card.addPath(L10n.tr("gtnhclienttweaks.migration.done.saveDir"), file.getParent().toString(), 0xb8b8b8);
        String originTime = receipt.time.isEmpty() ? receipt.origin
            : receipt.origin.isEmpty() ? receipt.time : receipt.time + " | " + receipt.origin;
        if (!originTime.isEmpty()) card.add(L10n.tr("gtnhclienttweaks.migration.done.originTime"), originTime, UiChrome.ACCENT_BLUE);
        if (!receipt.note.isEmpty())
            card.add(L10n.tr("gtnhclienttweaks.migration.review.noteLabel"), receipt.note, 0xe6c87a);
        if (!receipt.summary.isEmpty())
            card.add(L10n.tr("gtnhclienttweaks.migration.done.contents"), receipt.summary, UiChrome.TEXT_SUB);
    }
    static void renderResult(PageLayout frame, ItemList list, net.minecraft.client.gui.FontRenderer font,
            PageControls controls, HomePage.Task task, MigrationJobs.Outcome outcome,
            java.util.function.Consumer<Path> openDirectory, Runnable home, Runnable quit) {
        boolean exporting = task == HomePage.Task.EXPORT, restoring = task == HomePage.Task.RESTORE;
        boolean restart = !exporting && (restoring ? outcome.undo != null : outcome.directory != null);
        frame.title = outcome.title;
        frame.hint = L10n.tr(exporting ? "gtnhclienttweaks.migration.done.exportHint"
            : restart ? "gtnhclienttweaks.migration.done.importHint" : "gtnhclienttweaks.migration.done.noRestartHint");
        frame.pageCards.add(done(exporting, outcome.export, outcome.warnings, outcome.notes, outcome.directory,
            restoring ? outcome.source : null, restoring ? outcome.undo : null));
        int footer = frame.compact(font, list);
        controls.back(frame.left, footer, 76, frame.backLabel, true);
        if (outcome.directory != null)
            controls.add(frame.right - 84 - 6 - 96, footer, 96, L10n.tr("gtnhclienttweaks.migration.btn.openResultDir"),
                true, () -> openDirectory.accept(outcome.directory));
        controls.add(frame.right - 84, footer, 84,
            L10n.tr(restart ? "gtnhclienttweaks.migration.btn.quitGame" : "gtnhclienttweaks.migration.btn.home"),
            true, restart ? quit : home);
    }
}
