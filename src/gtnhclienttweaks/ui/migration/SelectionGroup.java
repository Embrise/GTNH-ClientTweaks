package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationSelection.CountUnit;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupSummary;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Mark;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.migration.PreferenceRows.Observations;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import static gtnhclienttweaks.ui.UiChrome.*;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** One refresh's totals for the row, its ordinary-item checkbox and its detail card. */
final class SelectionGroup {
    private final List<MigrationItem> items;
    private final GroupSummary summary;
    private final Mark mark;
    private final Map<Category, Observations> retained;
    private final Observations observations = new Observations();

    SelectionGroup(List<MigrationItem> items, Map<Category, Observations> retained) {
        this.items = items;
        this.retained = retained;
        items.forEach(item -> observations.add(Observations.of(item)));
        retained.values().forEach(observations::add);
        summary = MigrationSelection.summarizeGroup(items);
        mark = summary.choice == MigrationSelection.GroupChoice.UNAVAILABLE ? null : Mark.valueOf(summary.choice.name());
    }

    Row row(String label, String desc, Runnable toggle, int failures, boolean categorySummary,
            Map<Category, String> unavailable) {
        return row(label, desc, toggle, failures, categorySummary, unavailable, null);
    }

    Row row(String label, String desc, Runnable toggle, int failures, boolean categorySummary,
            Map<Category, String> unavailable, Consumer<DetailCard> fileContents) {
        int selected = summary.selected(), manual = summary.riskCount(), pending = summary.pendingRisk;
        List<String> notes = new ArrayList<>();
        if (pending > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.group.pending", pending));
        else if (manual > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.group.confirmed", manual));
        if (failures > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.scope.failures", failures));
        String status = String.join(" | ", notes);
        Row row = new Row(label, status.isEmpty() ? desc : status, TEXT_PRIMARY, mark == null ? null : toggle);
        row.mark = mark;
        observations.mark(row);
        if (summary.displayTotal > 0 || summary.bothDefaultTotal == 0)
            row.rightMeta = summary.displaySelected + "/" + summary.displayTotal;
        if (pending > 0 || failures > 0) row.descColor = ACCENT_GOLD;

        boolean fieldCounts = summary.countUnit != CountUnit.ITEMS;
        boolean partial = fieldCounts ? summary.displaySelected > 0 && summary.displaySelected < summary.displayTotal : summary.partial();
        boolean chosen = fieldCounts ? summary.displaySelected > 0 : selected > 0;
        row.rightMetaColor = selectionColor(chosen, partial);
        DetailCard card = new DetailCard(label, row.rightMetaColor);
        card.selection = summary.displayTotal == 0 && summary.bothDefaultTotal > 0 ? null : selectionLabel(chosen, partial);
        if (!status.isEmpty()) card.addText(status, row.descColor);
        if (!items.isEmpty() && items.stream().allMatch(item -> item.category == Category.CUSTOM_CFG))
            card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"), ACCENT_GOLD);
        long totalBytes = selectedBytes(items, false);
        String totals = countText(summary);
        if (totalBytes > 0) {
            String sizeLabel = summary.countUnit == CountUnit.ITEMS ? "groupTotalSize" : "sourceFilesSize";
            totals += (totals.isEmpty() ? "" : " | ") + L10n.tr("gtnhclienttweaks.migration.detail." + sizeLabel, size(totalBytes));
        }
        if (!totals.isEmpty()) card.addText(totals, TEXT_SUB);
        observations.addTo(card);
        addContents(card, desc, categorySummary, unavailable, fileContents);
        if (manual > 0) {
            String hint = mark == null ? "riskBranchHint" : "mixedBranchHint";
            card.divide().addText(L10n.tr("gtnhclienttweaks.migration.detail." + hint), TEXT_MUTED);
        }
        if (pending > 0) addPending(card);
        row.detailCard = card;
        return row;
    }

    private static String countText(GroupSummary group) {
        if (group.displayTotal == 0 && group.bothDefaultTotal > 0) return "";
        String counts;
        if (group.countUnit == CountUnit.SETTINGS)
            counts = L10n.tr("gtnhclienttweaks.migration.diff.chosen", group.displaySelected, group.displayTotal);
        else if (group.countUnit == CountUnit.RULES)
            counts = L10n.tr("gtnhclienttweaks.migration.rules.chosen", group.displaySelected, group.displayTotal);
        else counts = itemsSelected(group.displaySelected, group.displayTotal);
        return counts;
    }

    private void addContents(DetailCard card, String desc, boolean categorySummary,
            Map<Category, String> unavailable, Consumer<DetailCard> fileContents) {
        card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), desc, TEXT_SUB);
        if (fileContents != null && summary.countUnit == CountUnit.RULES) fileContents.accept(card);
        else addDefaultContents(card, categorySummary);
        unavailable.forEach((category, reason) -> {
            Observations stats = retained.getOrDefault(category, new Observations());
            stats.annotate(card.addSelection(category.tag(), reason, TEXT_MUTED, TEXT_MUTED, false));
        });
    }

    private void addDefaultContents(DetailCard card, boolean categorySummary) {
        card.divide().addText(L10n.tr(categorySummary ? "gtnhclienttweaks.migration.detail.label.items"
            : "gtnhclienttweaks.migration.detail.label.contents"), TEXT_PRIMARY);
        if (categorySummary) {
            Map<Category, List<MigrationItem>> categories = new LinkedHashMap<>();
            for (MigrationItem item : items) {
                Category category = item.category == Category.PACK_ORDER ? Category.PACKS : item.category;
                categories.computeIfAbsent(category, c -> new ArrayList<>()).add(item);
            }
            categories.forEach((category, group) -> {
                GroupSummary categoryCounts = MigrationSelection.summarizeGroup(group);
                int chosen = categoryCounts.selected();
                boolean partial = categoryCounts.countUnit == CountUnit.ITEMS ? categoryCounts.partial()
                    : categoryCounts.displaySelected > 0 && categoryCounts.displaySelected < categoryCounts.displayTotal;
                String status = countText(categoryCounts);
                if (partial) status += " | " + selectionLabel(true, true);
                Observations stats = new Observations();
                group.forEach(item -> stats.add(Observations.of(item)));
                stats.add(retained.getOrDefault(category, new Observations()));
                stats.annotate(card.addSelection(category.tag(), status, TEXT_PRIMARY, selectionColor(chosen > 0, partial), false));
            });
        } else {
            for (int i = 0; i < Math.min(8, items.size()); i++) {
                MigrationItem item = items.get(i);
                String label = item.category == Category.WORLD ? worldName(item) : name(item);
                boolean isPath = item.category == Category.CUSTOM_CFG
                    || item.category.extra() && item.category != Category.PACK_ORDER
                    || item.category == Category.JM_MP || item.category == Category.VP_CLIENT || item.category == Category.TC_NODES;
                boolean settings = hasSettingChanges(item);
                boolean partial = settings ? item.selectedSettingCount() > 0
                    && item.selectedSettingCount() < item.offeredSettingCount() : item.partial();
                String status = itemSelection(item);
                if (summary.countUnit == CountUnit.ITEMS && settings && partial)
                    status += " | " + selectionLabel(true, true);
                Observations.of(item).annotate(card.addSelection(label, status, TEXT_PRIMARY,
                    selectionColor(item.selected(), partial), isPath));
            }
            if (items.size() > 8)
                card.addText(L10n.tr("gtnhclienttweaks.migration.group.moreItems", items.size() - 8), TEXT_MUTED);
        }
    }

    private void addPending(DetailCard card) {
        card.divide();
        int shown = 0;
        for (MigrationItem item : items) {
            if (item.empty || !item.hasRisk() || item.selected()) continue;
            if (shown == 3) {
                card.addText(L10n.tr("gtnhclienttweaks.migration.group.morePending", summary.pendingRisk - shown), TEXT_MUTED);
                break;
            }
            card.add(item.category.tag(), name(item), TEXT_PRIMARY);
            card.addText(item.risk(), TEXT_SUB);
            shown++;
        }
    }
}
