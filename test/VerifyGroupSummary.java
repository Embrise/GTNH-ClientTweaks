import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Companion;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.MigrationPlan.Preset;
import gtnhclienttweaks.migration.model.WorldSnapshot;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupChoice;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupSummary;
import gtnhclienttweaks.migration.model.MigrationSelection.ToggleResult;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The group checkbox controls ordinary choices, while the total separately includes confirmed risks. */
public final class VerifyGroupSummary {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static void summary(List<MigrationItem> items, int total, int ordinary, int selectedOrdinary,
            int confirmed, int pending, int unavailable, GroupChoice choice, boolean partial) {
        GroupSummary result = MigrationSelection.summarizeGroup(items);
        check(result.total == total && result.ordinary == ordinary && result.ordinarySelected == selectedOrdinary
            && result.confirmedRisk == confirmed && result.pendingRisk == pending
            && result.selected() == selectedOrdinary + confirmed && result.riskCount() == confirmed + pending
            && result.unavailable() == unavailable && result.choice == choice && result.partial() == partial,
            "Inconsistent group summary for " + choice + ", expected total " + total + ", selected " + (selectedOrdinary + confirmed));
        check(MigrationSelection.groupChoice(items) == choice, "Group commands and totals must share the same checkbox state");
    }

    private static MigrationItem risk(String name) {
        MigrationItem item = MigrationItem.simple(Category.NEI_GLOBAL, name, "Fixture");
        item.assessRisk(Risk.NEI_CONFLICT);
        return item;
    }

    private static MigrationItem empty(String name) {
        return new MigrationItem(Category.NEI_GLOBAL, name, name, null, "Fixture", true);
    }

    public static void run() {
        MigrationItem game = MigrationItem.simple(Category.GAME, "options.txt", "Fixture");
        MigrationItem.FilePreview file = new MigrationItem.FilePreview();
        file.changes.put("gamma", new MigrationItem.SettingChange("0.1", "0.4"));
        file.changes.put("clouds", new MigrationItem.SettingChange("false", "true"));
        game.files.add("options.txt");
        game.filePreviews.put("options.txt", file);
        MigrationItem ordinary = MigrationItem.simple(Category.SERVERS_DAT, "server.example.test", "Fixture");
        MigrationItem pending = risk("pending"), confirmed = risk("confirmed");
        MigrationItem unavailable = empty("empty"), emptyRisk = empty("empty-risk");
        emptyRisk.assessRisk(Risk.NEI_CONFLICT);
        List<MigrationItem> all = Arrays.asList(game, ordinary, pending, confirmed, unavailable, emptyRisk);
        List<MigrationItem> normal = Arrays.asList(game, ordinary);
        List<MigrationItem> riskOnly = Arrays.asList(pending, confirmed);
        List<MigrationItem> mixed = Arrays.asList(game, ordinary, pending, confirmed);
        MigrationSelection selection = new MigrationSelection(all);

        summary(Collections.emptyList(), 0, 0, 0, 0, 0, 0, GroupChoice.UNAVAILABLE, false);
        summary(Arrays.asList(unavailable, emptyRisk), 2, 0, 0, 0, 0, 2, GroupChoice.UNAVAILABLE, false);
        check(!selection.toggleGroup(Arrays.asList(unavailable, emptyRisk)), "No selectable item means no group action");
        summary(normal, 2, 2, 0, 0, 0, 0, GroupChoice.NONE, false);
        check(selection.toggleSetting(game, "options.txt", "clouds") && game.partial(), "One setting is partial");
        summary(Collections.singletonList(game), 1, 1, 1, 0, 0, 0, GroupChoice.SOME, true);
        summary(normal, 2, 2, 1, 0, 0, 0, GroupChoice.SOME, true);
        check(selection.toggleGroup(normal) && game.selected() && !game.partial() && ordinary.selected(),
            "Selecting a partial group fills ordinary choices");
        summary(normal, 2, 2, 2, 0, 0, 0, GroupChoice.ALL, false);

        summary(riskOnly, 2, 0, 0, 0, 2, 0, GroupChoice.UNAVAILABLE, false);
        summary(mixed, 4, 2, 2, 0, 2, 0, GroupChoice.ALL, true);
        check(selection.toggle(confirmed) == ToggleResult.NEEDS_CONFIRMATION && selection.acceptPendingRisk(),
            "A confirmation is independent of a group checkbox");
        summary(riskOnly, 2, 0, 0, 1, 1, 0, GroupChoice.UNAVAILABLE, true);
        summary(mixed, 4, 2, 2, 1, 1, 0, GroupChoice.ALL, true);
        check(!selection.toggleGroup(riskOnly) && confirmed.selected() && !pending.selected(),
            "Risk-only group cannot grant or revoke confirmation");
        check(selection.toggleGroup(mixed) && !game.selected() && !ordinary.selected()
            && confirmed.selected() && confirmed.approvedRisk(Risk.NEI_CONFLICT) && !pending.selected(),
            "Clearing ordinary choices preserves confirmed risks");
        summary(mixed, 4, 2, 0, 1, 1, 0, GroupChoice.NONE, true);
        check(selection.toggleGroup(mixed) && game.selected() && ordinary.selected()
            && confirmed.approvedRisk(Risk.NEI_CONFLICT) && !pending.selected(),
            "Selecting ordinary choices never confirms a pending risk");
        check(selection.toggle(pending) == ToggleResult.NEEDS_CONFIRMATION && selection.acceptPendingRisk(),
            "Confirm the remaining risk explicitly");
        summary(mixed, 4, 2, 2, 2, 0, 0, GroupChoice.ALL, false);
        summary(riskOnly, 2, 0, 0, 2, 0, 0, GroupChoice.UNAVAILABLE, false);
        summary(all, 6, 2, 2, 2, 0, 2, GroupChoice.ALL, true);
        check(!unavailable.selected() && !emptyRisk.selected(), "Empty rows contribute no choice or pending consent");
        revisions();
    }

