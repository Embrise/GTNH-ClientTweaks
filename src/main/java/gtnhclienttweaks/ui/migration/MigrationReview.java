package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import java.util.List;
import java.util.ArrayList;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** One scan's editable choices and the frozen plan under review. */
final class MigrationReview {
    final MigrationPreview preview;
    final MigrationSelection choices;
    final ModCheckRows mods;
    final SelectionView selection, inspection;
    final ExportForm form;
    private int importPathScroll;
    final boolean recommendAvailable, worldsAvailable, ordinaryAvailable, ordinaryExclusions;
    private long statsRevision = -1;
    private FooterStats selectionStats;
    MigrationPlan plan;
    FooterStats frozenStats;

    MigrationReview(MigrationPreview preview, Runnable redraw, LongSupplier clock) {
        this.preview = preview;
        choices = new MigrationSelection(preview.items);
        mods = new ModCheckRows(preview.mods);
        form = exporting() ? new ExportForm() : null;
        selection = new SelectionView(redraw, clock);
        inspection = new SelectionView(redraw, clock, true);
        recommendAvailable = preview.items.stream().anyMatch(i -> i.recommended() && i.ordinaryAvailable());
        worldsAvailable = preview.items.stream().anyMatch(i -> i.category == Category.WORLD && !i.empty && !i.hasRisk());
        ordinaryAvailable = preview.items.stream().anyMatch(MigrationItem::ordinaryAvailable);
        ordinaryExclusions = preview.items.stream().anyMatch(i -> !i.empty && (i.hasRisk() || i.data() instanceof gtnhclienttweaks.migration.model.MigrationData.Settings settings && settings.review().legacyDefaultCount() > 0));
    }

    static final class FooterStats {
        final int count, legacySelected, legacyTotal;
        final DetailContent.SelectionCounts counts;

        FooterStats(List<MigrationItem> items) {
            counts = DetailContent.SelectionCounts.of(items);
            count = counts.selectedItems;
            legacySelected = items.stream().filter(i -> i.data() instanceof gtnhclienttweaks.migration.model.MigrationData.Settings).mapToInt(i -> i.settings().selectedSummaryLegacyCount()).sum();
            legacyTotal = items.stream().filter(i -> i.data() instanceof gtnhclienttweaks.migration.model.MigrationData.Settings).mapToInt(i -> i.settings().summaryLegacyCount()).sum();
        }
    }

    FooterStats selectionStats() {
        if (selectionStats == null || statsRevision != choices.revision()) {
            selectionStats = new FooterStats(preview.items);
            statsRevision = choices.revision();
        }
        return selectionStats;
    }

    void freeze(boolean includeMods) {
        importPathScroll = 0;
        plan = new MigrationPlan(preview.items, includeMods);
        frozenStats = new FooterStats(plan.selection());
    }

    void clearPlan() {
        importPathScroll = 0;
        plan = null;
        frozenStats = null;
    }

    boolean exporting() { return preview.mode() == MigrationPreview.Mode.EXPORT; }

    String sourceLabel() {
        var source = preview.source;
        String label = SourceInfo.formatPackOrigin(source.modpackVersion, source.sourceInstance);
        return label.isEmpty() ? source.displayName : label;
    }

    void captureScroll(PageLayout old) {
        if (old != null && old.importReviewCard != null) importPathScroll = old.importReviewCard.scrollY;
    }

    void cancelClicks() {
        selection.cancelClick();
        inspection.cancelClick();
    }

    String pendingConfirmation() {
        MigrationPlan.PendingConfirmation pending = preview.pendingConfirmation(plan);
        if (pending == MigrationPlan.PendingConfirmation.SOURCE_CLOSED) return "gtnhclienttweaks.migration.status.closeSource";
        if (pending == MigrationPlan.PendingConfirmation.MOD_RISK) return "gtnhclienttweaks.migration.status.modRisk";
        return null;
    }

