package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SkipReason;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailEntry;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static gtnhclienttweaks.ui.UiChrome.*;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** One file view per owner and native path in the current selection rebuild. */
final class PreferenceRows {
    private final MigrationSelection choices;
    private final boolean exporting;
    private final Runnable refresh;
    private final Map<MigrationItem, Map<String, FileView>> views = new IdentityHashMap<>();

    PreferenceRows(MigrationSelection choices, boolean exporting, Runnable refresh) {
        this.choices = choices;
        this.exporting = exporting;
        this.refresh = refresh;
    }

    private List<FileView> files(MigrationItem item) {
        Map<String, FileView> owned = views.computeIfAbsent(item, ignored -> new LinkedHashMap<>());
        List<FileView> result = new ArrayList<>();
        item.filePreviews.forEach((path, preview) ->
            result.add(owned.computeIfAbsent(path, key -> new FileView(item, key, preview))));
        // Sort by available changes, never by choice. Toggling a file must not move it.
        result.sort(Comparator.comparing(file -> file.total() == 0));
        return result;
    }

    Row root(MigrationItem item, String title, Runnable choose) {
        List<FileView> files = files(item);
        if (files.size() == 1) return files.get(0).row(title);
        Observations observations = Observations.of(item);
        int selected = item.selectedSettingCount(), total = item.offeredSettingCount();
        String summary = summary(item, selected, total, observations.same);
        boolean partial = selected > 0 && selected < total;
        Row parent = new Row(title, summary, TEXT_PRIMARY, item.ordinaryAvailable() ? choose : null);
        if (item.ordinaryAvailable()) parent.mark(item.ordinarySelected(), item.ordinaryPartial());
        if (total > 0) parent.rightMeta = selected + "/" + total;
        parent.rightMetaColor = selectionColor(selected > 0, partial);
        observations.mark(parent);
        parent.inspectKey = "files:" + item.category.name();
        parent.children = children -> {
            for (FileView file : files) children.add(file.row(null));
        };
        DetailCard card = new DetailCard(title, parent.rightMetaColor);
        card.selection = total == 0 ? null : selectionLabel(selected > 0, partial);
        card.comparison = comparison(item, exporting);
        if (total > 0) card.addText(settingSummary(item), TEXT_SUB);
        observations.addTo(card);
        if (item.category == Category.CUSTOM_CFG) ruleNotice(card);
        appendFiles(card, Collections.singletonList(item));
        sourceSize(card, item);
        parent.detailCard = card;
        return parent;
    }

    /** A summary never presents file paths as clickable entries or individual setting editors. */
    void appendFiles(DetailCard card, List<MigrationItem> items) {
        List<FileView> files = new ArrayList<>();
        for (MigrationItem item : items) {
            if (!item.hasRisk() && (item.category.personal() || item.category == Category.CUSTOM_CFG))
                files.addAll(files(item));
        }
        if (files.isEmpty()) return;
        card.divide().addText(L10n.tr("gtnhclienttweaks.migration.detail.label.files")
            + " (" + files.size() + ")", TEXT_PRIMARY);
        for (FileView file : files) file.append(card);
    }

    private String summary(MigrationItem item, int selected, int total, int same) {
        if (exporting) return settingSummary(item, selected, total);
        return same == 0 ? L10n.tr("gtnhclienttweaks.migration.diff.update", selected)
            : L10n.tr("gtnhclienttweaks.migration.personal.preview", selected, same);
    }

    private static void ruleNotice(DetailCard card) {
        card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"), 0xe6c87a);
    }

    private static void sourceSize(DetailCard card, MigrationItem item) {
        long bytes = selectedBytes(Collections.singletonList(item), false);
        if (bytes > 0) card.divide().addText(L10n.tr("gtnhclienttweaks.migration.detail.sourceFilesSize", size(bytes)), TEXT_MUTED);
    }

    /** Objective observed default differences, independent of the selected result. */
    static String defaultChanges(int count) {
        return count > 0 ? L10n.tr("gtnhclienttweaks.migration.diff.defaultChanges", count) : "";
    }

    static String withDefaultChanges(String text, int count) {
        String defaults = defaultChanges(count);
        return defaults.isEmpty() ? text : text.isEmpty() ? defaults : text + " | " + defaults;
    }

    /** Counts describe scanned keys, not choices. The same owner/path can be rolled up exactly once. */
    static final class Observations {
        int same, skipped, defaults;

        Observations() {}
        Observations(FilePreview preview) { add(preview); }

        static Observations of(MigrationItem item) {
            Observations result = new Observations();
            item.filePreviews.values().forEach(result::add);
            return result;
        }

        void add(FilePreview preview) {
            same += preview.same;
            skipped += preview.skipped();
            defaults += preview.bothDefaultCount();
        }

        void add(Observations other) {
            same += other.same;
            skipped += other.skipped;
            defaults += other.defaults;
        }

        String sameText() {
            return same > 0 ? L10n.tr("gtnhclienttweaks.migration.diff.same", same) : "";
        }

        String attentionText() {
            return withDefaultChanges(skipped == 0 ? "" : L10n.tr("gtnhclienttweaks.migration.diff.skipped", skipped), defaults);
        }

