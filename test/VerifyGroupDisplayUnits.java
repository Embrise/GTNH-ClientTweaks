import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationSelection.CountUnit;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupChoice;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupSummary;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Field denominators are real selectable changes, never a sum of settings and unrelated data. */
public final class VerifyGroupDisplayUnits {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static void file(MigrationItem item, String path, int same, int skipped, String... keys) {
        item.files.add(path);
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        preview.same = same;
        for (int i = 0; i < skipped; i++) preview.skippedSettings.put("skipped" + i, MigrationItem.SkipReason.NO_COMPATIBLE_VALUE);
        for (String key : keys) preview.changes.put(key, new MigrationItem.SettingChange("1", "2"));
        item.filePreviews.put(path, preview);
    }

    private static void display(List<MigrationItem> items, CountUnit unit, int selected, int total,
            int itemSelected, GroupChoice choice) {
        GroupSummary summary = MigrationSelection.summarizeGroup(items);
        check(summary.countUnit == unit && summary.displaySelected == selected && summary.displayTotal == total
                && summary.selected() == itemSelected && summary.total == items.size() && summary.choice == choice,
            "Wrong display unit/count or changed ordinary checkbox semantics: " + unit + " " + selected + "/" + total);
    }

    public static void run() {
        MigrationItem game = MigrationItem.simple(Category.GAME, "options.txt", "Fixture");
        file(game, "options.txt", 8, 2, "gamma");
        file(game, "config/angelica-options.json", 7, 4, "quality");
        file(game, "config/lwjgl3ify.cfg", 6, 3);
        MigrationItem keys = MigrationItem.simple(Category.KEYS, "options.txt", "Fixture");
        file(keys, "options.txt", 20, 1, "key_key.jump", "key_key.sneak", "key_key.attack");
        List<MigrationItem> personal = Arrays.asList(game, keys);
        MigrationSelection selection = new MigrationSelection(personal);
        display(personal, CountUnit.SETTINGS, 0, 5, 0, GroupChoice.NONE);
        check(selection.toggleSetting(game, "options.txt", "gamma"), "Select one actual field");
        display(personal, CountUnit.SETTINGS, 1, 5, 1, GroupChoice.SOME);
        check(selection.toggleGroup(personal), "Select all actual settings");
        display(personal, CountUnit.SETTINGS, 5, 5, 2, GroupChoice.ALL);
        check(selection.toggleSetting(game, "options.txt", "gamma"), "Exclude one field within a selected item");
        display(personal, CountUnit.SETTINGS, 4, 5, 2, GroupChoice.SOME);
        check(MigrationSelection.summarizeGroup(personal).partial(), "Selected items can still contain partial fields");

        MigrationItem prefs = MigrationItem.simple(Category.MAP_PREFS, "journeymap/config/5.2/journeymap.minimap.config", "Fixture");
        file(prefs, prefs.sourceRelDir, 0, 0, "zoomLevel", "showGrid");
        prefs.choose(true);
        display(Arrays.asList(game, keys, prefs), CountUnit.SETTINGS, 6, 7, 3, GroupChoice.SOME);

        MigrationItem one = MigrationItem.customCfg("config/GregTech/Pollution.cfg", "Pollution.cfg", "Fixture");
        MigrationItem two = MigrationItem.customCfg("config/SpiceOfLife.cfg", "SpiceOfLife.cfg", "Fixture");
        file(one, one.sourceRelDir, 4, 1, "pollution", "railcraftPollutes", "furnacesPollute");
        file(two, two.sourceRelDir, 3, 4, "food");
        List<MigrationItem> rules = Arrays.asList(one, two);
        MigrationSelection ruleSelection = new MigrationSelection(rules);
        display(rules, CountUnit.RULES, 0, 4, 0, GroupChoice.NONE);
        check(ruleSelection.toggleSetting(one, one.sourceRelDir, "pollution"), "Select one rule");
        display(rules, CountUnit.RULES, 1, 4, 1, GroupChoice.SOME);
        check(ruleSelection.toggleGroup(rules), "Select all rule files");
        display(rules, CountUnit.RULES, 4, 4, 2, GroupChoice.ALL);

        MigrationItem bookmark = MigrationItem.simple(Category.NEI_GLOBAL, "saves/NEI/global/bookmarks.ini", "Fixture");
        bookmark.choose(true);
        display(Arrays.asList(game, keys, bookmark), CountUnit.ITEMS, 3, 3, 3, GroupChoice.SOME);
        MigrationItem risk = MigrationItem.simple(Category.NEI_GLOBAL, "saves/NEI/global/favorites.ini", "Fixture");
        risk.assessRisk(Risk.NEI_CONFLICT);
        display(Arrays.asList(keys, risk), CountUnit.ITEMS, 1, 2, 1, GroupChoice.ALL);
        risk.acceptRisk();
        display(Arrays.asList(keys, risk), CountUnit.ITEMS, 2, 2, 2, GroupChoice.ALL);
        display(Arrays.asList(keys, one), CountUnit.ITEMS, 2, 2, 2, GroupChoice.ALL);

        MigrationItem unknown = MigrationItem.simple(Category.GAME, "fixture-no-preview", "Fixture");
        display(Collections.singletonList(unknown), CountUnit.ITEMS, 0, 1, 0, GroupChoice.NONE);
        display(Arrays.asList(keys, unknown), CountUnit.ITEMS, 1, 2, 1, GroupChoice.SOME);
        MigrationItem skipped = MigrationItem.simple(Category.TWEAKS, "config/GTNH-ClientTweaks.properties", "Fixture");
        file(skipped, skipped.sourceRelDir, 8, 3);
        display(Collections.singletonList(skipped), CountUnit.ITEMS, 0, 1, 0, GroupChoice.NONE);
        display(Arrays.asList(keys, skipped), CountUnit.ITEMS, 1, 2, 1, GroupChoice.SOME);
        MigrationItem empty = new MigrationItem(Category.GAME, "empty", "empty", null, "Fixture", true);
        file(empty, empty.sourceRelDir, 0, 0, "unexpected");
        display(Collections.singletonList(empty), CountUnit.ITEMS, 0, 1, 0, GroupChoice.UNAVAILABLE);
        display(Arrays.asList(keys, empty), CountUnit.ITEMS, 1, 2, 1, GroupChoice.ALL);
        display(Collections.emptyList(), CountUnit.ITEMS, 0, 0, 0, GroupChoice.UNAVAILABLE);
    }
}
