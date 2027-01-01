package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.SelectionSummary;
import gtnhclienttweaks.migration.model.SelectionSummary.CountUnit;
import gtnhclienttweaks.migration.model.SelectionSummary.Group;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Mark;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.migration.PreferenceRows.Observations;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import static gtnhclienttweaks.ui.shared.UiChrome.*;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** One refresh's totals for the row, its ordinary-item checkbox and its detail card. */
final class SelectionGroup {
    private final List<MigrationItem> items;
    private final SelectionSummary totals;
    private final Group summary;
    private final Mark mark;
    private final Observations observations = new Observations();

    SelectionGroup(List<MigrationItem> items, SelectionSummary totals, Map<Category, Observations> retained) {
        this.items = items;
        items.forEach(item -> observations.add(Observations.of(item)));
        retained.values().forEach(observations::add);
        this.totals = totals;
        summary = totals.group(items.stream().map(item -> item.category).distinct().toList());
        var choice = MigrationSelection.groupChoice(items);
        mark = choice == MigrationSelection.GroupChoice.UNAVAILABLE ? null : Mark.valueOf(choice.name());
    }

    Row row(String label, String desc, Runnable toggle, int failures, boolean categorySummary,
            Map<Category, String> unavailable, Consumer<DetailCard> fileContents) {
        int pending = summary.pendingRisk(), manual = summary.confirmedRisk() + pending;
        List<String> notes = new ArrayList<>();
        if (pending > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.group.pending", pending));
        else if (manual > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.group.confirmed", manual));
        if (failures > 0) notes.add(L10n.tr("gtnhclienttweaks.migration.scope.failures", failures));
        String status = String.join(" | ", notes);
        Row row = new Row(label, status.isEmpty() ? desc : status, TEXT_PRIMARY, mark == null ? null : toggle);
        row.mark = mark;
        observations.mark(row);
        if (summary.showCount()) row.rightMeta = summary.selected() + "/" + summary.total();
        if (pending > 0 || failures > 0) row.descColor = ACCENT_GOLD;

        boolean partial = summary.partial() || summary.unit() == CountUnit.ITEMS && mark == Mark.SOME;
        boolean chosen = summary.selected() > 0;
        row.rightMetaColor = selectionColor(chosen, partial);
        DetailCard card = new DetailCard(label, row.rightMetaColor);
        card.selection = summary.showCount() ? selectionLabel(chosen, partial) : null;
        if (!status.isEmpty()) card.addText(status, row.descColor);
        if (!items.isEmpty() && items.stream().allMatch(item -> item.category == Category.CUSTOM_CFG))
            card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"), ACCENT_GOLD);
        if (summary.showCount()) card.addText(groupLabel(summary), TEXT_SUB);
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

    private void addContents(DetailCard card, String desc, boolean categorySummary,
            Map<Category, String> unavailable, Consumer<DetailCard> fileContents) {
        card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), desc, TEXT_SUB);
        if (fileContents != null && summary.unit() == CountUnit.RULES) fileContents.accept(card);
        else addDefaultContents(card, categorySummary);
        unavailable.forEach((category, reason) -> card.addSelection(category.tag(), reason, TEXT_MUTED, TEXT_MUTED, false));
    }

    private void addDefaultContents(DetailCard card, boolean categorySummary) {
        card.divide().addText(L10n.tr(categorySummary ? "gtnhclienttweaks.migration.detail.label.items"
            : "gtnhclienttweaks.migration.detail.label.contents"), TEXT_PRIMARY);
        if (categorySummary) {
            items.stream().map(item -> item.category == Category.PACK_ORDER ? Category.PACKS : item.category)
                .distinct().forEach(category -> {
                    Group counts = totals.group(category == Category.PACKS
                        ? List.of(Category.PACKS, Category.PACK_ORDER) : List.of(category));
                    String status = groupLabel(counts);
                    if (counts.partial()) status += " | " + selectionLabel(true, true);
                    if (!counts.showCount())
                        status = L10n.tr("gtnhclienttweaks.migration.diff.attention", counts.bothDefaults());
                    card.addSelection(category.tag(), status, TEXT_PRIMARY,
                        selectionColor(counts.selected() > 0, counts.partial()), false);
                });
        } else {
            for (int i = 0; i < Math.min(8, items.size()); i++) {
                MigrationItem item = items.get(i);
                String label = item.category == Category.WORLD ? worldName(item) : name(item);
                boolean isPath = item.category == Category.CUSTOM_CFG
                    || item.category.extra() && item.category != Category.PACK_ORDER
                    || item.category == Category.JM_MP || item.category == Category.VP_CLIENT || item.category == Category.TC_NODES;
                boolean settings = hasSettingChanges(item);
                boolean partial = settings ? item.settings().selectedSettingCount() > 0
                    && item.settings().selectedSettingCount() < item.settings().offeredSettingCount() : item.partial();
                String status = itemSelection(item);
                if (summary.unit() == CountUnit.ITEMS && settings && partial)
                    status += " | " + selectionLabel(true, true);
                int statusColor = selectionColor(item.selected(), partial);
                if (status.isEmpty()) {
                    status = Observations.of(item).shortAttention();
                    if (!status.isEmpty()) statusColor = ACCENT_GOLD;
                }
                card.addSelection(label, status, TEXT_PRIMARY, statusColor, isPath);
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
                card.addText(L10n.tr("gtnhclienttweaks.migration.group.morePending", summary.pendingRisk() - shown), TEXT_MUTED);
                break;
            }
            card.add(item.category.tag(), name(item), TEXT_PRIMARY);
            card.addText(item.risk(), TEXT_SUB);
            shown++;
        }
    }
}
