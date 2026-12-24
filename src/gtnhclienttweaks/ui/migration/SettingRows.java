package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.List;
import java.util.function.BiConsumer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Read-only confirmation tree. Its branches describe data, not expansion actions or list positions. */
final class SettingRows {
    private final List<Row> roots;
    private final boolean exporting;

    SettingRows(List<Row> roots, boolean exporting) {
        this.roots = roots;
        this.exporting = exporting;
    }

    void add(MigrationItem item) {
        String title = name(item);
        String summary = settingSummary(item);
        String id = "settings:" + item.category + ":" + item.sourceRelDir;
        // Imports show the actual changes immediately. Exports can contain hundreds of bindings.
        boolean initiallyOpen = !exporting || item.category == Category.CUSTOM_CFG;
        Row parent = new Row(title, summary, UiChrome.TEXT_PRIMARY, null);
        parent.inspectKey = id;
        parent.disclosure = initiallyOpen ? ItemList.Disclosure.OPEN : ItemList.Disclosure.CLOSED;
        DetailRenderer.Comparison mode = comparison(item, exporting);
        DetailRenderer.DetailCard overview = comparisonCard(title, summary, mode,
            item.selectedSettingCount(), item.settingCount());
        parent.detailCard = overview;
        long changedFiles = item.filePreviews.keySet().stream().filter(path -> item.selectedCount(path) > 0).count();
        for (String path : item.filePreviews.keySet()) {
            int selected = item.selectedCount(path), total = item.filePreviews.get(path).changes.size();
            if (selected == 0) continue;
            overview.addFile(path, selected + "/" + total, UiChrome.ACCENT_BLUE,
                selectionColor(selected > 0, selected < total));
            addSelectedChanges(overview, item, path);
        }
        parent.children = children -> {
            for (String path : item.filePreviews.keySet()) {
                int selected = item.selectedCount(path), total = item.filePreviews.get(path).changes.size();
                if (selected == 0) continue;
                if (item.files.size() <= 1) {
                    changeRows(children, item, path, id, mode);
                    continue;
                }
                String fileId = id + ":" + path;
                String counts = settingSummary(item, selected, total);
                Row file = new Row(path.substring(path.lastIndexOf('/') + 1), counts, UiChrome.TEXT_PRIMARY, null);
                file.inspectKey = fileId;
                // A single changed file should expose its changes on the first click.
                file.disclosure = initiallyOpen || changedFiles == 1 ? ItemList.Disclosure.OPEN : ItemList.Disclosure.CLOSED;
                file.detailCard = comparisonCard(path, counts, mode, selected, total);
                file.detailCard.addPath("", path, UiChrome.TEXT_SUB);
                addSelectedChanges(file.detailCard, item, path);
                file.children = entries -> changeRows(entries, item, path, fileId, mode);
                children.add(file);
            }
        };
        roots.add(parent);
    }

    private static void selectedChanges(MigrationItem item, String path,
            BiConsumer<String, MigrationItem.SettingChange> entry) {
        item.filePreviews.get(path).changes.forEach((key, values) -> {
            if (item.includesSetting(path, key))
                entry.accept(key, PreferenceNames.displayChange(path, key, values));
        });
    }

    private static String settingName(String key) {
        String label = PreferenceNames.resolve(key);
        return label.isEmpty() ? key : label;
    }

    private static void addSelectedChanges(DetailRenderer.DetailCard card, MigrationItem item, String path) {
        selectedChanges(item, path, (key, displayed) ->
            addSettingChange(card, settingName(key), key, displayed, item.filePreviews.get(path).notes.get(key)));
    }

    private static void changeRows(List<Row> rows, MigrationItem item, String path, String id,
            DetailRenderer.Comparison mode) {
        selectedChanges(item, path, (key, displayed) -> {
            String label = settingName(key);
            Row change = new Row(label, mode.summary(displayed), UiChrome.TEXT_PRIMARY, null);
            change.inspectKey = id + ":" + key;
            DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", change.color);
            card.comparison = mode;
            addSettingChange(card, label, key, displayed, item.filePreviews.get(path).notes.get(key));
            card.addPath("", path, 0x9caebc);
            change.detailCard = card;
            rows.add(change);
        });
    }

    private static DetailRenderer.DetailCard comparisonCard(String title, String summary,
            DetailRenderer.Comparison mode, int selected, int total) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(title,
            selectionColor(selected > 0, selected > 0 && selected < total));
        card.selection = selected + " / " + total;
        card.comparison = mode;
        card.addText(summary, UiChrome.TEXT_SUB);
        return card;
    }
}
