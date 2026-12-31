package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan.Confirmation;
import gtnhclienttweaks.migration.model.MigrationSelection.Preset;
import gtnhclienttweaks.migration.model.SelectionSummary.Group;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static gtnhclienttweaks.migration.model.SelectionSummary.CountUnit.*;
import static org.junit.jupiter.api.Assertions.*;

class SelectionSummaryTest {
    @Test void exportAloneCanShareModsAndOnlyAfterOptIn() {
        var local = new MigrationSelection(MigrationPlan.Mode.INSTANCE, List.of());
        assertThrows(IllegalStateException.class, local::toggleModList);
        var export = new MigrationSelection(MigrationPlan.Mode.EXPORT, List.of());
        assertFalse(export.available(Preset.CLEAR));
        export.apply(Preset.ALL);
        assertFalse(export.shareMods());
        export.toggleModList();
        assertTrue(export.available(Preset.CLEAR));
        export.apply(Preset.ALL);
        var reviewed = export.freeze(null);
        export.apply(Preset.CLEAR);
        assertFalse(export.shareMods());
        assertFalse(export.available(Preset.CLEAR));
        assertTrue(reviewed.shareMods);
    }

    @Test void reviewKeepsFieldTotalsAndPackDefaultsAfterLiveEdits() {
        var keys = MigrationItem.simple(Category.KEYS, "options.txt", "Keys");
        var diff = fields(keys, "forward", "changedDefault", "both");
        diff.changedDefaults.put("changedDefault", new SettingsReview.DefaultChange("24", "0"));
        diff.changedDefaults.put("both", new SettingsReview.DefaultChange("24", "17", true));
        var rules = MigrationItem.customCfg("config/test.cfg", "Test", "Rules");
        fields(rules, "a", "b");
        var items = List.of(keys, rules);
        items.forEach(MigrationItem::sealObservation);
        var choices = new MigrationSelection(MigrationPlan.Mode.EXPORT, items);
        choices.apply(Preset.ALL);
        var personal = List.of(Category.GAME, Category.KEYS);
        var initial = choices.summary();
        assertEquals(new Group(SETTINGS, 1, 2, 1, 0, 0), initial.group(personal));
        assertEquals(new Group(RULES, 2, 2, 0, 0, 0), initial.group(List.of(Category.CUSTOM_CFG)));
        assertEquals(1, initial.changedDefaults.size());
        assertEquals("changedDefault", initial.changedDefaults.get(0).key());
        assertEquals(0, initial.selectedDefaults);

        assertTrue(choices.toggleSetting(keys, "options.txt", "both"));
        assertEquals(0, choices.summary().selectedDefaults);
        assertTrue(choices.toggleSetting(keys, "options.txt", "changedDefault"));
        assertTrue(choices.toggleSetting(rules, "config/test.cfg", "a"));
        var plan = choices.freeze(null);
        choices.apply(Preset.CLEAR);
        assertEquals(new Group(SETTINGS, 0, 2, 1, 0, 0), choices.summary().group(personal));
        assertEquals(new Group(SETTINGS, 3, 3, 1, 0, 0), plan.summary.group(personal));
        assertEquals(2, plan.summary.selectedItems);
        assertEquals(3, plan.summary.settings);
        assertEquals(1, plan.summary.rules);
        assertEquals(1, plan.summary.selectedDefaults);
        assertNull(plan.pendingConfirmation());
        assertThrows(IllegalArgumentException.class, () -> plan.toggle(Confirmation.MOD_RISK));
    }

    @Test void mixedGroupCountsAnAllDefaultRowOnlyOnceAndOnlyWhenChosen() {
        var prefs = MigrationItem.simple(Category.NEI_PREFS, "prefs.cfg", "Preferences");
        var diff = fields(prefs, "a", "b");
        for (String key : diff.changes.keySet())
            diff.changedDefaults.put(key, new SettingsReview.DefaultChange("24", "17", true));
        var bookmarks = MigrationItem.simple(Category.NEI_GLOBAL, "bookmarks.ini", "Bookmarks");
        var items = List.of(prefs, bookmarks);
        items.forEach(MigrationItem::sealObservation);
        var choices = new MigrationSelection(MigrationPlan.Mode.EXPORT, items);
        var mixed = List.of(Category.NEI_PREFS, Category.NEI_GLOBAL);
        choices.apply(Preset.ALL);
        assertFalse(choices.summary().group(List.of(Category.NEI_PREFS)).showCount());
        assertEquals(new Group(ITEMS, 1, 1, 2, 0, 0), choices.summary().group(mixed));
        assertTrue(choices.toggleSetting(prefs, "prefs.cfg", "a"));
        assertEquals(new Group(ITEMS, 2, 2, 2, 0, 0), choices.summary().group(mixed));
        assertTrue(choices.toggleSetting(prefs, "prefs.cfg", "b"));
        var plan = choices.freeze(null);
        choices.apply(Preset.CLEAR);
        assertEquals(new Group(ITEMS, 0, 1, 2, 0, 0), choices.summary().group(mixed));
        assertEquals(new Group(ITEMS, 2, 2, 2, 0, 0), plan.summary.group(mixed));
    }