    private String importHint(PageLayout frame, FontRenderer font, String to) {
        String from = sourceLabel(), key = "gtnhclienttweaks.migration.select.importHint";
        int room = frame.panelRight - frame.panelLeft - 16 - font.getStringWidth(L10n.tr(key, "", ""));
        int left = font.getStringWidth(from), right = font.getStringWidth(to);
        if (left + right <= room) return L10n.tr(key, from, to);
        int share = Math.min(left, Math.max(room / 2, room - right));
        return L10n.tr(key, UiChrome.shortenFileName(font, from, share), UiChrome.shortenFileName(font, to, room - share));
    }

    void renderSelection(PageLayout frame, ItemList list, FontRenderer font, PageControls controls,
                         String currentLabel, Runnable refresh, Consumer<MigrationItem> warning) {
        boolean export = exporting();
        frame.title = L10n.tr(export ? "gtnhclienttweaks.migration.select.exportTitle"
            : "gtnhclienttweaks.migration.select.importTitle");
        frame.hint = export ? L10n.tr("gtnhclienttweaks.migration.select.exportHint", currentLabel)
            : importHint(frame, font, currentLabel);
        boolean editing = list.fullDetail && !frame.useSidePanel;
        FooterStats stats = selectionStats();
        if (stats.legacyTotal > 0) frame.listEnd -= 13;
        if (stats.count > 0) frame.layoutCountFooter(font, stats.counts.label(false));
        List<Row> roots = new ArrayList<>();
        SelectionTree.render(choices, roots, export, preview.coverage, refresh, warning);
        mods.select(roots, export, refresh);
        selection.bind(list, roots);
        if (!editing) {
            String instructions = L10n.tr("gtnhclienttweaks.migration.select.controls");
            String guided = frame.hint + "  |  " + instructions;
            boolean combined = font.getStringWidth(guided) <= frame.panelRight - frame.panelLeft - 16;
            if (combined) frame.hint = guided;
            presetBar(frame, list, font, controls, refresh);
            frame.next = L10n.tr("gtnhclienttweaks.migration.btn.next");
            frame.listY += 24;
            if (!combined) {
                int afterNote = frame.layoutListNote(font, instructions, frame.listY, frame.innerW);
                if (afterNote + frame.rowH <= frame.listEnd) frame.listY = afterNote;
                else frame.listNoteLines.clear();
            }
        } else frame.listY += 24;
    }

    private void presetBar(PageLayout frame, ItemList list, FontRenderer font,
                           PageControls controls, Runnable refresh) {
        MigrationPlan.Preset[] presets = {MigrationPlan.Preset.RECOMMENDED, MigrationPlan.Preset.WORLDS,
            MigrationPlan.Preset.ALL, MigrationPlan.Preset.CLEAR};
        String[] keys = {"recommended", "worlds", "all", "none", "collapseAll"};
        boolean[] enabled = {recommendAvailable, worldsAvailable, ordinaryAvailable,
            selectionStats().count > 0 || mods.include, selection.hasExpanded()};
        int gap = 4, available = frame.innerW - (keys.length - 1) * gap;
        int[] widths = new int[keys.length];
        int spare = available, widest = 0;
        for (int i = 0; i < keys.length; i++) {
            keys[i] = L10n.tr("gtnhclienttweaks.migration.preset." + keys[i]);
            widths[i] = font.getStringWidth(keys[i]) + 6;
            widest = Math.max(widest, widths[i]);
            spare -= widths[i];
        }
        int x = frame.left;
        for (int i = 0; i < keys.length; i++) {
            int w = available * (i + 1) / keys.length - available * i / keys.length;
            if (widest > available / keys.length)
                w = widths[i] + spare * (i + 1) / keys.length - spare * i / keys.length;
            MigrationPlan.Preset preset = i < presets.length ? presets[i] : null;
            Runnable command = preset == null ? () -> selection.collapseAll(list) : () -> {
                if (preset != MigrationPlan.Preset.ALL) mods.include = false;
                choices.apply(preset);
                refresh.run();
            };
            GuiButton control = controls.add(x, frame.listY, w, keys[i], !controls.busy() && enabled[i], command);
            if (preset == MigrationPlan.Preset.ALL) controls.regularAll = control;
            x += w + gap;
        }
    }

