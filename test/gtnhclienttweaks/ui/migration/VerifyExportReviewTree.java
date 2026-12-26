package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;

/** Run export confirmation clicks through the same real review entry as import. */
public final class VerifyExportReviewTree {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Field field(String name) throws Exception {
        Field result = MigrationScreen.class.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static MigrationScreen fixture(int width, long[] now) throws Exception {
        MigrationScreen screen = new MigrationScreen(null, () -> now[0]);
        screen.field_146294_l = width;
        screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
        HomePage.Task task = HomePage.Task.EXPORT;
        Path game = screen.field_146297_k.field_71412_D.toPath();
        DiscoveredSource source = new DiscoveredSource(game, false, "Current Client", "",
            "Current Client", "GTNH 2.9.3", "", "", "", 2048L, 0L);
        MigrationItem item = MigrationItem.simple(MigrationItem.Category.SHOTS, "screenshots/fixture.png", "fixture");
        item.choose(true);
        Constructor<MigrationPreview> ctor = MigrationPreview.class.getDeclaredConstructor(MigrationPreview.Mode.class,
            Path.class, DiscoveredSource.class, List.class, ModCheck.class, ScanCoverage.class, SettingsSnapshot.class,
            String.class);
        ctor.setAccessible(true);
        MigrationPreview preview = ctor.newInstance(task.mode(), game, source, Collections.singletonList(item),
            null, new ScanCoverage(), new SettingsSnapshot(), "");
        field("task").set(screen, task);
        field("instance").set(screen, "Current Client");
        screen.bindPreview(preview);
        GuiButton next = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get();
        screen.clickCenter(next);
        check(field("page").get(screen) == MigrationScreen.Page.REVIEW, "Actual next opens export review");
        return screen;
    }

    private static ItemList.Row find(MigrationScreen screen, String key) {
        return screen.list.rows.stream().filter(r -> r.inspectKey.equals(key)).findFirst().get();
    }

    private static int visible(MigrationScreen screen, ItemList.Row row) {
        int index = screen.list.rows.indexOf(row);
        screen.list.scroll(index);
        check(index >= screen.list.offset && index < screen.list.offset + screen.list.capacity, "Row must be visible");
        return index;
    }

    private static void exercise(int width) throws Exception {
        long[] now = {1_000_000_000L};
        MigrationScreen screen = fixture(width, now);
        MigrationPlan frozen = (MigrationPlan) field("plan").get(screen);
        Path destination = screen.exportForm.destination;
        GuiTextField note = screen.exportForm.noteField;
        check(note != null && destination != null, "Export form remains available");
        screen.func_73864_a(note.xPos + 2, note.yPos + 2, 0);
        for (char c : "review note".toCharArray()) screen.func_73869_a(c, 0);
        check(screen.exportForm.exportNote.equals("review note"), "Actual note editing updates export model");
        check(screen.list.rowView == field("reviewView").get(screen), "Export and import share read-only view");
        ItemList.Row group = find(screen, "review:group:extras");
        int index = visible(screen, group), x = screen.list.rowLeft(group) + SelectionView.TITLE_INSET + 2,
            y = screen.list.rowY(index) + 5;
        screen.func_73864_a(x, y, 1);
        check(!screen.list.isExpanded(group) && !screen.list.fullDetail, "Right click is read-only");
        screen.func_73864_a(x, y, 0);
        check(!screen.list.isExpanded(group) && !screen.list.fullDetail, "First body click does not disclose or prematurely open narrow detail");
        now[0] += 100_000_000L;
        screen.func_73864_a(x, y, 0);
        group = find(screen, "review:group:extras");
        check(screen.list.isExpanded(group) && !screen.list.fullDetail, "Body double-click discloses instantly");
        index = visible(screen, group);
        screen.func_73864_a(screen.list.right - 10, screen.list.rowY(index) + 5, 0);
        group = find(screen, "review:group:extras");
        check(!screen.list.isExpanded(group), "Explicit arrow closes immediately");
        ItemList.Row destinationRow = find(screen, "review:destination");
        index = visible(screen, destinationRow);
        int previous = screen.list.offset;
        screen.func_73864_a(screen.list.rowLeft(destinationRow) + SelectionView.TITLE_INSET + 2,
            screen.list.rowY(index) + 5, 0);
        now[0] += SelectionView.DOUBLE_CLICK_NANOS + 1;
        screen.func_73876_c();
        check(screen.list.fullDetail == (width == 320), "Narrow single click opens after delay, wide stays in tree");
        if (screen.list.fullDetail) {
            screen.func_73869_a('\0', 1);
            check(!screen.list.fullDetail && screen.list.offset == previous, "Back restores list scroll");
        }
        check(field("plan").get(screen) == frozen && frozen.selection().size() == 1
            && screen.exportForm.destination.equals(destination) && screen.exportForm.exportNote.equals("review note")
            && screen.exportForm.noteField != null && screen.frame.reviewFooter == null,
            "Disclosure never changes frozen export, destination, note or consent state");
    }

    public static void run() throws Exception {
        String before = I18n.getLanguage();
        try {
            for (String language : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(language);
                for (int width : new int[]{320, 732, 1280}) exercise(width);
            }
        } finally { I18n.setLanguage(before); }
    }
}
