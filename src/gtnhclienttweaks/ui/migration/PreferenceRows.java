package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static gtnhclienttweaks.ui.UiChrome.*;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** One preference category, with the same file order in the tree and its read-only preview. */
final class PreferenceRows {
    private final MigrationSelection choices;
    private final MigrationItem item;
    private final boolean exporting;
    private final Runnable refresh;

    PreferenceRows(MigrationSelection choices, MigrationItem item, boolean exporting, Runnable refresh) {
        this.choices = choices;
        this.item = item;
        this.exporting = exporting;
        this.refresh = refresh;
    }

    Row root(String title, Runnable choose) {
        List<String> paths = new ArrayList<>(item.filePreviews.keySet());
        // A rebuild uses the current language. Lazily share each file's display records between its two views.
        Map<String,List<SettingPresentation>> presentations = new HashMap<>();
        if (paths.size() == 1) return file(paths.get(0), title, presentations);
        // Sort by available changes, never by choice. Toggling a file must not move it.
        paths.sort(Comparator.comparing(path -> item.filePreviews.get(path).changes.isEmpty()));
        int same = 0, skipped = 0;
        for (FilePreview preview : item.filePreviews.values()) {
            same += preview.same;
            skipped += preview.skipped;
        }
        int selected = item.selectedSettingCount(), total = item.settingCount();
        String summary = summary(selected, total, same, skipped);
        Row parent = new Row(title, summary, TEXT_PRIMARY, choose).mark(item.selected(), item.partial());
        if (!exporting && selected < total) parent.rightMeta = selected + "/" + total;
        parent.rightMetaColor = selectionColor(item.selected(), item.partial());
        if (skipped > 0) parent.descColor = ACCENT_GOLD;
        parent.inspectKey = "files:" + item.category.name();
        parent.children = children -> {
            for (String path : paths) children.add(file(path, null, presentations));
        };
        DetailCard card = new DetailCard(title, parent.rightMetaColor);
        card.selection = selectionLabel(item.selected(), item.partial());
        card.comparison = comparison(item, exporting);
        card.addText(settingSummary(item), parent.rightMetaColor);
        if (!exporting && (same > 0 || skipped > 0))
            card.addText(summary, skipped > 0 ? ACCENT_GOLD : TEXT_SUB);
        card.divide().addText(L10n.tr("gtnhclienttweaks.migration.detail.label.files")
            + " (" + paths.size() + ")", TEXT_PRIMARY);
        for (String path : paths) preview(card, path, presentations);
        card.divide().addText(L10n.tr("gtnhclienttweaks.migration.select.filesHint"), TEXT_SUB);
        if (item.bytes > 0) card.addText(size(item.bytes), TEXT_MUTED);
        parent.detailCard = card;
        return parent;
    }

    private String summary(int selected, int total, int same, int skipped) {
        if (exporting) return L10n.tr("gtnhclienttweaks.migration.diff.chosen", selected, total);
        if (same == 0 && skipped == 0) return L10n.tr("gtnhclienttweaks.migration.diff.update", selected);
        return skipped == 0 ? L10n.tr("gtnhclienttweaks.migration.personal.preview", selected, same)
            : L10n.tr("gtnhclienttweaks.migration.personal.previewSkip", selected, same, skipped);
    }

    private List<SettingPresentation> presented(String path, Map<String,List<SettingPresentation>> presentations) {
        return presentations.computeIfAbsent(path, key -> settingPresentations(item, key, false));
    }

    private void preview(DetailCard card, String path, Map<String,List<SettingPresentation>> presentations) {
        FilePreview preview = item.filePreviews.get(path);
        int selected = item.selectedCount(path), total = preview.changes.size();
        List<String> counts = new ArrayList<>();
        if (total > 0) counts.add(selected + "/" + total);
        if (preview.same > 0) counts.add(L10n.tr("gtnhclienttweaks.migration.diff.same", preview.same));
        if (preview.skipped > 0) counts.add(L10n.tr("gtnhclienttweaks.migration.diff.skipped", preview.skipped));
        int color = preview.skipped > 0 ? ACCENT_GOLD : selected > 0 ? ACCENT_BLUE : TEXT_MUTED;
        int statusColor = total > 0 ? selectionColor(selected > 0, selected > 0 && selected < total) : color;
        card.addFile(path, String.join(" | ", counts), color, statusColor);
        // Use the available changes, not the selection, so choices never disappear on toggle.
        if (total > 0 && total <= 2)
            addSettingChoices(card, choices, item, path, refresh, presented(path, presentations));
    }

    private Row file(String path, String title, Map<String,List<SettingPresentation>> presentations) {
        FilePreview preview = item.filePreviews.get(path);
        int total = preview.changes.size(), selected = item.selectedCount(path);
        String filename = path.substring(path.lastIndexOf('/') + 1);
        String description = summary(selected, total, preview.same, preview.skipped);
        if (title != null) description = filename + " | " + description;
        else if (total == 0 && preview.skipped == 0)
            description = L10n.tr("gtnhclienttweaks.migration.diff.same", preview.same);
        Row row = new Row(title != null ? title : filename, description, total == 0 ? TEXT_MUTED : TEXT_PRIMARY,
            total == 0 ? null : () -> { if (choices.toggleFile(item, path)) refresh.run(); });
        row.inspectKey = "file:" + item.category.name() + ":" + path;
        row.inactive = total == 0 && preview.skipped == 0;
        if (preview.skipped > 0) row.descColor = ACCENT_GOLD;
        boolean partial = selected > 0 && selected < total;
        row.rightMetaColor = selectionColor(selected > 0, partial);
        row.detailCard = new DetailCard(path, row.rightMetaColor);
        if (total > 0) {
            row.mark(selected > 0, partial);
            if (!exporting && selected < total) row.rightMeta = selected + "/" + total;
            addSettings(row.detailCard, choices, item, path, exporting, refresh, presented(path, presentations));
        } else row.detailCard.addText(description, row.descColor);
        return row;
    }
}
