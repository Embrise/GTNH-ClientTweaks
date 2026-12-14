package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import net.minecraft.client.gui.FontRenderer;

final class UiChrome {
    static final String SETTINGS = "界面与布局";
    static final String MIGRATION = "迁移与备份";
    static final int CARD_BG = 0x70000000;
    static final int CARD_HOVER = 0x99555555;
    static final int TEXT_PRIMARY = 0xffffff;
    static final int TEXT_SUB = 0xcccccc;
    static final int TEXT_MUTED = 0x999999;
    static final int ACCENT_GREEN = 0x55ff55;
    static final int ACCENT_GOLD = 0xffff55;
    static final int ACCENT_RED = 0xff5555;

    private UiChrome() {}

    static int firstRow(int height) {
        return Math.max(68, height / 6 + 32);
    }

    static void entryTitle(FontRenderer fr, int width, String title) {
        centered(fr, title, width / 2, 15, width - 12, TEXT_PRIMARY);
        String credit = "由 GTNH-ClientTweaks v" + BuildVersion.VALUE + " 提供";
        if (fr.func_78256_a(credit) <= width - 12) {
            centered(fr, credit, width / 2, 30, width - 12, TEXT_SUB);
        } else {
            centered(fr, "由 GTNH-ClientTweaks 提供", width / 2, 28, width - 12, TEXT_SUB);
            centered(fr, "v" + BuildVersion.VALUE, width / 2, 39, width - 12, TEXT_SUB);
        }
    }

    static void drawHeader(FontRenderer fr, int left, int top, int right, String title, String subtitle) {
        centered(fr, title, (left + right) / 2, top + 6, right - left - 16, TEXT_PRIMARY);
        centered(fr, subtitle, (left + right) / 2, top + 23, right - left - 16, TEXT_SUB);
    }

    static void centered(FontRenderer fr, String text, int center, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        String line = fr.func_78269_a(text, Math.max(1, maxWidth));
        fr.func_78261_a(line, center - fr.func_78256_a(line) / 2, y, color);
    }

    static void drawTrimmed(FontRenderer fr, String text, int x, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        fr.func_78261_a(fr.func_78269_a(text, Math.max(1, maxWidth)), x, y, color);
    }
}
