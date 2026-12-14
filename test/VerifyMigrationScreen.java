package gtnhclienttweaks.ui;

import gtnhclienttweaks.migration.MigrationItem;
import java.lang.reflect.Field;
import java.util.List;
import net.minecraft.client.gui.GuiButton;

public final class VerifyMigrationScreen {
    private static Field field(String name) throws Exception {
        Field f = MigrationScreen.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void click(MigrationScreen screen, int index, boolean action) throws Exception {
        int x = action ? field("right").getInt(screen) - 30 : field("left").getInt(screen) + 5;
        screen.func_73864_a(x, field("listY").getInt(screen) + index * 28 + 8, 0);
    }

    private static void press(MigrationScreen screen, int id) {
        for (GuiButton b : screen.field_146292_n) if (b.field_146127_k == id && b.field_146124_l) {
            screen.func_146284_a(b);
            return;
        }
        throw new AssertionError("Missing button " + id);
    }

    // Exercise the scanned fixture through real click handlers without starting Minecraft.
    public static void check(List<MigrationItem> items) throws Exception {
        for (int width : new int[]{320, 732, 1280}) {
            MigrationScreen screen = new MigrationScreen(null);
            screen.field_146294_l = width;
            screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
            field("items").set(screen, items);
            field("instance").set(screen, "test");
            for (Object page : field("page").getType().getEnumConstants()) {
                if ("SELECT".equals(page.toString())) field("page").set(screen, page);
            }
            screen.func_73866_w_();
            press(screen, 20);
            click(screen, 1, true);
            click(screen, 0, false);
            for (MigrationItem item : items) {
                if (item.category == MigrationItem.Category.SERVERS_DAT && item.selected) throw new AssertionError("Address");
                if (item.category == MigrationItem.Category.JM_MP && !item.selected) throw new AssertionError("Map");
            }
            click(screen, 0, true);
            click(screen, 1, false);
            if (items.stream().filter(i -> i.category == MigrationItem.Category.SERVERS_DAT && i.selected).count() != 1)
                throw new AssertionError("Single address");
            press(screen, 0);
            if (width == 320) screen.func_146274_d();
            click(screen, width == 320 ? 2 : 3, false);
            click(screen, 0, false);
            press(screen, 0);
            if (items.stream().anyMatch(i -> i.risk() != null && i.selected)) throw new AssertionError("Cancel");
            click(screen, 0, false);
            press(screen, 3);
            if (items.stream().noneMatch(i -> i.risk() != null && i.selected)) throw new AssertionError("Confirm");
            press(screen, 0);
            press(screen, 20);
            if (items.stream().anyMatch(i -> i.risk() != null && i.selected)) throw new AssertionError("Reset");
            press(screen, 3);
            if (!"REVIEW".equals(field("page").get(screen).toString())) throw new AssertionError("Review");
        }
    }
}
