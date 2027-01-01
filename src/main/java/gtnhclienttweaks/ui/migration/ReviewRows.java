package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.settings.ResourcePackOrder;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** All displayed counts and rows belong to the same frozen plan. */
final class ReviewRows {
    private final List<Row> rows;

    ReviewRows(List<Row> rows) {
        this.rows = rows;
    }

    void render(MigrationPlan plan, boolean exporting) {
        if (!exporting) {
            String title = tr("plan.title");
            String summary = selectionLabel(plan.summary, true);
            DetailRenderer.DetailCard summaryCard = new DetailRenderer.DetailCard(title, UiChrome.TEXT_PRIMARY)
                .addText(summary, UiChrome.TEXT_SUB);
            PreferenceRows.Observations stats = new PreferenceRows.Observations();
            stats.skipped = plan.skipped;
            stats.addTo(summaryCard);
            if (plan.skippedUnwritten > 0)
                summaryCard.addText(tr("plan.skippedUnwritten", plan.skippedUnwritten), UiChrome.TEXT_SUB);
            rows.add(row("review:summary", title, summary, summaryCard));
            if (plan.hasWorlds()) {
                String worldTitle = tr("world.copyTitle");
                rows.add(row("review:worldPolicy", worldTitle, tr("world.copyCompact"),
                    new DetailRenderer.DetailCard(worldTitle, UiChrome.TEXT_PRIMARY)
                        .addText(tr("world.copyHint"), UiChrome.TEXT_SUB)));
            }
        }
        Map<Category, List<MigrationItem>> byCategory = new EnumMap<>(Category.class);
        for (MigrationItem item : plan.selection())
            byCategory.computeIfAbsent(item.category, ignored -> new ArrayList<>()).add(item);
        for (MigrationSection section : MigrationSection.values()) group(section, byCategory, plan, exporting);
    }

    private void group(MigrationSection section, Map<Category, List<MigrationItem>> byCategory,
                       MigrationPlan plan, boolean exporting) {
        List<MigrationItem> chosen = new ArrayList<>();
        for (Category cat : section.categories) chosen.addAll(byCategory.getOrDefault(cat, List.of()));
        if (chosen.isEmpty()) return;
        String title = tr("group." + section.key);
        var counts = plan.summary.group(section.categories);
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(title, UiChrome.TEXT_PRIMARY);
        card.selection = counts.selected() + "/" + counts.total();
        String riskCount = counts.confirmedRisk() == 0 ? "" : tr("group.confirmed", counts.confirmedRisk());
        Row group = row("review:group:" + section.key, title,
            groupLabel(counts) + (riskCount.isEmpty() ? "" : " | " + riskCount), card);
        if (!riskCount.isEmpty()) card.addText(riskCount, UiChrome.ACCENT_GOLD);
        if (section.categories.size() > 1) {
            for (Category cat : section.categories) {
                if (!byCategory.containsKey(cat)) continue;
                var category = plan.summary.group(List.of(cat));
                card.addFile(cat.tag(), category.selected() + "/" + category.total(),
                    UiChrome.TEXT_PRIMARY, selectionColor(true, category.partial()));
            }
        }
        if (!exporting && section == MigrationSection.RULES) card.addText(tr("customCfg.spNotice"), UiChrome.ACCENT_GOLD);
        group.children = entries -> {
            SettingRows settings = new SettingRows(entries, exporting);
            for (MigrationItem it : chosen) {
                if (hasSettingChanges(it)) settings.add(it);
                else entries.add(object(it, plan.selection(), exporting));
            }
        };
        rows.add(group);
    }

    private static Row object(MigrationItem it, List<MigrationItem> selection, boolean exporting) {
        String title = it.category == Category.WORLD ? worldName(it) : name(it);
        String location = it.category == Category.SERVERS_DAT ? it.sourceKey : it.sourceRelDir;
        String key = "review:object:" + it.category + ":" + it.sourceRelDir + ":" + it.sourceKey + (it.category == Category.SERVERS_DAT ? ":" + it.server().index() : "");
        DetailRenderer.DetailCard detail = new DetailRenderer.DetailCard(title,
            it.hasRisk() ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY);
        detail.addPath(tr(it.category == Category.SERVERS_DAT ? "detail.label.serverAddr" : "detail.label.relPath"),
            location, UiChrome.TEXT_SUB);
        String description;
        if (it.category == Category.WORLD) {
            description = size(it.bytes());
            for (MigrationItem.Companion part : MigrationItem.Companion.values())
                if (it.includes(part)) detail.addText(companionName(part), UiChrome.TEXT_SUB);
        } else if (it.category.online()) description = onlinePolicy(it.category, exporting);
        else if (it.category.extra()) description = tr(exporting ? "review.extraExport" : "review.extraImport");
        else description = exporting ? it.detailSummary : policy(it, selection);
        if (it.hasRisk()) {
            detail.addText(it.risk(), UiChrome.ACCENT_GOLD);
            description = it.risk();
        } else if (description != null && !description.isEmpty()) detail.addText(description, UiChrome.TEXT_SUB);
        Row result = row(key, title, it.hasRisk() || it.category == Category.WORLD || it.category == Category.PACK_ORDER
            ? (description == null ? "" : description) : location, detail);
        if (it.hasRisk()) result.descColor = UiChrome.ACCENT_GOLD;
        return result;
    }

    private static Row row(String key, String title, String description, DetailRenderer.DetailCard card) {
        Row row = new Row(title, description, UiChrome.TEXT_PRIMARY, null);
        row.inspectKey = key;
        row.detailCard = card;
        return row;
    }

    private static String tr(String key, Object... args) { return L10n.tr("gtnhclienttweaks.migration." + key, args); }

    private static String policy(MigrationItem it, List<MigrationItem> items) {
        if (it.category == Category.PACK_ORDER) return ResourcePackOrder.previewPackOrder(it, items);
        if (it.importSummary() != null) return it.importSummary();
        if (it.category == Category.NEI_GLOBAL) return tr("policy.neiGlobal");
        return tr("policy.default");
    }
}
