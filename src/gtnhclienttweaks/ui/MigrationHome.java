package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/** Home menu. Vanilla dispatches clicks on the same bounds that each action draws. */
final class MigrationHome {
    enum Task {
        INSTANCE(50, "fromOld"), EXPORT(51, "export"), ZIP(52, "import"), RESTORE(53, "restore");

        final int id;
        final String key;

        Task(int id, String key) {
            this.id = id;
            this.key = "gtnhclienttweaks.migration.home." + key;
        }
    }

    static final int DONE_WIDTH = 76;
    private static final int HEADER = 44, GAP = 4, PAD = 10;
    final int left, footerY;
    private final int top, width, rowHeight;

    MigrationHome(int screenWidth, int screenHeight) {
        int count = Task.values().length;
        width = Math.min(332, screenWidth - 2 * (PAD + 8));
        left = (screenWidth - width) / 2;
        int fixed = HEADER + (count - 1) * GAP + PAD + 20 + PAD;
        rowHeight = Math.min(38, (screenHeight - 16 - fixed) / count);
        top = (screenHeight - fixed - count * rowHeight) / 2;
        footerY = top + fixed + count * rowHeight - 20 - PAD;
    }

    int footerX() { return left + width - DONE_WIDTH; }
    int statusWidth() { return footerX() - PAD - left; }

    void addActions(List<GuiButton> buttons, FontRenderer font, Task running) {
        int y = top + HEADER;
        for (Task task : Task.values()) {
            buttons.add(new Action(font, left, y, width, rowHeight, task, running));
            y += rowHeight + GAP;
        }
    }

    void draw(FontRenderer font, String client, boolean busy, String error) {
        UiChrome.drawFrame(left - PAD, top, left + width + PAD, footerY + 20 + PAD, 0xff53565c, 0xd514161a);
        UiChrome.centered(font, UiChrome.migrationTitle(), left + width / 2, top + 10, width, 0xffdc8a);
        String current = L10n.tr("gtnhclienttweaks.migration.home.current", client);
        if (font.func_78256_a(current) > width) current = client;
        UiChrome.centered(font, UiChrome.ellipsis(font, current, width), left + width / 2,
            top + 26, width, UiChrome.TEXT_SUB);
        if (busy) return;
        if (!error.isEmpty()) {
            UiChrome.drawTrimmed(font, UiChrome.ellipsis(font, error, statusWidth()), left,
                footerY + 6, statusWidth(), UiChrome.ACCENT_RED);
            return;
        }
        String mod = "GTNH-ClientTweaks", version = "v" + BuildVersion.VALUE;
        String credit = mod + " " + version;
        if (font.func_78256_a(credit) <= statusWidth()) {
            font.func_78261_a(credit, left, footerY + 6, UiChrome.TEXT_MUTED);
        } else {
            UiChrome.drawTrimmed(font, mod, left, footerY, statusWidth(), UiChrome.TEXT_MUTED);
            UiChrome.drawTrimmed(font, version, left, footerY + 11, statusWidth(), UiChrome.TEXT_MUTED);
        }
    }

    static final class Action extends GuiButton {
        final Task task;
        private final FontRenderer font;
        private final String hint;
        private final boolean active;

        Action(FontRenderer font, int x, int y, int width, int height, Task task, Task running) {
            super(task.id, x, y, width, height, L10n.tr(task.key));
            this.task = task;
            this.font = font;
            this.hint = UiChrome.ellipsis(font, L10n.tr(task.key + "Hint"), width - 56);
            active = task == running;
            field_146124_l = running == null;
        }

        @Override
        public void func_146112_a(Minecraft mc, int mx, int my) {
            if (!field_146125_m) return;
            int x = field_146128_h, y = field_146129_i, right = x + field_146120_f;
            int bottom = y + field_146121_g, cy = (y + bottom) / 2;
            field_146123_n = field_146124_l && mx >= x && mx < right && my >= y && my < bottom;
            int border = active ? 0xff81c9ed : field_146123_n ? 0xffffdc8a : 0xff51555c;
            int fill = active ? 0xff203848 : field_146123_n ? 0xff3b3e47 : 0xe52a2d33;
            UiChrome.drawFrame(x, y, right, bottom, border, fill);
            drawIcon(task, x + 10, cy - 8);
            int titleColor = active ? 0x9adfff : field_146123_n ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
            UiChrome.drawTrimmed(font, field_146126_j, x + 36, cy - 10, field_146120_f - 56, titleColor);
            font.func_78261_a(hint, x + 36, cy + 2, 0xbac0ca);
            if (field_146124_l) {
                int arrow = field_146123_n ? border : 0xff959ca6;
                for (int i = -3; i <= 3; i++) {
                    int px = right - 10 - Math.abs(i);
                    GuiScreen.func_73734_a(px, cy + i, px + 2, cy + i + 1, arrow);
                }
            } else if (!active) {
                GuiScreen.func_73734_a(x, y, right, bottom, 0x59000000);
            }
        }
    }

    // Pixel icons use GUI coordinates so they scale with the text, without a texture binding.
    private static void drawIcon(Task task, int x, int y) {
        switch (task) {
            case INSTANCE:
                GuiScreen.func_73734_a(x, y + 2, x + 6, y + 5, 0xffffdc88);
                GuiScreen.func_73734_a(x, y + 4, x + 15, y + 14, 0xffbc8039);
                GuiScreen.func_73734_a(x + 2, y + 5, x + 13, y + 9, 0xfffff2c7);
                GuiScreen.func_73734_a(x + 1, y + 7, x + 16, y + 14, 0xffefb957);
                GuiScreen.func_73734_a(x + 1, y + 7, x + 16, y + 8, 0xffffde89);
                break;
            case EXPORT:
            case ZIP:
                boolean up = task == Task.EXPORT;
                int color = up ? 0xff79dfa2 : 0xff76c5ff;
                GuiScreen.func_73734_a(x + 1, y + 11, x + 15, y + 15, 0xffa5afbc);
                GuiScreen.func_73734_a(x + 3, y + 11, x + 13, y + 13, 0xff465363);
                GuiScreen.func_73734_a(x + 6, y + 2, x + 10, y + 10, color);
                for (int i = 0; i < 5; i++) {
                    int py = y + (up ? 1 + i : 10 - i);
                    GuiScreen.func_73734_a(x + 7 - i, py, x + 9 + i, py + 1, color);
                }
                break;
            case RESTORE:
                int rim = 0xffffb281;
                GuiScreen.func_73734_a(x + 2, y + 4, x + 14, y + 12, rim);
                GuiScreen.func_73734_a(x + 4, y + 2, x + 12, y + 14, rim);
                GuiScreen.func_73734_a(x + 1, y + 6, x + 15, y + 10, rim);
                GuiScreen.func_73734_a(x + 6, y + 1, x + 10, y + 15, rim);
                GuiScreen.func_73734_a(x + 4, y + 4, x + 12, y + 12, 0xff453632);
                GuiScreen.func_73734_a(x + 7, y + 5, x + 9, y + 9, 0xffffe2c3);
                GuiScreen.func_73734_a(x + 9, y + 8, x + 11, y + 10, 0xffffe2c3);
                break;
        }
    }
}
