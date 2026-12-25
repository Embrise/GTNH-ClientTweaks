package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupSummary;
import gtnhclienttweaks.migration.model.MigrationSelection.CountUnit;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Final read-only summary of a frozen plan; candidates supply only the available denominators. */
final class ReviewRows {
    private final List<Row> rows;

    ReviewRows(List<Row> rows) {
        this.rows = rows;
    }

    void render(List<MigrationItem> items, List<MigrationItem> selection, MigrationPlan plan,
                boolean exporting) {
        if (!exporting) {
            String title = tr("plan.title");
            String summary = tr("plan.summary", plan.changes, plan.skipped, plan.worlds);
            String selected = tr("status.selected", count(selection), size(selectedBytes(selection, true)));
            DetailRenderer.DetailCard summaryCard = new DetailRenderer.DetailCard(title, UiChrome.TEXT_PRIMARY)
                .addText(selected, UiChrome.TEXT_SUB)
                .addText(tr("plan.summaryNoSkipped", plan.changes, plan.worlds), UiChrome.TEXT_SUB);
            PreferenceRows.Observations stats = new PreferenceRows.Observations();
            stats.skipped = plan.skipped;
            stats.addTo(summaryCard);
            rows.add(row("review:summary", title,
                plan.changes == 0 && plan.skipped == 0 && plan.worlds == 0 ? selected : summary, summaryCard));
            if (plan.worlds > 0) {
                String worldTitle = tr("world.copyTitle");
                rows.add(row("review:worldPolicy", worldTitle, tr("world.copyCompact"),
                    new DetailRenderer.DetailCard(worldTitle, UiChrome.TEXT_PRIMARY)
                        .addText(tr("world.copyHint"), UiChrome.TEXT_SUB)));
            }
        }
        group("personal", Arrays.asList(Category.GAME, Category.KEYS), items, selection, exporting);
        group("modPrefs", Arrays.asList(Category.TWEAKS, Category.MAP_PREFS, Category.NEI_PREFS, Category.NEI_GLOBAL), items, selection, exporting);
        group("rules", Arrays.asList(Category.CUSTOM_CFG), items, selection, exporting);
        group("singleplayer", Arrays.asList(Category.WORLD), items, selection, exporting);
        group("multiplayer", Category.ONLINE, items, selection, exporting);
        group("extras", Arrays.asList(Category.PACKS, Category.PACK_ORDER, Category.SHADERS, Category.SHOTS, Category.PLANS), items, selection, exporting);
    }

    private void group(String id, List<Category> categories, List<MigrationItem> items,
            List<MigrationItem> selection, boolean exporting) {
        List<MigrationItem> candidates = new ArrayList<>(), chosen = new ArrayList<>();
        for (Category cat : categories) {
            candidates.addAll(records(items, cat));
            chosen.addAll(records(selection, cat));
        }
        if (chosen.isEmpty()) return;
        String title = id.equals("rules") ? tr("group.customCfg") : tr("group." + id);
        GroupSummary available = MigrationSelection.summarizeGroup(candidates);
        int total = frozenTotal(available, chosen);
        int selected = frozenCount(chosen, available.countUnit);
        String counts = tr(available.countUnit == CountUnit.SETTINGS ? "diff.chosen"
            : available.countUnit == CountUnit.RULES ? "rules.chosen" : "detail.itemsSelected", selected, total);
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(title, UiChrome.TEXT_PRIMARY);
        card.selection = selected + "/" + total;
        long accepted = chosen.stream().filter(MigrationItem::hasRisk).count();
        String riskCount = accepted == 0 ? "" : tr("group.confirmed", accepted);
        Row group = row("review:group:" + id, title, counts + (riskCount.isEmpty() ? "" : " | " + riskCount), card);
        if (!riskCount.isEmpty()) card.addText(riskCount, UiChrome.ACCENT_GOLD);
        for (Category cat : categories) {
            List<MigrationItem> records = records(chosen, cat);
            if (records.isEmpty()) continue;
            GroupSummary category = MigrationSelection.summarizeGroup(records(candidates, cat));
            int catSelected = frozenCount(records, category.countUnit);
            int catTotal = frozenTotal(category, records);
            if (categories.size() > 1) {
                PreferenceRows.Observations stats = new PreferenceRows.Observations();
                stats.defaults = category.bothDefaultTotal;
                stats.annotate(card.addFile(cat.tag(), catSelected + "/" + catTotal,
                    UiChrome.TEXT_PRIMARY, selectionColor(true, catSelected < catTotal)));
            }
        }
        if (!exporting && id.equals("rules")) card.addText(tr("customCfg.spNotice"), UiChrome.ACCENT_GOLD);
        group.children = entries -> {
            SettingRows settings = new SettingRows(entries, exporting);
            for (MigrationItem it : chosen) {
                if (hasSettingChanges(it)) settings.add(it);
                else entries.add(object(it, selection, exporting));
            }
        };
        rows.add(group);
    }

    /** The base denominator is independent of live choices; optional dual defaults enter it only from
     * the frozen choices, including whole settings-only items in a mixed data group. */
    private static int frozenTotal(GroupSummary available, List<MigrationItem> chosen) {
        if (available.bothDefaultTotal == 0) return available.displayTotal;
        GroupSummary frozen = MigrationSelection.summarizeGroup(chosen);
        return available.countUnit == CountUnit.ITEMS
            ? available.displayTotal - available.bothDefaultOnlySelected + frozen.bothDefaultOnlySelected
            : available.displayTotal - available.bothDefaultSelected + frozen.bothDefaultSelected;
    }

    /** The numerator always comes from the frozen plan. */
    private static int frozenCount(List<MigrationItem> chosen, CountUnit unit) {
        return unit == CountUnit.ITEMS ? chosen.size()
            : chosen.stream().mapToInt(MigrationItem::selectedSettingCount).sum();
    }

    private static Row object(MigrationItem it, List<MigrationItem> selection, boolean exporting) {
        String title = it.category == Category.WORLD ? worldName(it) : name(it);
        String location = it.category == Category.SERVERS_DAT ? it.sourceKey : it.sourceRelDir;
        String key = "review:object:" + it.category + ":" + it.sourceRelDir + ":" + it.sourceKey + ":" + it.serverIndex();
        DetailRenderer.DetailCard detail = new DetailRenderer.DetailCard(title,
            it.hasRisk() ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY);
        detail.addPath(tr(it.category == Category.SERVERS_DAT ? "detail.label.serverAddr" : "detail.label.relPath"),
            location, UiChrome.TEXT_SUB);
        String description;
        if (it.category == Category.WORLD) {
            description = size(it.bytes);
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
        if (it.category == Category.PACK_ORDER) return MigrationEngine.previewPackOrder(it, items);
        if (it.importSummary != null) return it.importSummary;
        if (it.category == Category.NEI_GLOBAL) return tr("policy.neiGlobal");
        return tr("policy.default");
    }
}
