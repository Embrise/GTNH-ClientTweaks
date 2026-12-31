package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupCatalog;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.shared.UiChrome;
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
            L10n.tr("gtnhclienttweaks.migration.restore.overwriteDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.cleanupTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.cleanupDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.undoTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.undoDesc"), UiChrome.TEXT_SUB);
        noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.restartTitle"),
            L10n.tr("gtnhclienttweaks.migration.restore.restartDesc"), 0xe6c87a);
        cards.add(restoreDetailCard);
        cards.add(noticeCard);
    }

    private static void showResult(PageLayout frame, MigrationJobs.Outcome outcome) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", UiChrome.TEXT_PRIMARY);
        card.accentBorder = 0xff4f9a4f;
        String prefix = "gtnhclienttweaks.migration.done.";
        if (outcome instanceof MigrationJobs.Exported exported) {
            frame.title = L10n.tr(prefix + "exportTitle", exported.archive().fileCount);
            fillExportReceipt(card, exported.archive());
        } else if (outcome instanceof MigrationJobs.Imported imported) {
            var report = imported.report();
            boolean warnings = !report.warnings().isEmpty();
            if (warnings) card.accentBorder = UiChrome.WARNING_EDGE;
            String title = warnings ? "importWarnTitle" : report.filesWritten() == 0 ? "noChangeTitle" : "importTitle";
            frame.title = L10n.tr(prefix + title, report.filesWritten());
            card.add(L10n.tr(prefix + "result"), report.toSummaryText(), UiChrome.TEXT_PRIMARY);
            for (String world : report.importedWorlds()) card.addSpaced("", world, UiChrome.TEXT_SUB, false, 3);
            for (String warning : report.warnings()) card.addSpaced("", warning, 0xe6c87a, false, 3);
            if (report.backupDir() != null) card.addPath(L10n.tr(prefix + "backupDir"), report.backupDir().toString(), 0xa8a8a8);
        } else if (outcome instanceof MigrationJobs.Restored restored) {
            frame.title = L10n.tr(prefix + "restoredTitle");
            card.add(L10n.tr(prefix + "result"), restored.result().summary(), UiChrome.TEXT_PRIMARY);
            card.addPath(L10n.tr(prefix + "restoreSourceDir"), restored.source().toString(), 0xa8a8a8);
            Path undo = restored.result().undoBackup();
            if (undo != null) card.addPath(L10n.tr(prefix + "restoreUndoDir"), undo.toString(), 0xa8a8a8);
            else card.addText(L10n.tr(prefix + "restoreNoUndo"), UiChrome.TEXT_SUB);
        }
        frame.pageCards.add(card);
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
    private static void fillExportReceipt(DetailRenderer.DetailCard card, DiscoveredSource receipt) {
        Path file = receipt.path;
        String fileLine = file.getFileName().toString() + (receipt.fileSize > 0L ? " (" + size(receipt.fileSize) + ")" : "");
        card.add(L10n.tr("gtnhclienttweaks.migration.done.exportFile"), fileLine, UiChrome.TEXT_PRIMARY);
        if (file.getParent() != null)
            card.addPath(L10n.tr("gtnhclienttweaks.migration.done.saveDir"), file.getParent().toString(), 0xb8b8b8);
        String origin = SourceInfo.formatPackOrigin(receipt.modpackVersion, receipt.sourceInstance);
        String time = DetailContent.formatSourceTime(receipt);
        String originTime = origin.isEmpty() ? time : time + " | " + origin;
        if (!originTime.isEmpty()) card.add(L10n.tr("gtnhclienttweaks.migration.done.originTime"), originTime, UiChrome.ACCENT_BLUE);
        if (!receipt.note.isEmpty())
            card.add(L10n.tr("gtnhclienttweaks.migration.review.noteLabel"), receipt.note, 0xe6c87a);
        String summary = DetailContent.formatCategoryCounts(receipt.counts, 0);
        if (!summary.isEmpty())
            card.add(L10n.tr("gtnhclienttweaks.migration.done.contents"), summary, UiChrome.TEXT_SUB);
    }
    static void renderResult(PageLayout frame, ItemList list, net.minecraft.client.gui.FontRenderer font,
            PageControls controls, MigrationJobs.Outcome outcome,
            java.util.function.Consumer<Path> openDirectory, Runnable home, Runnable quit) {
        boolean restart = outcome.restart();
        frame.hint = L10n.tr(outcome instanceof MigrationJobs.Exported ? "gtnhclienttweaks.migration.done.exportHint"
            : restart ? "gtnhclienttweaks.migration.done.importHint" : "gtnhclienttweaks.migration.done.noRestartHint");
        showResult(frame, outcome);
        int footer = frame.compact(font, list);
        controls.back(frame.left, footer, 76, frame.backLabel, true);
        if (outcome.directory() != null)
            controls.add(frame.right - 84 - 6 - 96, footer, 96, L10n.tr("gtnhclienttweaks.migration.btn.openResultDir"),
                true, () -> openDirectory.accept(outcome.directory()));
        controls.add(frame.right - 84, footer, 84,
            L10n.tr(restart ? "gtnhclienttweaks.migration.btn.quitGame" : "gtnhclienttweaks.migration.btn.home"),
            true, restart ? quit : home);
    }
}