    @Test void presetsNeverGrantRiskConsentAndRecountWorldsSeparately() {
        var nodes = MigrationItem.nodes("TCNodeTracker/test", "test", "Nodes", false);
        nodes.assessRisk(MigrationItem.Risk.TC_NODES);
        var world = MigrationItem.world(new WorldSnapshot("Test", "Test", "", 1L, null,
            Map.of("saves/Test/level.dat", List.of(7L, 1L)), Map.of()));
        var items = List.of(nodes, world);
        items.forEach(MigrationItem::sealObservation);
        var choices = new MigrationSelection(MigrationPlan.Mode.EXPORT, items);
        choices.apply(Preset.ALL);
        var online = List.of(Category.TC_NODES);
        assertEquals(MigrationSelection.ToggleResult.NEEDS_CONFIRMATION, choices.toggle(nodes));
        assertEquals(new Group(ITEMS, 0, 1, 0, 0, 1), choices.summary().group(online));
        choices.apply(Preset.ALL);
        assertNull(choices.pendingRisk());
        assertFalse(choices.acceptPendingRisk());
        assertEquals(MigrationSelection.ToggleResult.NEEDS_CONFIRMATION, choices.toggle(nodes));
        assertTrue(choices.acceptPendingRisk());
        assertEquals(new Group(ITEMS, 1, 1, 0, 1, 0), choices.summary().group(online));
        assertEquals(1, choices.summary().dataItems);
        choices.apply(Preset.WORLDS);
        assertEquals(1, choices.summary().worlds);
        assertEquals(0, choices.summary().dataItems);
        var plan = choices.freeze(null);
        assertTrue(plan.required.isEmpty());
        assertNull(plan.pendingConfirmation());
        assertEquals(new Group(ITEMS, 0, 1, 0, 0, 1), choices.summary().group(online));
        choices.apply(Preset.RECOMMENDED);
        assertEquals(0, choices.summary().selectedItems);
    }

    @Test void reviewFreezesExactFieldsAndWorldCompanionsWithoutRecopyingFacts() {
        MigrationItem row = MigrationItem.simple(MigrationItem.Category.GAME, "options.txt", "Fixture");
        row.choose(true);
        assertFalse(row.selected(), "Unobserved native settings cannot authorize a write");
        assertFalse(row.settings().includesSetting("options.txt", "unobserved"));
        var diff = fields(row, "a", "b", "c");
        diff.changedDefaults.put("b", new SettingsReview.DefaultChange("old", "new"));
        row.sealObservation();
        row.choose(true);
        assertEquals(2, row.settings().selectedSettingCount());
        assertFalse(row.settings().includesSetting("options.txt", "b"));
        row.toggleSetting("options.txt", "b");
        assertEquals(3, row.settings().selectedSettingCount());
        row.chooseOrdinary(false);
        assertEquals(1, row.settings().selectedSettingCount());

        Map<String, List<Long>> stamps = new java.util.LinkedHashMap<>();
        stamps.put("saves/Foo/level.dat", List.of(5L, 1L));
        stamps.put("journeymap/data/sp/Foo/DIM0/tile.png", List.of(7L, 1L));
        var save = new WorldSnapshot("Foo", "World", "", 1L, null, stamps,
            Map.of("journeymap/data/sp/Foo", MigrationItem.Companion.MAP));
        MigrationItem world = MigrationItem.world(save);
        world.sealObservation();
        world.choose(true);
        var plan = new MigrationSelection(MigrationPlan.Mode.EXPORT, List.of(row, world)).freeze(null);
        MigrationItem exact = plan.selection().get(0), exactWorld = plan.selection().get(1);
        assertSame(row.settings().comparisons(), exact.settings().comparisons());
        assertSame(plan.selection(), plan.selection());
        row.choose(true);
        world.include(MigrationItem.Companion.MAP, false);
        assertTrue(exact.settings().includesSetting("options.txt", "b"));
        assertFalse(exact.settings().includesSetting("options.txt", "a"));
        assertTrue(exactWorld.includes(MigrationItem.Companion.MAP));
        assertEquals(12L, exactWorld.bytes());
        assertEquals(5L, world.bytes());
        assertThrows(IllegalStateException.class, () -> exact.choose(false));
        assertThrows(UnsupportedOperationException.class, () -> exact.files().clear());
        assertThrows(UnsupportedOperationException.class, () -> exact.settings().comparisons().get("options.txt").changes.clear());
    }

    private static SettingsReview.FilePreview fields(MigrationItem item, String... keys) {
        var diff = new SettingsReview.FilePreview();
        for (String key : keys) diff.changes.put(key, new SettingsReview.SettingChange("17", "24"));
        item.files().add(item.sourceRelDir);
        item.settings().comparisons().put(item.sourceRelDir, diff);
        return diff;
    }
}
