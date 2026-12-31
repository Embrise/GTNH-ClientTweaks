package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.SettingsReview;

import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.List;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Selected files only. Values live in the file detail, never repeated in parent cards or tree rows. */
final class SettingRows {
    private final List<Row> roots;
    private final boolean exporting;

    SettingRows(List<Row> roots, boolean exporting) {
        this.roots = roots;
        this.exporting = exporting;
    }

    void add(MigrationItem item) {
        String title = name(item);
        String id = "review:setting:" + item.category + ":" + item.sourceRelDir + ":" + item.sourceKey;
        List<Row> files = new ArrayList<>();
        DetailRenderer.Comparison mode = comparison(item, exporting);
        DetailRenderer.DetailCard overview = new DetailRenderer.DetailCard(title, UiChrome.TEXT_PRIMARY);
        PreferenceRows.Observations aggregate = new PreferenceRows.Observations();
        for (String path : item.settings().comparisons().keySet())
            if (item.settings().selectedCount(path) > 0) aggregate.add(item.settings().comparisons().get(path));
        overview.selection = item.settings().selectedSettingCount() + "/" + item.settings().offeredSettingCount();
        aggregate.addTo(overview);
        for (String path : item.settings().comparisons().keySet()) {
            int selected = item.settings().selectedCount(path), total = item.settings().offeredCount(path);
            if (selected == 0) continue;
            String filename = path.substring(path.lastIndexOf('/') + 1);
            String counts = selected + "/" + total;
            String description = item.category.tag() + " | " + settingSummary(item, selected, total);
            Row file = new Row(filename, description, UiChrome.TEXT_PRIMARY, null);
            file.inspectKey = id + ":" + path;
            file.detailCard = new DetailRenderer.DetailCard(filename, UiChrome.TEXT_PRIMARY);
            file.detailCard.selection = counts;
            file.detailCard.comparison = mode;
            file.detailCard.addPath("", path, UiChrome.TEXT_SUB);
            SettingsReview.FilePreview preview = item.settings().comparisons().get(path);
            PreferenceRows.Observations observations = new PreferenceRows.Observations(preview);
            observations.addTo(file.detailCard);
            for (SettingPresentation setting : settingPresentations(item, path, true)) setting.addTo(file.detailCard);
            if (!exporting) PreferenceRows.appendSkipped(file.detailCard, preview);
            overview.addFile(path, counts, UiChrome.TEXT_PRIMARY, selectionColor(true, selected < total));
            files.add(file);
        }
        // Preserve the category identity for options.txt shared by game and key settings.
        if (files.size() == 1) {
            roots.add(files.get(0));
        } else if (!files.isEmpty()) {
            Row parent = new Row(title, settingSummary(item), UiChrome.TEXT_PRIMARY, null);
            parent.inspectKey = id;
            parent.detailCard = overview;
            parent.children = entries -> entries.addAll(files);
            roots.add(parent);
        }
    }
}
