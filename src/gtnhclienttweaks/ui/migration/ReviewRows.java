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
            else if (SettingRows.available(item, exporting)) {
                comparisons.add(item, 0, name(item), policy(item, selection), UiChrome.TEXT_PRIMARY, null);
            } else pathRows(name(item), exporting ? item.detailSummary : policy(item, selection));
        }
        for (Category cat : Category.ONLINE) {
            List<MigrationItem> records = records(items, cat);
            if (records.isEmpty()) continue;
            List<MigrationItem> chosen = records(selection, cat);
            int number = chosen.size();
            info(L10n.tr("gtnhclienttweaks.migration.review.groupCount", cat.tag(), number, records.size()),
                number == 0 ? L10n.tr("gtnhclienttweaks.migration.review.skipped") : onlinePolicy(cat, exporting));
            for (MigrationItem item : chosen) if (item.risk() != null) confirmed(item);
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
            else if (SettingRows.available(item, exporting)) {
                comparisons.add(item, 0, name(item), SelectionTree.ruleSummary(item), UiChrome.TEXT_PRIMARY, null);
            } else pathRows(name(item), SelectionTree.ruleSummary(item));
        }
        for (MigrationItem item : selection) if (item.category == Category.PACK_ORDER) {
            if (item.risk() != null) confirmed(item);
            else pathRows(name(item), exporting ? item.detailSummary : policy(item, selection));
        }
        for (Category cat : Category.values()) if (cat.extra()) {
            List<MigrationItem> group = records(items, cat);
            List<MigrationItem> chosen = records(selection, cat);
            int selected = chosen.size();
            if (selected > 0) info(
                L10n.tr("gtnhclienttweaks.migration.review.groupCount", cat.tag(), selected, group.size()),
                L10n.tr(exporting
                    ? "gtnhclienttweaks.migration.review.extraExport"
                    : "gtnhclienttweaks.migration.review.extraImport"));
            for (MigrationItem item : chosen) if (item.risk() != null) confirmed(item);
        }
    }

    private void confirmed(MigrationItem item) {
        pathRows(L10n.tr("gtnhclienttweaks.migration.review.riskItem", name(item)), item.risk());
    }

    private void info(String name, String description) {
        rows.add(new Row(name, description, UiChrome.TEXT_PRIMARY, null, "", null));
    }

    @SuppressWarnings("unchecked")
    private void pathRows(String name, String text) {
        List<String> lines = new ArrayList<>();
        for (Object line : font.func_78271_c(text, wrapW)) {
            lines.add(String.valueOf(line));
        }
        if (lines.isEmpty()) return;
        rows.add(new Row(name, lines.get(0), UiChrome.TEXT_PRIMARY, null, "", null));
        for (int i = 1; i < lines.size(); i += 2) {
            String first = lines.get(i);
            String second = (i + 1 < lines.size()) ? lines.get(i + 1) : "";
            rows.add(new Row(first, second, UiChrome.TEXT_SUB, null, "", null));
        }
    }

    private static String policy(MigrationItem it, List<MigrationItem> items) {
        if (it.category == Category.PACK_ORDER) return MigrationEngine.previewPackOrder(it, items);
        if (it.importSummary != null) return it.importSummary;
        if (it.category == Category.NEI_GLOBAL) return L10n.tr("gtnhclienttweaks.migration.policy.neiGlobal");
        return L10n.tr("gtnhclienttweaks.migration.policy.default");
    }
}
