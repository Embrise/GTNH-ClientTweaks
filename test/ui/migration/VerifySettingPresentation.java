package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.Comparison;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailEntry;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;

/** Editable and reviewed settings have one interpretation without sharing mutable widgets or choices. */
public final class VerifySettingPresentation {
    private static final String BOGO = "config/bogosorter/keybinds.json";
    private static final String OPTIONS = "options.txt";
    private static final String MOVE = "move_single";
    private static final String THROW = "throw_all";
    private static final String JUMP = "key_key.jump";
    private static final String UNKNOWN = "key_example.untranslated";
    private static final String NOTE = "Example note";
    private static final String EXCLUDED_NOTE = "Unselected note";

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static List<Row> children(Row row) {
        List<Row> children = new ArrayList<>();
        row.children.accept(children);
        return children;
    }

    private static List<DetailEntry> changes(DetailCard card) {
        List<DetailEntry> result = new ArrayList<>();
        for (DetailEntry entry : card.entries) if (entry.change != null) result.add(entry);
        return result;
    }

    private static DetailEntry matching(DetailCard card, String label) {
        return changes(card).stream().filter(entry -> label.equals(entry.value)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing display setting: " + label));
    }

    private static void sameDisplay(DetailEntry a, DetailEntry b) {
        check(a != b && a.value.equals(b.value) && a.rawKey.equals(b.rawKey)
            && Objects.equals(a.change.before, b.change.before) && a.change.value.equals(b.change.value),
            "Separate view entries must present identical labels, native keys and values");
    }

    private static void note(DetailCard card, DetailEntry setting) {
        int at = card.entries.indexOf(setting);
        check(at >= 0 && at + 1 < card.entries.size() && NOTE.equals(card.entries.get(at + 1).value)
            && card.entries.get(at + 1).color == UiChrome.ACCENT_GOLD, "A note must remain beside the correct setting");
    }

    public static void run() {
        String previous = I18n.getLanguage();
        try {
            for (String language : Arrays.asList("zh_CN", "en_US")) {
                I18n.setLanguage(language);
                compareViews();
                customExportComparison();
            }
        } finally { I18n.setLanguage(previous); }
    }

    private static void compareViews() {
        MigrationItem item = MigrationItem.simple(Category.KEYS, OPTIONS, "Example");
        item.files.add(BOGO);
        item.files.add(OPTIONS);
        FilePreview sorter = new FilePreview();
        SettingChange original = new SettingChange(null, "[-100,29]");
        sorter.changes.put(MOVE, original);
        sorter.notes.put(MOVE, NOTE);
        sorter.changes.put(THROW, new SettingChange("[56]", "[-99,29]"));
        sorter.notes.put(THROW, EXCLUDED_NOTE);
        FilePreview vanilla = new FilePreview();
        vanilla.changes.put(JUMP, new SettingChange("0", "-98:CONTROL"));
        vanilla.changes.put(UNKNOWN, new SettingChange("1", "29"));
        item.filePreviews.put(BOGO, sorter);
        item.filePreviews.put(OPTIONS, vanilla);
        item.choose(true);
        MigrationSelection choices = new MigrationSelection(Collections.singletonList(item));
        choices.toggleSetting(item, BOGO, THROW);
        choices.toggleSetting(item, OPTIONS, JUMP);
        String readable = PreferenceNames.resolve(MOVE);
        String combo = L10n.tr("gtnhclienttweaks.migration.key.leftMouse") + " + "
            + L10n.tr("gtnhclienttweaks.migration.key.leftCtrl");
        check(!readable.isEmpty() && PreferenceNames.resolve(UNKNOWN).isEmpty(), "Translated and raw-key fixtures");
        int[] refreshes = {0};
        PreferenceRows selection = new PreferenceRows(choices, false, () -> refreshes[0]++);
        Row selectedOverview = selection.root(item, item.category.tag(), () -> choices.toggle(item));
        List<Row> selectedFiles = children(selectedOverview);
        DetailEntry fileMove = matching(selectedFiles.get(0).detailCard, readable);
        DetailEntry secondView = matching(children(selectedOverview).get(0).detailCard, readable);
        sameDisplay(fileMove, secondView);
        check(fileMove.change == secondView.change && fileMove.change.before == null
            && combo.equals(fileMove.change.value) && MOVE.equals(fileMove.rawKey),
            "One interpreted combo serves repeated file views while preserving prior value and raw key");
        check(changes(selectedOverview.detailCard).isEmpty()
            && selectedOverview.detailCard.entries.stream().noneMatch(entry -> entry.toggle != null)
            && selectedOverview.rightMeta.equals("2/4"), "Overview only shows synchronized counts");
        check(changes(selectedFiles.get(0).detailCard).size() == 2
            && changes(selectedFiles.get(1).detailCard).get(1).value.equals(UNKNOWN), "Order is stable across grouped and raw settings");
        DetailEntry unknown = matching(selectedFiles.get(1).detailCard, UNKNOWN);
        check(unknown.rawKey.isEmpty() && unknown.checked, "Untranslated keys show the raw identity without a redundant tooltip");
        note(selectedFiles.get(0).detailCard, fileMove);

        FontRenderer font = new FontRenderer();
        DetailRenderer.drawDetailPanel(font, selectedFiles.get(0).detailCard, 0, 0, 720, 300, "Details", "");
        int[] position = font.positions.get(readable);
        check(position != null, "Translated setting label is visible");
        DetailRenderer.drawDetailPanel(font, selectedFiles.get(0).detailCard, 0, 0, 720, 300,
            "Details", "", position[0], position[1]);
        check(MOVE.equals(selectedFiles.get(0).detailCard.hoveredKey), "Hover still exposes the native setting key");

        List<Row> roots = new ArrayList<>();
        new SettingRows(roots, false).add(item);
        Row reviewedOverview = roots.get(0);
        List<Row> reviewedFiles = children(reviewedOverview);
        List<Row> reviewedLeaves = children(reviewedFiles.get(0));
        DetailEntry reviewedMove = matching(reviewedOverview.detailCard, readable);
        DetailEntry reviewedFileMove = matching(reviewedFiles.get(0).detailCard, readable);
        DetailEntry reviewedLeafMove = matching(reviewedLeaves.get(0).detailCard, readable);
        sameDisplay(fileMove, reviewedMove);
        sameDisplay(reviewedMove, reviewedFileMove);
        sameDisplay(reviewedFileMove, reviewedLeafMove);
        check(reviewedMove.change == reviewedFileMove.change && reviewedMove.change == reviewedLeafMove.change,
            "Confirmation overview, file and leaf reuse one interpreted setting");
        check(reviewedMove.toggle == null && reviewedFileMove.toggle == null && reviewedLeafMove.toggle == null
            && reviewedLeaves.get(0).name.equals(readable)
            && reviewedLeaves.get(0).description.equals(Comparison.IMPORT.summary(reviewedMove.change))
            && changes(reviewedOverview.detailCard).size() == 2 && reviewedLeaves.size() == 1,
            "Only selected settings appear in confirmation and none has an editor");
        note(reviewedOverview.detailCard, reviewedMove);
        note(reviewedFiles.get(0).detailCard, reviewedFileMove);
        note(reviewedLeaves.get(0).detailCard, reviewedLeafMove);
        check(reviewedOverview.detailCard.entries.stream().noneMatch(entry -> EXCLUDED_NOTE.equals(entry.value))
            && reviewedOverview.detailCard.comparison == Comparison.IMPORT
            && reviewedFiles.get(0).detailCard.comparison == Comparison.IMPORT,
            "Unselected notes and editor semantics do not leak into review");
        font.lines.clear();
        DetailRenderer.drawDetailPanel(font, reviewedLeaves.get(0).detailCard, 0, 0, 720, 300, "Details", "");
        check(font.drawn.contains(MOVE), "Read-only change details retain the raw key label");

        fileMove.toggle.run();
        check(!item.includesSetting(BOGO, MOVE) && refreshes[0] == 1 && sorter.changes.get(MOVE) == original
            && original.before == null && original.value.equals("[-100,29]"), "Only the native choice changes, not its display data");
        Row updated = new PreferenceRows(choices, false, () -> refreshes[0]++)
            .root(item, item.category.tag(), () -> choices.toggle(item));
        DetailCard updatedFile = children(updated).get(0).detailCard;
        DetailEntry updatedMove = matching(updatedFile, readable);
        check(!updatedMove.checked && changes(updatedFile).size() == 2 && changes(updated.detailCard).isEmpty(),
            "A rebuilt file preserves the excluded choice and the overview remains read-only");
        updatedMove.toggle.run();
        Row export = new PreferenceRows(choices, true, () -> {}).root(item, item.category.tag(), () -> choices.toggle(item));
        roots.clear();
        new SettingRows(roots, true).add(item);
        check(children(export).get(0).detailCard.comparison == Comparison.EXPORT && roots.get(0).detailCard.comparison == Comparison.EXPORT,
            "Ordinary export comparison mode remains export, not import or defaults");
    }

    private static void customExportComparison() {
        String path = "config/InfernalMobs.cfg", key = "general.I:eliteRarity";
        MigrationItem item = MigrationItem.customCfg(path, "Example", "Example");
        item.files.add(path);
        FilePreview preview = new FilePreview();
        preview.changes.put(key, new SettingChange("20", "100"));
        item.filePreviews.put(path, preview);
        item.choose(true);
        DetailCard card = new DetailCard(path, UiChrome.TEXT_PRIMARY);
        DetailContent.addSettings(card, new MigrationSelection(Collections.singletonList(item)), item, path, true, () -> {});
        List<Row> roots = new ArrayList<>();
        new SettingRows(roots, true).add(item);
        DetailEntry selection = changes(card).get(0), review = changes(roots.get(0).detailCard).get(0);
        sameDisplay(selection, review);
        check(card.comparison == Comparison.DEFAULTS && roots.get(0).detailCard.comparison == Comparison.DEFAULTS
            && "20".equals(selection.change.before) && "100".equals(review.change.value),
            "Gameplay rule export still compares with its source default");
    }
}
