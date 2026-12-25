package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Mouse;

/** Actual Step 3 layout and independent, explicit frozen-plan permissions. */
public final class VerifyImportReviewLayout {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static Field field(String name) throws Exception {
        Field field = MigrationScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static MigrationPlan plan(MigrationScreen screen) throws Exception {
        return (MigrationPlan) field("plan").get(screen);
    }

    private static GuiButton confirm(MigrationScreen screen) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst()
            .orElseThrow(() -> new AssertionError("Review must have confirm control"));
    }

    private static ModCheck unavailableMods() throws Exception {
        Class<?> inventory = Class.forName("gtnhclienttweaks.migration.pack.Inventory");
        Constructor<ModCheck> ctor = ModCheck.class.getDeclaredConstructor(inventory, inventory, boolean.class);
        ctor.setAccessible(true);
        ModCheck mods = ctor.newInstance(null, null, false);
        check(mods.requiresWorldConfirmation(), "Fixture supplies an actual unavailable inventory risk");
        return mods;
    }

    private static MigrationScreen fixture(int width, boolean archive, boolean worlds, boolean risky,
            long[] time) throws Exception {
        MigrationScreen screen = new MigrationScreen(null, () -> time[0]);
        screen.field_146294_l = width;
        screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
        HomePage.Task task = archive ? HomePage.Task.ZIP : HomePage.Task.INSTANCE;
        Path source = Paths.get("/opt/fixture/very-long-source-location/another-long-path-segment/previous-client/"
            + (archive ? "fixture-package.zip" : ".minecraft"));
        DiscoveredSource origin = new DiscoveredSource(source, archive, "Previous Client", "",
            "Previous Client", "GTNH 2.9.1", "", archive ? "Fixture archive note" : "", "",
            2048L, 0L);
        MigrationItem item = MigrationItem.simple(worlds ? Category.WORLD : Category.SHOTS,
            worlds ? "saves/FixtureWorld" : "screenshots/fixture.png", "Fixture");
        item.choose(true);
        List<MigrationItem> items = Collections.singletonList(item);
        Constructor<MigrationPreview> ctor = MigrationPreview.class.getDeclaredConstructor(MigrationPreview.Mode.class,
            Path.class, DiscoveredSource.class, List.class, ModCheck.class, ScanCoverage.class, SettingsSnapshot.class,
            String.class);
        ctor.setAccessible(true);
        MigrationPreview preview = ctor.newInstance(task.mode(), screen.field_146297_k.field_71412_D.toPath(),
            origin, items, risky ? unavailableMods() : null, new ScanCoverage(), new SettingsSnapshot(), "");
        field("task").set(screen, task);
        field("instance").set(screen, "Current Client");
        screen.bindPreview(preview);
        screen.clickCenter(confirm(screen));
        check(field("page").get(screen) == MigrationScreen.Page.REVIEW, "Actual next button must enter review");
        return screen;
    }

    private static void wheel(MigrationScreen screen, int x, int y, int delta) {
        Mouse.eventX = Mouse.x = (x * screen.field_146297_k.field_71443_c + screen.field_146294_l - 1)
            / screen.field_146294_l;
        Mouse.eventY = Mouse.y = ((screen.field_146295_m - y - 1) * screen.field_146297_k.field_71440_d
            + screen.field_146295_m - 1) / screen.field_146295_m;
        Mouse.event = Mouse.accumulated = delta;
        try { screen.func_146269_k(); }
        finally { Mouse.event = Mouse.accumulated = 0; }
    }

    private static void geometry(MigrationScreen screen, boolean archive, int expected) throws Exception {
        PageLayout frame = screen.frame;
        check(screen.reviewConsents.size() == expected, "Only needed permissions use fixed controls");
        check(frame.importReviewCard != null && frame.importCardHeight >= 24,
            "Complete top paths retain a real readable viewport at every size");
        check(frame.importPathTop >= frame.cardTop && frame.importPathTop + frame.importCardHeight < frame.listY,
            "Path card does not overlap the review tree");
        check(screen.list.capacity >= 1 && frame.listY + frame.rowH <= frame.listEnd,
            "At least one review row remains visible");
        int statusY = field("reviewStatusY").getInt(screen);
        for (MigrationScreen.ReviewConsent c : screen.reviewConsents) {
            check(c.x >= frame.left && c.x + c.width <= frame.actionRight
                && c.y >= frame.listEnd && c.y + c.height < frame.footerY
                && statusY < c.y, "Consent neither intrudes into list/status nor covers footer buttons");
        }
        if (expected == 2) {
            MigrationScreen.ReviewConsent a = screen.reviewConsents.get(0), b = screen.reviewConsents.get(1);
            check(a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y,
                "Independent permissions do not overlap");
        }
        check(screen.list.rows.stream().noneMatch(r -> "review:identity".equals(r.inspectKey)
                || "review:sourceClosed".equals(r.inspectKey) || r.mark != null),
            "Review tree does not duplicate identity or editable permission rows");
        DetailRenderer.DetailCard paths = frame.importReviewCard;
        check(paths.entries.stream().filter(e -> e.isPath).count() == 2
            && paths.entries.stream().anyMatch(e -> e.value.replace('\\', '/').contains("very-long-source-location"))
            && paths.entries.stream().anyMatch(e -> e.value.equals(screen.field_146297_k.field_71412_D.toPath()
                .toAbsolutePath().normalize().toString())),
            "Both actual complete paths are kept in the same top card");
        check(paths.entries.stream().anyMatch(e -> e.value.contains("Fixture archive note")) == archive,
            "Archive note is present only for the archive which actually supplied it");
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        check(screen.field_146289_q.positions.values().stream().anyMatch(pos -> pos[0] >= frame.left
            && pos[0] < frame.actionRight && pos[1] >= frame.importPathTop + 7
            && pos[1] + 9 <= frame.importPathTop + frame.importCardHeight - 7), "At least one actual path line is painted");
        MigrationPlan original = plan(screen);
        if (paths.maxScroll > 0) {
            int x = frame.actionRight - 15, y = frame.importPathTop + 9;
            wheel(screen, x, y, -120);
            check(paths.scrollY > 0 && plan(screen) == original, "Pointer over the fixed path card scrolls only that card");
            while (paths.scrollY < paths.maxScroll) {
                int old = paths.scrollY;
                wheel(screen, x, y, -120);
                check(paths.scrollY > old, "Complete path card must scroll to its actual end");
            }
        }
    }

