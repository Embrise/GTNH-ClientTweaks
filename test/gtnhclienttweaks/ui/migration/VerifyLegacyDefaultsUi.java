package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.DefaultChange;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.pack.ModCheck;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.resources.I18n;

/** Folded bulk-select -> visible status -> explicit read-only review, without guessing defaults. */
final class VerifyLegacyDefaultsUi {
    private static final String OPTIONS = "options.txt";
    private static final String COMPENDIUM = "key_key.openCompendium";
    private static final String RADIAL = "key_key.gt.open_radial_menu";
    private static final String PLACE = "key_key.placeItem";

    static void run() throws Exception {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"zh_CN", "en_US"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{320, 732, 1280}) verify(width);
            }
        } finally { I18n.setLanguage(previous); }
    }

    private static void legacy(FilePreview preview, String key, String code) {
        preview.changes.put(key, new SettingChange("31", code));
        preview.legacyDefaults.put(key, new DefaultChange(code, "0"));
    }

    private static void verify(int width) throws Exception {
        MigrationItem keys = MigrationItem.simple(Category.KEYS, OPTIONS, "keys");
        keys.files.add(OPTIONS);
        FilePreview file = new FilePreview();
        file.changes.put("key_key.jump", new SettingChange("57", "29"));
        legacy(file, COMPENDIUM, "25");
        legacy(file, RADIAL, "24");
        legacy(file, PLACE, "47");
        keys.filePreviews.put(OPTIONS, file);
        keys.choose(true);
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146294_l = width;
        screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
        List<MigrationItem> items = Arrays.asList(keys);
        Method bind = VerifyMigrationScreen.class.getDeclaredMethod("bindFixture", MigrationScreen.class,
            HomePage.Task.class, List.class, DiscoveredSource.class, ModCheck.class);
        bind.setAccessible(true);
        bind.invoke(null, screen, HomePage.Task.INSTANCE, items,
            new DiscoveredSource(Paths.get("legacy-fixture"), false, "fixture", ""), null);
        press(screen, 23);
        check(screen.list.rows.stream().allMatch(row -> row.depth == 0), "All ordinary keeps the tree folded");
        check(keys.selectedOrdinaryCount(OPTIONS) == 1 && keys.selectedLegacyCount(OPTIONS) == 0,
            "All ordinary must not acquire legacy choices");
        check(screen.list.rows.stream().anyMatch(row -> "1/4".equals(row.rightMeta)
                && row.description.equals(L10n.tr("gtnhclienttweaks.migration.group.personalDesc")))
                && screen.list.rows.stream().noneMatch(row -> row.description.contains(DetailContent.legacyStatus(0, 3))),
            "Collapsed group keeps its real purpose and normal selected/available count, with old-default details at the footer");
        ItemList.Row nativeFile = new PreferenceRows((MigrationSelection) read(screen, "choices"), false, () -> {})
            .root(keys, keys.category.tag(), () -> {});
        check(nativeFile.description.equals(PreferenceNames.filePurpose(OPTIONS, Category.KEYS))
                && "1/4".equals(nativeFile.rightMeta) && nativeFile.mark == ItemList.Mark.ALL,
            "File keeps its purpose and actual count; ordinary bulk mark never claims it selected the exceptional keys");
        check(nativeFile.detailCard.entries.stream().anyMatch(entry ->
                L10n.tr("gtnhclienttweaks.migration.legacy.notice").equals(entry.note)),
            "Only the actual exceptional setting has the short visible note");
        visibleStatus(screen, 0, 3);
        openSummary(screen);
        check(screen.frame.pageCards.stream().flatMap(card -> card.entries.stream())
            .anyMatch(entry -> entry.value != null && entry.value.equals(DetailContent.legacyNote(OPTIONS, COMPENDIUM, "25", "0"))),
            "Explicit list exposes reliable old/new defaults, including the unselected item");
        press(screen, 0);
        press(screen, 3);
        MigrationPlan frozen = (MigrationPlan) read(screen, "plan");
        check(frozen.legacyTotal == 3 && frozen.legacySelected == 0 && frozen.changes == 1,
            "Unexpanded All -> next retains all three actual current values");
        visibleStatus(screen, 0, 3);
        check(screen.list.rows.stream().noneMatch(row -> "review:legacy".equals(row.inspectKey)),
            "Review uses the one explicit footer action, without duplicating old defaults as a tree group");
        ReviewFooter footer = screen.frame.reviewFooter;
        int feedback = footer.feedbackY, legacy = footer.legacyY;
        Field error = MigrationScreen.class.getDeclaredField("error");
        error.setAccessible(true);
        error.set(screen, "A long fixture error with details which must not cover the legacy action.");
        visibleStatus(screen, 0, 3);
        String errorLink = L10n.tr("gtnhclienttweaks.migration.err.details");
        int[] errorPos = screen.field_146289_q.positions.get(errorLink);
        String legacyLink = L10n.tr("gtnhclienttweaks.migration.legacy.view");
        int[] legacyPos = screen.field_146289_q.positions.get(legacyLink);
        check(errorPos != null && errorPos[0] == footer.errorActionX && errorPos[1] == feedback
            && !footer.legacyHit(errorPos[0], errorPos[1]), "Error and legacy draw and hit distinct fixed rows");
        check(legacyPos != null && legacyPos[0] == footer.legacyActionX && legacyPos[1] == legacy
                && footer.legacyHit(legacyPos[0], legacyPos[1]) && !footer.errorHit(legacyPos[0], legacyPos[1]),
            "Actual legacy action uses its own independent painted row and hit region");
        check(footer.statusRight == (screen.frame.useSidePanel ? screen.list.right : screen.frame.actionRight)
            && errorPos[0] + screen.field_146289_q.func_78256_a(errorLink) == footer.statusRight
            && legacyPos[0] + screen.field_146289_q.func_78256_a(legacyLink) == footer.statusRight
            && !footer.errorHit(footer.statusRight, feedback) && !footer.legacyHit(footer.statusRight, legacy),
            "Both visible idle actions end at the measured lane boundary; no hit leaks across it");
        screen.func_73864_a(errorPos[0] + 1, errorPos[1] + 1, 1);
        check(!Boolean.TRUE.equals(read(screen, "readingError")), "Right click cannot open error");
        screen.func_73864_a(errorPos[0] + 1, errorPos[1] + 1, 0);
        check(Boolean.TRUE.equals(read(screen, "readingError")), "Actual error link opens details");
        press(screen, 0);
        check(read(screen, "plan") == frozen && screen.frame.reviewFooter.feedbackY == feedback
            && screen.frame.reviewFooter.legacyY == legacy, "Error reading restores layout and frozen plan");
        openSummary(screen);
        press(screen, 0);
        check(read(screen, "plan") == frozen, "Reading details does not refreeze");
        error.set(screen, "");
        press(screen, 0);
        MigrationSelection choices = (MigrationSelection) read(screen, "choices");
        check(choices.toggleSetting(keys, OPTIONS, COMPENDIUM), "Individual old-default selection remains possible");
        screen.func_73866_w_();
        press(screen, 23);
        check(keys.includesSetting(OPTIONS, COMPENDIUM) && !keys.includesSetting(OPTIONS, RADIAL)
            && !keys.includesSetting(OPTIONS, PLACE), "All ordinary preserves only deliberately selected legacy value");
        visibleStatus(screen, 1, 3);
        press(screen, 3);
        MigrationPlan selected = (MigrationPlan) read(screen, "plan");
        check(selected.legacySelected == 1 && selected.changes == 2, "Frozen choice includes only deliberate default");
        visibleStatus(screen, 1, 3);
    }

    private static void visibleStatus(MigrationScreen screen, int selected, int total) {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        check(screen.field_146289_q.drawn.contains(DetailContent.legacyStatus(selected, total)),
            "Visible footer must expose the selected AND retained counts: " + screen.field_146289_q.drawn);
        check(screen.field_146289_q.drawn.contains(L10n.tr("gtnhclienttweaks.migration.legacy.view")),
            "Explicit summary link must be drawn");
    }

    private static void openSummary(MigrationScreen screen) throws Exception {
        ReviewFooter footer = screen.frame.reviewFooter;
        int y = footer == null ? screen.frame.panelBottom - 61 + 1 : footer.legacyY + 1;
        String view = L10n.tr("gtnhclienttweaks.migration.legacy.view");
        int x = footer == null ? screen.frame.actionRight - screen.field_146289_q.func_78256_a(view) + 1
            : footer.legacyActionX + 1;
        screen.func_73864_a(x, y, 0);
        check(Boolean.TRUE.equals(read(screen, "readingLegacy")) && screen.frame.compactLayout
            && screen.field_146292_n.stream().noneMatch(b -> b.field_146127_k == 3),
            "The actual status link opens a separate explicit read-only summary, not a migration button");
    }

    private static Object read(MigrationScreen screen, String name) throws Exception {
        Field field = MigrationScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(screen);
    }

    private static void press(MigrationScreen screen, int id) {
        for (GuiButton button : screen.field_146292_n) if (button.field_146127_k == id && button.field_146124_l) {
            screen.clickCenter(button);
            return;
        }
        throw new AssertionError("Missing button " + id);
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
