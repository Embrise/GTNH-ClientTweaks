package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection.Preset;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.SelectionSummary;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** One scan's editable choices and the frozen plan under review. */
final class MigrationReview {
    MigrationPreview preview;
    final MigrationSelection choices;
    ModCheckRows mods;
    final SelectionView selection, inspection;
    final ExportForm form;
    private int importPathScroll;
    MigrationPlan plan;

    MigrationReview(MigrationPreview preview, Runnable redraw, LongSupplier clock) {
        this.preview = preview;
        choices = preview.choices;
        mods = new ModCheckRows(preview.mods);
        form = exporting() ? new ExportForm() : null;
        selection = new SelectionView(redraw, clock);
        inspection = new SelectionView(redraw, clock, true);
    }

    SelectionSummary summary() { return plan == null ? choices.summary() : plan.summary; }

    boolean acceptComparison(MigrationPreview result) {
        if (plan != null || !result.isComparisonOf(preview)) return false;
        preview = result;
        mods = new ModCheckRows(result.mods);
        return true;
    }

    void freeze() {
        importPathScroll = 0;
        plan = preview.freeze();
    }

    void clearPlan() {
        importPathScroll = 0;
        plan = null;
        inspection.reset();
    }

    boolean exporting() { return preview.mode() == Mode.EXPORT; }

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
        MigrationPlan.Confirmation pending = plan.pendingConfirmation();
        return pending == null ? null : pending.messageKey;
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
                         String currentLabel, Runnable refresh, Runnable compareMods, Consumer<MigrationItem> warning) {
        boolean export = exporting();
        frame.title = L10n.tr(export ? "gtnhclienttweaks.migration.select.exportTitle"
            : "gtnhclienttweaks.migration.select.importTitle");
        frame.hint = export ? L10n.tr("gtnhclienttweaks.migration.select.exportHint", currentLabel)
            : importHint(frame, font, currentLabel);
        boolean editing = list.fullDetail && !frame.useSidePanel;
        SelectionSummary stats = choices.summary();
        if (!stats.changedDefaults.isEmpty()) frame.listEnd -= 13;
        if (stats.selectedItems > 0) frame.layoutCountFooter(font, DetailContent.selectionLabel(stats, false));
        List<Row> roots = new ArrayList<>();
        SelectionTree.render(choices, roots, export, preview.coverage, refresh, warning);
        mods.select(roots, choices, refresh, compareMods);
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
        record Tool(Preset preset, String label, boolean enabled, Runnable run) {}
        List<Tool> tools = new ArrayList<>();
        for (Preset preset : Preset.values()) {
            tools.add(new Tool(preset, L10n.tr(preset.label), choices.available(preset), () -> {
                choices.apply(preset);
                refresh.run();
            }));
        }
        tools.add(new Tool(null, L10n.tr("gtnhclienttweaks.migration.preset.collapseAll"),
            selection.hasExpanded(), () -> selection.collapseAll(list)));

        int count = tools.size(), gap = 4, available = frame.innerW - (count - 1) * gap;
        int[] widths = new int[count];
        int spare = available, widest = 0;
        for (int i = 0; i < count; i++) {
            widths[i] = font.getStringWidth(tools.get(i).label()) + 6;
            widest = Math.max(widest, widths[i]);
            spare -= widths[i];
        }
        int x = frame.left;
        for (int i = 0; i < count; i++) {
            Tool tool = tools.get(i);
            int w = widest <= available / count
                ? available * (i + 1) / count - available * i / count
                : widths[i] + spare * (i + 1) / count - spare * i / count;
            GuiButton control = controls.add(x, frame.listY, w, tool.label(), !controls.busy() && tool.enabled(), tool.run());
            if (tool.preset() == Preset.ALL) controls.regularAll = control;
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
        boolean hasDefaultChanges = !plan.summary.changedDefaults.isEmpty();
        if (!export) {
            frame.layoutImportReviewFooter(font, reading, plan.required, hasDefaultChanges, reading ? DetailContent.selectionLabel(plan.summary, false) : "");
        } else {
            if (hasDefaultChanges) frame.listEnd -= 13;
            frame.layoutCountFooter(font, DetailContent.selectionLabel(plan.summary, false));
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
        new ReviewRows(roots).render(plan, export);
        if (!export) roots.addAll(Math.min(1, roots.size()), notices);
        inspection.bind(list, roots);
    }

    boolean toggleConfirmation(MigrationPlan expected, MigrationPlan.Confirmation check) {
        if (plan == null || plan != expected || !plan.required.contains(check)) return false;
        plan = plan.toggle(check);
        return true;
    }
}
