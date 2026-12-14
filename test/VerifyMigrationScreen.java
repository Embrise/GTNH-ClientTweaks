package gtnhclienttweaks.ui;

import gtnhclienttweaks.migration.MigrationItem;
import java.lang.reflect.Field;
import java.util.List;
import org.lwjgl.input.Mouse;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import gtnhclienttweaks.BuildVersion;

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

    private static void checkEntry(GuiScreen screen, int count) {
        String header = String.join(" ", screen.field_146289_q.lines.values());
        if (screen.field_146292_n.size() != count || !header.contains("由 GTNH-ClientTweaks")
                || !header.contains("提供") || !header.contains("v" + BuildVersion.VALUE))
            throw new AssertionError("Entry header");
        for (GuiButton b : screen.field_146292_n) {
            int y = b.field_146129_i;
            if (y < 0 || y + 20 > screen.field_146295_m || b.field_146128_h < 0
                    || b.field_146128_h + b.field_146120_f > screen.field_146294_l)
                throw new AssertionError("Button outside screen");
            for (int line : screen.field_146289_q.lines.keySet()) {
                if (line < y + 20 && line + 9 > y) throw new AssertionError("Caption overlaps button");
            }
        }
    }

    // Exercise the scanned fixture through real click handlers without starting Minecraft.
    public static void check(List<MigrationItem> items) throws Exception {
        for (int width : new int[]{320, 732, 1280}) {
            MigrationScreen screen = new MigrationScreen(null);
            screen.field_146294_l = width;
            screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
            List<MigrationItem> longList = new java.util.ArrayList<>(items);
            MigrationItem address = items.stream().filter(i -> i.category == MigrationItem.Category.SERVERS_DAT)
                .findFirst().get();
            longList.addAll(java.util.Collections.nCopies(12, address));
            SettingsScreen settings = new SettingsScreen(null);
            settings.field_146294_l = width;
            settings.field_146295_m = screen.field_146295_m;
            settings.func_73866_w_();
            settings.func_73863_a(0, 0, 0);
            checkEntry(settings, 6);
            field("instance").set(screen, "test");
            screen.func_73866_w_();
            screen.func_73863_a(0, 0, 0);
            checkEntry(screen, 5);
            screen.field_146289_q.lines.clear();
            for (boolean title : new boolean[]{true, false}) {
                List<GuiButton> buttons = new java.util.ArrayList<>();
                MenuHook.addShortcuts(buttons, width, screen.field_146295_m, title);
                GuiButton left = buttons.get(0), right = buttons.get(1);
                if (left.field_146128_h != width / 2 - 155 || right.field_146128_h != width / 2 + 5
                        || left.field_146129_i != screen.field_146295_m / 6 + 42
                        || left.field_146129_i != right.field_146129_i || right.field_146124_l != title
                        || left.field_146127_k != MenuHook.SETTINGS_BUTTON_ID
                        || right.field_146127_k != MenuHook.MIGRATION_BUTTON_ID)
                    throw new AssertionError("Options shortcuts");
            }
            field("items").set(screen, longList);
            for (Object page : field("page").getType().getEnumConstants()) {
                if ("SELECT".equals(page.toString())) field("page").set(screen, page);
            }
            screen.func_73866_w_();
            press(screen, 20);
            screen.func_73863_a(0, 0, 0);
            if (screen.field_146289_q.lines.values().stream().anyMatch(t -> t.contains("GTNH-ClientTweaks")))
                throw new AssertionError("Repeated credit");
            Object placeholder = ((List<?>) field("rows").get(screen)).get(2);
            Field name = placeholder.getClass().getDeclaredField("name");
            name.setAccessible(true);
            if (!"单人存档与数据".equals(name.get(placeholder))) throw new AssertionError("Singleplayer placeholder");
            click(screen, 2, false);
            click(screen, 2, true);
            if (!"SELECT".equals(field("page").get(screen).toString())
                    || items.stream().anyMatch(i -> i.selected != i.recommended()))
                throw new AssertionError("Disabled row changed selection or page");
            click(screen, 1, true);
            Mouse.event = Mouse.accumulated = -120;
            screen.func_146269_k();
            if (field("offset").getInt(screen) != 1) throw new AssertionError("Multiplayer wheel");
            Mouse.event = 0;
            Mouse.accumulated = -120;
            screen.func_146269_k();
            if (field("offset").getInt(screen) != 2) throw new AssertionError("Multiplayer fallback");
            press(screen, 26);
            for (MigrationItem item : items) {
                if (item.category == MigrationItem.Category.SERVERS_DAT && item.selected) throw new AssertionError("Address");
                if (item.category == MigrationItem.Category.JM_MP && !item.selected) throw new AssertionError("Map");
            }
            press(screen, 41);
            if (field("offset").getInt(screen) != 0) throw new AssertionError("Tab scroll reset");
            press(screen, 40);
            click(screen, 0, false);
            if (items.stream().filter(i -> i.category == MigrationItem.Category.SERVERS_DAT && i.selected).count() != 1)
                throw new AssertionError("Single address");
            press(screen, 0);
            if (width == 320) {
                Mouse.event = Mouse.accumulated = -120;
                screen.func_146269_k();
                if (field("offset").getInt(screen) != 1) throw new AssertionError("Double scroll");
                Mouse.event = 0;
                Mouse.accumulated = 120;
                screen.func_146269_k();
                if (field("offset").getInt(screen) != 0) throw new AssertionError("Scroll up");
                for (int i = 0; i < 2; i++) {
                    Mouse.accumulated = -120;
                    screen.func_146269_k();
                }
            }
            click(screen, width == 320 ? 2 : 4, false);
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