    private static MigrationScreen.ReviewConsent consent(MigrationScreen screen, boolean source) {
        return screen.reviewConsents.stream().filter(c -> c.source == source).findFirst().get();
    }

    private static void permissions(MigrationScreen screen) throws Exception {
        MigrationPlan initial = plan(screen);
        check(!initial.sourceClosed && !initial.modRiskAccepted && !confirm(screen).field_146124_l,
            "Neither permission is implicitly granted");
        for (MigrationScreen.ReviewConsent c : screen.reviewConsents) {
            screen.func_73864_a(c.x + 18, c.y + 3, 0);
            screen.func_73864_a(c.x + 3, c.y + 3, 1);
            wheel(screen, c.x + 3, c.y + 3, -120);
        }
        check(plan(screen) == initial && !confirm(screen).field_146124_l,
            "Consent label, right-click and wheel never grant permission");
        MigrationScreen.ReviewConsent source = consent(screen, true);
        screen.func_73864_a(source.x + 3, source.y + 3, 0);
        MigrationPlan one = plan(screen);
        check(one.sourceClosed && !one.modRiskAccepted && !confirm(screen).field_146124_l,
            "Source mark alone grants only source permission");
        MigrationScreen.ReviewConsent mods = consent(screen, false);
        screen.func_73864_a(mods.x + 3, mods.y + 3, 0);
        MigrationPlan both = plan(screen);
        check(both.sourceClosed && both.modRiskAccepted && confirm(screen).field_146124_l,
            "Only both explicit marks unlock the final import button");
        // Do not press the final import button. Revocation must work before any actual write.
        source = consent(screen, true);
        screen.func_73864_a(source.x + 3, source.y + 3, 0);
        check(!plan(screen).sourceClosed && plan(screen).modRiskAccepted && !confirm(screen).field_146124_l,
            "Explicit revocation affects only the matching permission");
    }

    private static void disclosure(MigrationScreen screen, long[] time) throws Exception {
        MigrationPlan frozen = plan(screen);
        ItemList.Row group = screen.list.rows.stream().filter(r -> r.inspectKey.equals("review:group:singleplayer"))
            .findFirst().orElseThrow(() -> new AssertionError("World group in actual review"));
        screen.list.scroll(screen.list.rows.indexOf(group));
        int index = screen.list.rows.indexOf(group);
        check(index >= screen.list.offset && index < screen.list.offset + screen.list.capacity,
            "World group must be accessible");
        int x = screen.list.rowLeft(group) + SelectionView.TITLE_INSET + 2;
        int y = screen.list.rowY(index) + 5;
        screen.func_73864_a(x, y, 0);
        time[0] += 100_000_000L;
        screen.func_73864_a(x, y, 0);
        check(plan(screen) == frozen && screen.list.rows.stream().anyMatch(r -> r.depth > 0),
            "Double-click discloses read-only group without changing frozen plan");
        group = screen.list.rows.stream().filter(r -> r.inspectKey.equals("review:group:singleplayer")).findFirst().get();
        screen.list.scroll(screen.list.rows.indexOf(group));
        screen.func_73864_a(screen.list.right - 10, screen.list.rowY(screen.list.rows.indexOf(group)) + 5, 0);
        check(plan(screen) == frozen && screen.list.rows.stream().noneMatch(r -> r.depth > 0),
            "Explicit disclosure close keeps the same frozen plan");
    }

    public static void run() throws Exception {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{320, 732, 1280}) {
                    long[] time = {1_000_000_000L};
                    MigrationScreen none = fixture(width, false, false, true, time);
                    geometry(none, false, 0);
                    check(confirm(none).field_146124_l, "No worlds means no world permission gate");
                    MigrationScreen sourceOnly = fixture(width, false, true, false, time);
                    geometry(sourceOnly, false, 1);
                    check(consent(sourceOnly, true).source && !confirm(sourceOnly).field_146124_l,
                        "Instance world requires only closure when no mod risk exists");
                    MigrationScreen zip = fixture(width, true, true, true, time);
                    geometry(zip, true, 1);
                    check(!consent(zip, false).source && !confirm(zip).field_146124_l,
                        "Archive has no open-client gate, but its mod risk remains explicit");
                    MigrationScreen both = fixture(width, false, true, true, time);
                    geometry(both, false, 2);
                    disclosure(both, time);
                    permissions(both);
                }
            }
        } finally {
            Mouse.event = Mouse.accumulated = 0;
            I18n.setLanguage(previous);
        }
    }
}