        void mark(Row row) {
            if (skipped + defaults > 0) {
                row.extra = L10n.tr("gtnhclienttweaks.migration.diff.attention", skipped + defaults);
                row.extraColor = ACCENT_GOLD;
            }
        }

        void addTo(DetailCard card) {
            if (same > 0) card.addText(sameText(), TEXT_SUB);
            String attention = attentionText();
            if (!attention.isEmpty()) card.addText(attention, ACCENT_GOLD);
        }

        void annotate(DetailEntry entry) {
            entry.fileObservations = sameText();
            entry.fileAttention = attentionText();
        }
    }

    /** Skip details remain observations; never create a setting choice or a second migration item. */
    static void appendSkipped(DetailCard card, FilePreview preview) { appendSkipped(card, preview, true); }

    private static void appendSkipped(DetailCard card, FilePreview preview, boolean includeCount) {
        if (preview.skipped() == 0) return;
        card.divide().addText(includeCount ? L10n.tr("gtnhclienttweaks.migration.diff.skipped", preview.skipped())
            : L10n.tr("gtnhclienttweaks.migration.diff.skipDetails"), ACCENT_GOLD);
        Map<SkipReason, List<String>> groups = new EnumMap<>(SkipReason.class);
        preview.skippedSettings.forEach((key, reason) -> groups.computeIfAbsent(reason, ignored -> new ArrayList<>()).add(key));
        groups.forEach((reason, keys) -> {
            card.addText(L10n.tr("gtnhclienttweaks.migration.diff.skipReason." + reason.name()), TEXT_SUB);
            for (String key : keys) card.addReadOnlySetting(PreferenceNames.resolve(key), key, TEXT_MUTED);
        });
    }

    static Row readOnlyFile(Category category, String path, FilePreview preview) {
        String filename = path.substring(path.lastIndexOf('/') + 1);
        Observations observations = new Observations(preview);
        Row row = new Row(filename, PreferenceNames.filePurpose(path, category), TEXT_MUTED, null);
        row.inspectKey = "file:" + category.name() + ":" + path;
        observations.mark(row);
        row.detailCard = new DetailCard(filename, TEXT_MUTED)
            .addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"), path, TEXT_SUB);
        if (category == Category.CUSTOM_CFG) ruleNotice(row.detailCard);
        observations.addTo(row.detailCard);
        appendSkipped(row.detailCard, preview, false);
        return row;
    }

    private final class FileView {
        final MigrationItem item;
        final String path;
        final FilePreview preview;
        private List<SettingPresentation> presentation;

        FileView(MigrationItem item, String path, FilePreview preview) {
            this.item = item;
            this.path = path;
            this.preview = preview;
        }

        int total() { return preview.changes.size(); }
        int offered() { return item.offeredCount(path); }
        int selected() { return item.selectedCount(path); }
        int ordinary() { return item.ordinaryCount(path); }
        int selectedOrdinary() { return item.selectedOrdinaryCount(path); }
        boolean partial() { return selected() > 0 && selected() < offered(); }
        int statusColor() { return selectionColor(selected() > 0, partial()); }

        private List<SettingPresentation> settings() {
            if (presentation == null) presentation = settingPresentations(item, path, false);
            return presentation;
        }

        void append(DetailCard card) {
            String counts = offered() > 0 ? selected() + "/" + offered() : "";
            int nameColor = total() > 0 ? TEXT_PRIMARY : TEXT_MUTED;
            new Observations(preview).annotate(card.addFile(path, counts, nameColor, statusColor()));
        }

        Row row(String title) {
            int total = total(), selected = selected();
            String filename = path.substring(path.lastIndexOf('/') + 1);
            String rowTitle = title == null || item.category == Category.CUSTOM_CFG ? filename : title;
            String purpose = PreferenceNames.filePurpose(path, item.category);
            Row row = new Row(rowTitle, purpose,
                total == 0 ? TEXT_MUTED : TEXT_PRIMARY,
                ordinary() == 0 ? null : () -> { if (choices.toggleFile(item, path)) refresh.run(); });
            row.inspectKey = "file:" + item.category.name() + ":" + path;
            row.inactive = total == 0 && preview.skipped() == 0;
            row.rightMetaColor = statusColor();
            // The fixed heading can be shortened by the viewport; the body always retains the complete native path.
            row.detailCard = new DetailCard(filename, row.rightMetaColor)
                .addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"), path, TEXT_SUB);
            if (item.category == Category.CUSTOM_CFG) ruleNotice(row.detailCard);
            Observations observations = new Observations(preview);
            observations.mark(row);
            observations.addTo(row.detailCard);
            if (total > 0) {
                if (ordinary() > 0) row.mark(selectedOrdinary() > 0, selectedOrdinary() > 0 && selectedOrdinary() < ordinary());
                if (offered() > 0) row.rightMeta = selected + "/" + offered();
                addSettings(row.detailCard, choices, item, path, exporting, refresh, settings());
            }
            appendSkipped(row.detailCard, preview, false);
            // Only this single-file root represents the entire source-file payload of its owner.
            if (item.filePreviews.size() == 1) sourceSize(row.detailCard, item);
            return row;
        }
    }
}
