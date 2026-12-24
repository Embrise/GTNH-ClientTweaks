package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Read-only confirmation rows. Unselected records only supply group denominators. */
final class ReviewRows {
    private final List<Row> rows;
    private final FontRenderer font;
    private final int wrapW;

    ReviewRows(List<Row> rows, FontRenderer font, int width) {
        this.rows = rows;
        this.font = font;
        this.wrapW = Math.max(100, width - 36);
    }

    void render(List<MigrationItem> items, MigrationPlan plan, boolean exporting, SettingRows comparisons) {
        List<MigrationItem> selection = plan.selection();
        if (!exporting && (plan.changes > 0 || plan.skipped > 0)) {
            info(L10n.tr("gtnhclienttweaks.migration.plan.title"),
                L10n.tr("gtnhclienttweaks.migration.plan.summary", plan.changes, plan.skipped, plan.worlds));
        }
        for (MigrationItem item : selection) if (item.category.preference()) {
            if (item.risk() != null) confirmed(item);
            else if (hasSettingChanges(item)) {
                comparisons.add(item);
            } else pathRows(name(item), exporting ? item.detailSummary : policy(item, selection));
        }
        for (Category cat : Category.ONLINE) {
            List<MigrationItem> records = records(items, cat);
            if (records.isEmpty()) continue;
            List<MigrationItem> chosen = records(selection, cat);
            int number = chosen.size();
            selectedGroup(cat, chosen, records.size(),
                number == 0 ? L10n.tr("gtnhclienttweaks.migration.review.skipped") : onlinePolicy(cat, exporting));
        }
        for (MigrationItem it : records(selection, Category.WORLD)) {
            String summary = size(it.bytes);
            List<String> comps = new ArrayList<>();
            for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
                if (it.includes(part)) comps.add(companionName(part));
            }
            if (!comps.isEmpty()) summary += " | " + String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), comps);
            pathRows(worldName(it), summary);
        }
        if (!exporting && plan.worlds > 0)
            pathRows(L10n.tr("gtnhclienttweaks.migration.world.copyTitle"),
                L10n.tr("gtnhclienttweaks.migration.world.copyHint"));
        List<MigrationItem> selectedCustomCfg = records(selection, Category.CUSTOM_CFG);
        if (!exporting && !selectedCustomCfg.isEmpty()) {
            info(L10n.tr("gtnhclienttweaks.migration.customCfg.reviewTitle"),
                L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"));
        }
        for (MigrationItem item : selectedCustomCfg) {
            if (item.risk() != null) confirmed(item);
            else if (hasSettingChanges(item)) {
                comparisons.add(item);
            } else pathRows(name(item), settingSummary(item));
        }
        for (MigrationItem item : selection) if (item.category == Category.PACK_ORDER) {
            if (item.risk() != null) confirmed(item);
            else pathRows(name(item), exporting ? item.detailSummary : policy(item, selection));
        }
        for (Category cat : Category.values()) if (cat.extra()) {
            List<MigrationItem> group = records(items, cat);
            List<MigrationItem> chosen = records(selection, cat);
            int selected = chosen.size();
            if (selected > 0) selectedGroup(cat, chosen, group.size(),
                L10n.tr(exporting
                    ? "gtnhclienttweaks.migration.review.extraExport"
                    : "gtnhclienttweaks.migration.review.extraImport"));
        }
    }

    private void selectedGroup(Category category, List<MigrationItem> chosen, int total, String description) {
        Row group = new Row(L10n.tr("gtnhclienttweaks.migration.review.groupCount", category.tag(), chosen.size(), total),
            description, UiChrome.TEXT_PRIMARY, null);
        int selected = chosen.size();
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(category.tag(),
            selectionColor(selected > 0, selected > 0 && selected < total));
        card.selection = selected + " / " + total;
        card.addText(description, UiChrome.TEXT_SUB);
        group.detailCard = card;
        group.inspectKey = "review:category:" + category.name();
        List<Row> children = new ArrayList<>();
        for (MigrationItem item : chosen) {
            String location = item.category == Category.SERVERS_DAT ? item.sourceKey : item.sourceRelDir;
            String locationLabel = L10n.tr(item.category == Category.SERVERS_DAT
                ? "gtnhclienttweaks.migration.detail.label.serverAddr"
                : "gtnhclienttweaks.migration.detail.label.relPath");
            card.addPath(name(item), location, UiChrome.TEXT_PRIMARY);
            DetailRenderer.DetailCard detail = new DetailRenderer.DetailCard(name(item), UiChrome.TEXT_PRIMARY)
                .addPath(locationLabel, location, UiChrome.TEXT_SUB);
            if (item.risk() != null) {
                // Keep the original, separate risk notice in the same group, but expose its full location too.
                int first = children.size();
                pathRows(children, L10n.tr("gtnhclienttweaks.migration.review.riskItem", name(item)), item.risk());
                if (first < children.size()) children.get(first).detailCard = detail.addText(item.risk(), UiChrome.ACCENT_GOLD);
            } else {
                Row row = new Row(name(item), location, UiChrome.TEXT_PRIMARY, null);
                row.detailCard = detail;
                children.add(row);
            }
        }
        if (!children.isEmpty()) {
            // The confirmation groups were always open, with no collapse control.
            group.disclosure = ItemList.Disclosure.FIXED;
            group.children = entries -> entries.addAll(children);
        }
        rows.add(group);
    }

    private void confirmed(MigrationItem item) {
        pathRows(L10n.tr("gtnhclienttweaks.migration.review.riskItem", name(item)), item.risk());
    }

    private void info(String name, String description) {
        rows.add(new Row(name, description, UiChrome.TEXT_PRIMARY, null));
    }

    private void pathRows(String name, String text) { pathRows(rows, name, text); }

    @SuppressWarnings("unchecked")
    private void pathRows(List<Row> destination, String name, String text) {
        List<String> lines = new ArrayList<>();
        for (Object line : font.func_78271_c(text, wrapW)) {
            lines.add(String.valueOf(line));
        }
        if (lines.isEmpty()) return;
        destination.add(new Row(name, lines.get(0), UiChrome.TEXT_PRIMARY, null));
        for (int i = 1; i < lines.size(); i += 2) {
            String first = lines.get(i);
            String second = (i + 1 < lines.size()) ? lines.get(i + 1) : "";
            destination.add(new Row(first, second, UiChrome.TEXT_SUB, null));
        }
    }

    private static String policy(MigrationItem it, List<MigrationItem> items) {
        if (it.category == Category.PACK_ORDER) return MigrationEngine.previewPackOrder(it, items);
        if (it.importSummary != null) return it.importSummary;
        if (it.category == Category.NEI_GLOBAL) return L10n.tr("gtnhclienttweaks.migration.policy.neiGlobal");
        return L10n.tr("gtnhclienttweaks.migration.policy.default");
    }
}