    private static void revisions() {
        MigrationItem game = MigrationItem.simple(Category.GAME, "options.txt", "Fixture");
        MigrationItem.FilePreview file = new MigrationItem.FilePreview();
        file.changes.put("gamma", new MigrationItem.SettingChange("0.1", "0.4"));
        file.changes.put("clouds", new MigrationItem.SettingChange("false", "true"));
        game.files.add("options.txt");
        game.filePreviews.put("options.txt", file);
        MigrationItem consent = risk("consent");
        MigrationItem stale = MigrationItem.simple(Category.GAME, "old", "Fixture");
        Map<String, List<Long>> stamps = new LinkedHashMap<>();
        stamps.put("saves/Test/level.dat", Arrays.asList(8L, 1L));
        stamps.put("journeymap/data/sp/Test/waypoints/example.json", Arrays.asList(4L, 1L));
        Map<String, Companion> companions = new LinkedHashMap<>();
        companions.put("journeymap/data/sp/Test", Companion.MAP);
        MigrationItem world = MigrationItem.world(new WorldSnapshot("Test", "Fixture", "", 1L,
            new byte[0], stamps, companions));
        MigrationSelection selection = new MigrationSelection(Arrays.asList(game, consent, world));

        check(selection.revision() == 0 && selection.toggle(stale) == ToggleResult.UNCHANGED
            && !selection.toggleGroup(Arrays.asList(game, stale))
            && !selection.toggleFile(game, "not-present")
            && !selection.toggleSetting(game, "options.txt", "not-present")
            && !selection.toggleCompanion(world, Companion.MAP)
            && !selection.toggleGroup(Collections.singletonList(consent))
            && selection.revision() == 0, "Invalid or unavailable commands cannot invalidate selection statistics");
        check(selection.toggle(consent) == ToggleResult.NEEDS_CONFIRMATION && selection.revision() == 0,
            "Asking about a risk is not selecting it");
        selection.cancelPendingRisk();
        check(!selection.acceptPendingRisk() && selection.revision() == 0, "Canceled consent does not change choices");
        check(selection.toggleSetting(game, "options.txt", "gamma") && selection.revision() == 1, "Setting increments once");
        check(selection.toggleFile(game, "options.txt") && selection.revision() == 2, "File increments once");
        check(selection.toggleGroup(Collections.singletonList(game)) && selection.revision() == 3, "Group increments once");
        check(selection.toggle(game) == ToggleResult.CHANGED && selection.revision() == 4, "Item increments once");
        check(selection.toggle(consent) == ToggleResult.NEEDS_CONFIRMATION && selection.revision() == 4
            && selection.acceptPendingRisk() && selection.revision() == 5, "Only accepted risk increments");
        check(selection.toggle(world) == ToggleResult.CHANGED && selection.revision() == 6
            && selection.toggleCompanion(world, Companion.MAP) && selection.revision() == 7, "World and companion increment separately");
        selection.apply(Preset.CLEAR);
        check(selection.revision() == 8, "Preset invalidates the selection revision");
        selection.apply(Preset.CLEAR);
        check(selection.revision() == 9, "Even idempotent presets may invalidate");
    }
}
