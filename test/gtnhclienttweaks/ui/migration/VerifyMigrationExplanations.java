package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.resources.I18n;

/** Actual screen geometry and conditional notices, using existing synthetic preview boundaries. */
public final class VerifyMigrationExplanations {
    private static final String PREFIX = "gtnhclienttweaks.migration.";
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    private static Field field(String name) throws Exception {
        Field f = MigrationScreen.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    private static GuiButton button(MigrationScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
            .orElseThrow(() -> new AssertionError("Missing button " + id));
    }
    private static void press(MigrationScreen screen, int id) {
        GuiButton b = button(screen, id);
        check(b.field_146124_l, "Required action disabled: " + id);
        screen.clickCenter(b);
    }
    private static ModCheck mods() throws Exception {
        Class<?> inventory = Class.forName("gtnhclienttweaks.migration.pack.Inventory");
        Constructor<?> ctor = inventory.getDeclaredConstructor(String.class);
        ctor.setAccessible(true);
        Object before = ctor.newInstance("GTNH 2.9.0"), after = ctor.newInstance("GTNH 2.9.3");
        Constructor<ModCheck> comparison = ModCheck.class.getDeclaredConstructor(inventory, inventory, boolean.class);
        comparison.setAccessible(true);
        ModCheck check = comparison.newInstance(before, after, false);
        check.missing = 1;
        return check;
    }
    private static void bind(MigrationScreen screen, List<MigrationItem> items, ModCheck mods) throws Exception {
        Constructor<MigrationPreview> ctor = MigrationPreview.class.getDeclaredConstructor(MigrationPreview.Mode.class,
            Path.class, DiscoveredSource.class, List.class, ModCheck.class, ScanCoverage.class, SettingsSnapshot.class, String.class);
        ctor.setAccessible(true);
        MigrationPreview preview = ctor.newInstance(MigrationPreview.Mode.INSTANCE,
            screen.field_146297_k.field_71412_D.toPath(), new DiscoveredSource(Paths.get("fixture"), false, "Fixture", ""),
            items, mods, new ScanCoverage(), new SettingsSnapshot(), "");
        field("task").set(screen, HomePage.Task.INSTANCE);
        screen.bindPreview(preview);
    }
    private static ItemList.Row row(MigrationScreen screen, String key) {
        return screen.list.rows.stream().filter(r -> key.equals(r.inspectKey)).findFirst().orElse(null);
    }
    private static String simplify(String text) { return text.replaceAll("\\s+", ""); }

    private static void note(MigrationScreen screen, String key, int precedingAction) {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        PageLayout f = screen.frame;
        check(!f.listNoteLines.isEmpty()
                && simplify(String.join("", f.listNoteLines)).equals(simplify(L10n.tr(PREFIX + key))),
            "Full localized note must be measured, not clipped or hover-only");
        for (int i = 0; i < f.listNoteLines.size(); i++) {
            String text = f.listNoteLines.get(i);
            int y = f.listNoteY + i * 10;
            check(screen.field_146289_q.drawn.contains(text) && y + 9 <= f.listY,
                "Actually painted note stays above the list");
            for (GuiButton b : screen.field_146292_n)
                check(y + 9 <= b.field_146129_i || y >= b.field_146129_i + b.field_146121_g
                    || f.left + f.listNoteWidth <= b.field_146128_h || f.left >= b.field_146128_h + b.field_146120_f,
                    "Note intersects actionable button");
        }
        if (precedingAction >= 0) {
            GuiButton b = button(screen, precedingAction);
            check(f.listNoteY >= b.field_146129_i + b.field_146121_g, "Policy is placed just below the regular presets");
        }
    }

    private static void controlsHint(MigrationScreen screen) {
        String controls = L10n.tr(PREFIX + "select.controls");
        if (!screen.frame.listNoteLines.isEmpty()) {
            note(screen, "select.controls", 23);
        } else {
            screen.field_146289_q.lines.clear();
            screen.func_73863_a(-1, -1, 0);
            check(screen.field_146289_q.drawn.stream().anyMatch(text -> text.contains(controls)),
                "Wide select screen actually paints the complete controls hint in the header");
        }
        GuiButton all = button(screen, 23);
        check(screen.frame.listY >= all.field_146129_i + 24 && screen.list.capacity > 0,
            "Visible controls hint leaves real preset buttons and at least one accessible selection row");
    }

    public static void run() throws Exception {
        String old = I18n.getLanguage();
        try {
            for (String locale : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(locale);
                for (int[] dims : new int[][]{{320,240},{732,386},{1280,720}}) {
                    verify(dims[0], dims[1]);
                    regularAllTip(dims[0], dims[1]);
                }
            }
        } finally { I18n.setLanguage(old); }
    }
    private static void regularAllTip(int width, int height) throws Exception {
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146294_l = width;
        screen.field_146295_m = height;
        MigrationItem setting = MigrationItem.simple(Category.GAME, "options.txt", "Fixture");
        setting.files.add("options.txt");
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        preview.changes.put("dual", new MigrationItem.SettingChange("new", "old"));
        preview.legacyDefaults.put("dual", new MigrationItem.DefaultChange("old", "new", true));
        setting.filePreviews.put("options.txt", preview);
        bind(screen, Arrays.asList(setting), null);
        GuiButton all = button(screen, 23);
        check(!all.field_146124_l, "Pure optional settings still disable regular all");
        controlsHint(screen);
        screen.tooltip = null;
        screen.func_73863_a(all.field_146128_h, all.field_146129_i, 0);
        check(screen.tooltip != null && simplify(String.join("", screen.tooltip)).equals(
            simplify(L10n.tr(PREFIX + "select.allRegularHint")))
            && screen.tooltip.stream().allMatch(t -> screen.field_146289_q.func_78256_a(t) <= Math.min(196, width - 32)),
            "Disabled visible button has a complete narrow-safe native tooltip");
        screen.tooltip = null;
        screen.func_73863_a(all.field_146128_h, all.field_146129_i + all.field_146121_g, 0);
        check(screen.tooltip == null && !setting.selected(), "Immediately outside the actual button does not show a tooltip or change choices");
        // Mixed ordinary and optional selection uses the very same tooltip and action contract.
        preview.changes.put("ordinary", new MigrationItem.SettingChange("now", "before"));
        bind(screen, Arrays.asList(setting), null);
        all = button(screen, 23);
        check(all.field_146124_l, "Regular all remains enabled when ordinary choices exist");
        screen.tooltip = null;
        screen.func_73863_a(all.field_146128_h + 1, all.field_146129_i + 1, 0);
        check(screen.tooltip != null, "Enabled regular-all uses the same help");
        screen.clickCenter(all);
        check(setting.includesSetting("options.txt", "ordinary") && !setting.includesSetting("options.txt", "dual"),
            "Hover and regular all never authorize optional defaults");
    }

    private static void verify(int width, int height) throws Exception {
        long[] time = {0};
        MigrationScreen screen = new MigrationScreen(null, () -> time[0]);
        screen.field_146294_l = width;
        screen.field_146295_m = height;
        field("instance").set(screen, "Fixture");
        field("currentPackVersion").set(screen, "GTNH 2.9.3");
        MigrationItem settings = MigrationItem.simple(Category.GAME, "options.txt", "Settings");
        settings.files.add("options.txt");
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        preview.changes.put("gamma", new MigrationItem.SettingChange("0.1", "0.5"));
        preview.skippedSettings.put("clouds", MigrationItem.SkipReason.TARGET_KEY_MISSING);
        settings.filePreviews.put("options.txt", preview);
        settings.choose(true);
        MigrationItem world = MigrationItem.simple(Category.WORLD, "Fixture", "Fixture");
        world.choose(false);
        bind(screen, Arrays.asList(settings, world), mods());
        GuiButton all = button(screen, 23);
        controlsHint(screen);
        screen.tooltip = null;
        screen.func_73863_a(all.field_146128_h + 1, all.field_146129_i + 1, 0);
        check(screen.tooltip == null, "No exclusions means no unnecessary help even on the regular-all button");
        ItemList.Row comparison = row(screen, "mods:summary");
        check(comparison != null && comparison.click == null
            && comparison.detailCard.entries.stream().filter(e -> L10n.tr("gtnhclienttweaks.mods.scope").equals(e.value)).count() == 1
            && comparison.detailCard.entries.stream().filter(e -> L10n.tr("gtnhclienttweaks.mods.manual").equals(e.value)).count() == 1,
            "Mod comparison stays read-only and presents original scope and needed reminder once");

        press(screen, 3);
        check(row(screen, "review:worldPolicy") == null && screen.frame.reviewFooter.consents.isEmpty() && button(screen, 3).field_146124_l,
            "No selected world means no world policy or world authorization gates");
        MigrationPlan settingsOnly = (MigrationPlan) field("plan").get(screen);
        ItemList.Row summary = row(screen, "review:summary");
        PreferenceRows.Observations skipped = new PreferenceRows.Observations();
        skipped.skipped = settingsOnly.skipped;
        check(summary.detailCard.entries.stream().anyMatch(e -> DetailContent.SelectionCounts.of(settingsOnly.selection()).label(true).equals(e.value))
            && summary.detailCard.entries.stream().filter(e -> skipped.attentionText().equals(e.value)).count() == 1
            && summary.detailCard.entries.stream().noneMatch(e -> L10n.tr(PREFIX + "plan.summary", settingsOnly.changes, settingsOnly.skipped, settingsOnly.worlds).equals(e.value)),
            "Summary detail presents actual changes and exactly one observed skip note");
        press(screen, 0);
        MigrationSelection choices = (MigrationSelection) field("choices").get(screen);
        check(choices.toggle(world) == MigrationSelection.ToggleResult.CHANGED, "Explicit world selection");
        screen.func_73866_w_();
        press(screen, 3);
        MigrationPlan pending = (MigrationPlan) field("plan").get(screen);
        ItemList.Row policy = row(screen, "review:worldPolicy");
        check(policy != null && policy.click == null && policy.mark == null
                && policy.detailCard.entries.stream().filter(e -> L10n.tr(PREFIX + "world.copyHint").equals(e.value)).count() == 1
                && screen.frame.reviewFooter.consents.size() == 2 && !button(screen, 3).field_146124_l,
            "Selected world exposes a read-only full copy policy alongside independent actual gates");
        int index = screen.list.rows.indexOf(policy);
        screen.list.scroll(index);
        check(screen.list.capacity > 0 && index >= screen.list.offset && index < screen.list.offset + screen.list.capacity,
            "World explanation remains reachable even on smallest review viewport");
        int y = screen.list.rowY(index);
        for (ReviewFooter.Consent consent : screen.frame.reviewFooter.consents)
            check(y + 28 <= consent.y, "World policy is not an overlapping permission target");
        screen.func_73864_a(screen.list.left + 14, y + 5, 0);
        time[0] += SelectionView.DOUBLE_CLICK_NANOS + 1;
        screen.func_73876_c();
        check(screen.list.inspectedRow != null && "review:worldPolicy".equals(screen.list.inspectedRow.inspectKey)
                && field("plan").get(screen) == pending && !pending.sourceClosed && !pending.modRiskAccepted,
            "Explicitly reading world policy never authorizes actions");
        if (screen.list.fullDetail) press(screen, 0);
        for (boolean source : new boolean[]{true, false}) {
            ReviewFooter.Consent c = screen.frame.reviewFooter.consents.stream().filter(consent -> consent.source == source)
                .findFirst().orElseThrow(AssertionError::new);
            screen.func_73864_a(c.x + 17, c.y + 4, 1);
            check((source ? !((MigrationPlan) field("plan").get(screen)).sourceClosed
                : !((MigrationPlan) field("plan").get(screen)).modRiskAccepted), "Right-clicking consent text cannot authorize");
            screen.func_73864_a(c.x + 17, c.y + c.height - 3, 0);
            check(source ? !button(screen, 3).field_146124_l : button(screen, 3).field_146124_l,
                "Only separate actual consent-row actions satisfy real gates");
        }
        press(screen, 0);
        choices.toggle(world);
        screen.func_73866_w_();
        press(screen, 3);
        check(row(screen, "review:worldPolicy") == null && screen.frame.reviewFooter.consents.isEmpty(), "Removing world removes scope notice and previous permissions");

        field("diskOptions").set(screen, Arrays.asList(Paths.get("drive-fixture-a"), Paths.get("drive-fixture-b")));
        Method go = MigrationScreen.class.getDeclaredMethod("go", MigrationScreen.Page.class);
        go.setAccessible(true);
        go.invoke(screen, MigrationScreen.Page.DISKS);
        note(screen, "disks.readOnly", -1);
        check(!button(screen, 3).field_146124_l, "Disk explanation does not auto-authorize scan");
    }
}
