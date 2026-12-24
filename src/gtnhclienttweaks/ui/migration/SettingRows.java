package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        // The confirmation is a frozen selection. Reuse each selected file's display records in all three views.
        Map<String,List<SettingPresentation>> presentations = new LinkedHashMap<>();
        for (String path : item.filePreviews.keySet()) {
            int selected = item.selectedCount(path), total = item.filePreviews.get(path).changes.size();
            if (selected == 0) continue;
            List<SettingPresentation> settings = settingPresentations(item, path, true);
            presentations.put(path, settings);
            overview.addFile(path, selected + "/" + total, UiChrome.ACCENT_BLUE,
                selectionColor(selected > 0, selected < total));
            for (SettingPresentation setting : settings) setting.addTo(overview);
        }
        parent.children = children -> presentations.forEach((path, settings) -> {
            int selected = settings.size(), total = item.filePreviews.get(path).changes.size();
            if (item.files.size() <= 1) {
                changeRows(children, path, id, mode, settings);
                return;
            }
            String fileId = id + ":" + path;
            String counts = settingSummary(item, selected, total);
            Row file = new Row(path.substring(path.lastIndexOf('/') + 1), counts, UiChrome.TEXT_PRIMARY, null);
            file.inspectKey = fileId;
            // A single changed file should expose its changes on the first click.
            file.disclosure = initiallyOpen || presentations.size() == 1 ? ItemList.Disclosure.OPEN : ItemList.Disclosure.CLOSED;
            file.detailCard = comparisonCard(path, counts, mode, selected, total);
            file.detailCard.addPath("", path, UiChrome.TEXT_SUB);
            for (SettingPresentation setting : settings) setting.addTo(file.detailCard);
            file.children = entries -> changeRows(entries, path, fileId, mode, settings);
            children.add(file);
        });
        roots.add(parent);
    }

    private static void changeRows(List<Row> rows, String path, String id,
            DetailRenderer.Comparison mode, List<SettingPresentation> settings) {
        for (SettingPresentation setting : settings) {
            Row change = new Row(setting.label, mode.summary(setting.displayed), UiChrome.TEXT_PRIMARY, null);
            change.inspectKey = id + ":" + setting.key;
            DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", change.color);
            card.comparison = mode;
            setting.addTo(card);
            card.addPath("", path, 0x9caebc);
            change.detailCard = card;
            rows.add(change);
        }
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
