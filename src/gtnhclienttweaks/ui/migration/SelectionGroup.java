package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Mark;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static gtnhclienttweaks.ui.UiChrome.*;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** One refresh's totals for the row, its ordinary-item checkbox and its detail card. */
final class SelectionGroup {
    private final List<MigrationItem> items;
    private final int selected, manual, pending;
    private final Mark mark;

    SelectionGroup(List<MigrationItem> items) {
        this.items = items;
        int ordinary = 0, chosen = 0, confirmed = 0;
        boolean partial = false;
        for (MigrationItem item : items) {
            if (item.risk() != null) {
                if (item.selected()) confirmed++;
            } else {
                ordinary++;
                if (item.selected()) chosen++;
                if (item.partial()) partial = true;
            }
        }
        selected = chosen + confirmed;
        manual = items.size() - ordinary;
        pending = manual - confirmed;
        mark = ordinary == 0 ? null : chosen == 0 ? Mark.NONE
            : chosen == ordinary && !partial ? Mark.ALL : Mark.SOME;
    }

    void toggle() {
        for (MigrationItem item : items)
            if (item.risk() == null) item.choose(mark != Mark.ALL);
    }

    Row row(String label, String desc, Runnable toggle, int failures, boolean categorySummary,
            Map<Category, String> unavailable) {
        List<String> notes = new ArrayList<>();
        if (pending > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.group.pending", pending));
        else if (manual > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.group.confirmed", manual));
        if (failures > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.scope.failures", failures));
        String status = String.join(" | ", notes);
        Row row = new Row(label, status.isEmpty() ? desc : status, TEXT_PRIMARY, mark == null ? null : toggle);
        row.mark = mark;
        row.rightMeta = selected + "/" + items.size();
        if (pending > 0 || failures > 0) row.descColor = ACCENT_GOLD;

        boolean partial = selected > 0 && (selected < items.size() || mark == Mark.SOME);
        row.rightMetaColor = selectionColor(selected > 0, partial);
        DetailCard card = new DetailCard(label, row.rightMetaColor);
        card.selection = selectionLabel(selected > 0, partial);
        if (!status.isEmpty()) card.addText(status, row.descColor);
        card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.selection"), itemsSelected(selected, items.size()),
            row.rightMetaColor);
        long totalBytes = selectedBytes(items, false);
        if (totalBytes > 0) card.addText(L10n.tr("gtnhclienttweaks.migration.detail.groupTotalSize", size(totalBytes)), TEXT_MUTED);
        addContents(card, desc, categorySummary, unavailable);
        String hint = mark == null ? "riskBranchHint" : manual > 0 ? "mixedBranchHint" : "branchHint";
        card.divide().addText(L10n.tr("gtnhclienttweaks.migration.detail." + hint), TEXT_MUTED);
        if (pending > 0) addPending(card);
        row.detailCard = card;
        return row;
    }

    private void addContents(DetailCard card, String desc, boolean categorySummary,
            Map<Category, String> unavailable) {
        card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), desc, TEXT_SUB);
        card.divide().addText(L10n.tr(categorySummary ? "gtnhclienttweaks.migration.detail.label.items"
            : "gtnhclienttweaks.migration.detail.label.contents"), TEXT_PRIMARY);
        if (categorySummary) {
            Map<Category, List<MigrationItem>> categories = new LinkedHashMap<>();
            for (MigrationItem item : items) {
                Category category = item.category == Category.PACK_ORDER ? Category.PACKS : item.category;
                categories.computeIfAbsent(category, c -> new ArrayList<>()).add(item);
            }
            categories.forEach((category, group) -> {
                int chosen = count(group), total = group.size();
                boolean partial = chosen > 0 && (chosen < total || group.stream().anyMatch(MigrationItem::partial));
                String status = itemsSelected(chosen, total);
                if (partial) status += " | " + selectionLabel(true, true);
                card.addSelection(category.tag(), status, TEXT_PRIMARY, selectionColor(chosen > 0, partial), false);
            });
        } else {
            for (int i = 0; i < Math.min(8, items.size()); i++) {
                MigrationItem item = items.get(i);
                String label = item.category == Category.WORLD ? worldName(item) : name(item);
                boolean isPath = item.category == Category.CUSTOM_CFG
                    || item.category.extra() && item.category != Category.PACK_ORDER
                    || item.category == Category.JM_MP || item.category == Category.VP_CLIENT || item.category == Category.TC_NODES;
                card.addSelection(label, itemSelection(item), TEXT_PRIMARY,
                    selectionColor(item.selected(), item.partial()), isPath);
            }
            if (items.size() > 8)
                card.addText(L10n.tr("gtnhclienttweaks.migration.group.moreItems", items.size() - 8), TEXT_MUTED);
        }
        unavailable.forEach((category, reason) ->
            card.addSelection(category.tag(), reason, TEXT_MUTED, TEXT_MUTED, false));
    }

    private void addPending(DetailCard card) {
        card.divide();
        int shown = 0;
        for (MigrationItem item : items) {
            if (item.risk() == null || item.selected()) continue;
            if (shown == 3) {
                card.addText(L10n.tr("gtnhclienttweaks.migration.group.morePending", pending - shown), TEXT_MUTED);
                break;
            }
            card.add(item.category.tag(), name(item), TEXT_PRIMARY);
            card.addText(item.risk(), TEXT_SUB);
            shown++;
        }
    }
}