    void renderWarning(PageLayout frame, ItemList list, FontRenderer font, PageControls controls, Runnable accepted) {
        MigrationItem item = choices.pendingRisk();
        frame.title = L10n.tr("gtnhclienttweaks.migration.warning.title");
        frame.hint = item.category.tag();
        frame.pageCards.add(PageCards.warning(item, exporting()));
        int footer = frame.compact(font, list);
        controls.back(frame.left, footer, 76, L10n.tr("gtnhclienttweaks.migration.btn.cancel"), !controls.busy());
        controls.next(frame.right - frame.nextWidth, footer, frame.nextWidth,
            L10n.tr("gtnhclienttweaks.migration.btn.confirmPick"), !controls.busy(), () -> {
                choices.acceptPendingRisk();
                accepted.run();
            });
    }

    void renderReview(PageLayout frame, ItemList list, FontRenderer font, PageControls controls,
                      Path game, String currentLabel, Runnable pickDestination) {
        boolean export = exporting(), reading = list.fullDetail && !frame.useSidePanel;
        frame.title = L10n.tr(export ? "gtnhclienttweaks.migration.review.exportTitle"
            : "gtnhclienttweaks.migration.review.importTitle");
        frame.hint = L10n.tr(export ? "gtnhclienttweaks.migration.review.exportHint"
            : "gtnhclienttweaks.migration.review.importHint");
        frame.next = L10n.tr(export ? "gtnhclienttweaks.migration.btn.confirmExport"
            : "gtnhclienttweaks.migration.btn.confirmImport");
        if (!export) {
            frame.layoutImportReviewFooter(font, reading, preview.requiresClosedSource(plan),
                preview.requiresModRisk(plan), plan.legacyTotal > 0, reading ? frozenStats.counts.label(false) : "");
        } else {
            if (plan.legacyTotal > 0) frame.listEnd -= 13;
            if (reading || pendingConfirmation() == null) frame.layoutCountFooter(font, frozenStats.counts.label(false));
        }
        if (export) {
            if (!reading) {
                controls.add(frame.actionRight - 8 - ExportForm.PICK_WIDTH, frame.cardTop + 7, ExportForm.PICK_WIDTH,
                    L10n.tr(form.destination == null ? "gtnhclienttweaks.migration.btn.chooseLoc"
                        : "gtnhclienttweaks.migration.btn.changeLoc"), !controls.busy(), pickDestination);
                frame.listY = form.layoutReview(font, frame.left, frame.actionRight, frame.cardTop, frame.listEnd - 30);
            }
            Row destination = new Row(L10n.tr("gtnhclienttweaks.migration.review.locLabel"),
                L10n.tr("gtnhclienttweaks.migration.review.destinationHint"), UiChrome.TEXT_PRIMARY, null);
            destination.inspectKey = "review:destination";
            destination.detailCard = form.destinationDetail();
            list.rows.add(destination);
        } else if (!reading) {
            var paths = DetailContent.importPaths(preview.source, game, sourceLabel(), currentLabel);
            paths.scrollY = importPathScroll;
            frame.layoutImportPaths(font, paths);
        }
        List<Row> roots = new ArrayList<>(list.rows), notices = new ArrayList<>();
        mods.review(notices, export, plan);
        list.rows.clear();
        if (export) roots.addAll(notices);
        new ReviewRows(roots).render(preview.items, plan.selection(), plan, export, frozenStats.counts);
        if (!export) roots.addAll(Math.min(1, roots.size()), notices);
        inspection.bind(list, roots);
    }

    boolean toggleConfirmation(MigrationPlan expected, boolean source) {
        if (plan == null || plan != expected) return false;
        if (source && preview.requiresClosedSource(plan))
            plan = plan.withConfirmations(!plan.sourceClosed, plan.modRiskAccepted);
        else if (!source && preview.requiresModRisk(plan))
            plan = plan.withConfirmations(plan.sourceClosed, !plan.modRiskAccepted);
        else return false;
        return true;
    }
}
