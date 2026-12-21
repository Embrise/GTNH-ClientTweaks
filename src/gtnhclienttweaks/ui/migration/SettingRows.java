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

/** Shared setting comparisons. Only the selection page supplies a checkbox action. */
final class SettingRows {
    private final List<Row> rows;
    private final Set<String> toggled;
    private final Runnable refresh;
    private final IntConsumer reveal;

    SettingRows(List<Row> rows, Set<String> toggled, Runnable refresh, IntConsumer reveal) {
        this.rows = rows;
        this.toggled = toggled;
        this.refresh = refresh;
        this.reveal = reveal;
    }

    static boolean available(MigrationItem item, boolean exporting) {
        if (item.risk() != null) return false;
        if (item.category == Category.CUSTOM_CFG) return !item.ruleChanges().isEmpty();
        return !exporting && item.category.personal()
            && item.filePreviews.values().stream().anyMatch(p -> !p.changes.isEmpty());
    }

    private Runnable disclosure(String id, boolean open) {
        int index = rows.size();
        return () -> {
            if (!toggled.remove(id)) toggled.add(id);
            if (!open) reveal.accept(index);
            refresh.run();
        };
    }

    Row add(MigrationItem item, int depth, String title, String summary, int color, Runnable choose) {
        boolean review = choose == null;
        boolean rules = item.category == Category.CUSTOM_CFG;
        String id = "settings:" + item.category + ":" + item.sourceRelDir;
        // Keep selected gameplay rules visible by default on the confirmation page.
        boolean open = (review && rules) != toggled.contains(id);
        Runnable expand = disclosure(id, open);
        Row parent = new Row(title, summary, color, review ? expand : choose, open ? "\u25bc" : "\u25c0", expand);
        parent.depth = depth;
        parent.inspectKey = id;
        if (review) parent.detailCard = new DetailRenderer.DetailCard(title, color)
            .addText(summary, UiChrome.TEXT_SUB);
        rows.add(parent);
        if (!open) return parent;

        long changedFiles = item.filePreviews.values().stream().filter(p -> !p.changes.isEmpty()).count();
        item.filePreviews.forEach((path, preview) -> {
            if (preview.changes.isEmpty()) return;
            String fileId = id + ":" + path;
            boolean group = item.files.size() > 1;
            if (group) {
                // A single changed file should expose its changes on the first click.
                boolean show = (changedFiles == 1) != toggled.contains(fileId);
                Runnable toggle = disclosure(fileId, show);
                String counts = previewCounts(preview);
                Row file = new Row(path.substring(path.lastIndexOf('/') + 1), counts, 0x87d4ff,
                    toggle, show ? "\u25bc" : "\u25c0", toggle);
                file.depth = depth + 1;
                file.inspectKey = fileId;
                if (preview.skipped > 0) file.descColor = UiChrome.ACCENT_GOLD;
                file.detailCard = new DetailRenderer.DetailCard(name(item), UiChrome.TEXT_PRIMARY);
                addPreviewFile(file.detailCard, path, preview, counts);
                rows.add(file);
                if (!show) return;
            }
            preview.changes.forEach((key, values) -> {
                if (review && rules && !item.includesRule(key)) return;
                boolean editable = rules && !review;
                boolean checked = editable && item.includesRule(key);
                String label = PreferenceNames.resolve(key);
                if (label.isEmpty()) label = key;
                String prefix = !editable ? "" : checked ? "[✓] " : "[  ] ";
                Row change = new Row(prefix + label, values, checked ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                    editable ? () -> { item.toggleRule(key); refresh.run(); } : null, "", null);
                change.depth = depth + (group ? 2 : 1);
                change.inspectKey = fileId + ":" + key;
                DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(label, change.color);
                card.addText(values, UiChrome.TEXT_PRIMARY);
                if (!label.equals(key)) card.addText(key, UiChrome.TEXT_SUB);
                card.addText(preview.notes.get(key), UiChrome.ACCENT_GOLD);
                card.addPath("", path, 0x9caebc);
                if (!rules && !review) card.addText(L10n.tr("gtnhclienttweaks.migration.diff.grouped",
                    name(item)), UiChrome.TEXT_SUB);
                change.detailCard = card;
                rows.add(change);
            });
        });
        return parent;
    }
}
