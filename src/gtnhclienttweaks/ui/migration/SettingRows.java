package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Read-only confirmation list. Selection lives exclusively in the detail panel. */
final class SettingRows {
    private final List<Row> rows;
    private final Set<String> toggled;
    private final Runnable refresh;
    private final IntConsumer reveal;
    private final boolean exporting;

    SettingRows(List<Row> rows, Set<String> toggled, Runnable refresh, IntConsumer reveal, boolean exporting) {
        this.rows = rows;
        this.toggled = toggled;
        this.refresh = refresh;
        this.reveal = reveal;
        this.exporting = exporting;
    }

    static boolean available(MigrationItem item) {
        return item.risk() == null && (item.category.personal() || item.category == Category.CUSTOM_CFG)
            && item.settingCount() > 0;
    }

    static String summary(MigrationItem item) {
        return L10n.tr(item.category == Category.CUSTOM_CFG ? "gtnhclienttweaks.migration.rules.chosen"
            : "gtnhclienttweaks.migration.diff.chosen", item.selectedSettingCount(), item.settingCount());
    }

    private Runnable disclosure(String id, boolean open) {
        int index = rows.size();
        return () -> {
            if (!toggled.remove(id)) toggled.add(id);
            if (!open) reveal.accept(index);
            refresh.run();
        };
    }

    void add(MigrationItem item) {
        String title = name(item);
        String summary = summary(item);
        String id = "settings:" + item.category + ":" + item.sourceRelDir;
        // Imports show the actual changes immediately. Exports can contain hundreds of bindings.
        boolean initiallyOpen = !exporting || item.category == Category.CUSTOM_CFG;
        boolean open = initiallyOpen != toggled.contains(id);
        Row parent = new Row(title, summary, UiChrome.TEXT_PRIMARY, disclosure(id, open));
        parent.expanded = open;
        rows.add(parent);
        if (!open) return;
        long changedFiles = item.filePreviews.keySet().stream().filter(path -> item.selectedCount(path) > 0).count();
        item.filePreviews.forEach((path, preview) -> {
            int selected = item.selectedCount(path);
            int total = preview.changes.size();
            if (selected == 0) return;
            String fileId = id + ":" + path;
            boolean group = item.files.size() > 1;
            if (group) {
                // A single changed file should expose its changes on the first click.
                boolean show = (initiallyOpen || changedFiles == 1) != toggled.contains(fileId);
                String counts = L10n.tr("gtnhclienttweaks.migration.diff.chosen", selected, total);
                String fileName = path.substring(path.lastIndexOf('/') + 1);
                Row file = new Row(fileName, counts, UiChrome.TEXT_PRIMARY, disclosure(fileId, show));
                file.expanded = show;
                file.depth = 1;
                file.detailCard = new DetailRenderer.DetailCard(path, file.color);
                rows.add(file);
                if (!show) return;
            }
            preview.changes.forEach((key, values) -> {
                if (!item.includesSetting(path, key)) return;
                String label = PreferenceNames.resolve(key);
                if (label.isEmpty()) label = key;
                DetailRenderer.Comparison mode = comparison(item, exporting);
                MigrationItem.SettingChange displayed = PreferenceNames.displayChange(path, key, values);
                Row change = new Row(label, mode.summary(displayed), UiChrome.TEXT_PRIMARY, null);
                change.depth = group ? 2 : 1;
                DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", change.color);
                card.comparison = mode;
                card.addChange(label, label.equals(key) ? "" : key, displayed);
                card.addText(preview.notes.get(key), UiChrome.ACCENT_GOLD);
                card.addPath("", path, 0x9caebc);
                change.detailCard = card;
                rows.add(change);
            });
        });
    }
}
