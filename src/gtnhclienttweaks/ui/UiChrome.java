package gtnhclienttweaks.ui;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;

/**
 * Shared dark panel frame, header, divider, and semantic color palette across mod screens.
 */
final class UiChrome {
    static final int PANEL_BG = 0xc8121720;
    static final int PANEL_BORDER = 0xff2c3a4c;
    static final int DIVIDER = 0xff263344;

    static final int CARD_BG = 0xb81c2430;
    static final int CARD_HOVER = 0xe02c4158;
    static final int CARD_DISABLED = 0x70161c24;
    static final int SECTION_BG = 0x90182230;

    static final int TEXT_PRIMARY = 0xffffff;
    static final int TEXT_SUB = 0x9fb5cc;
    static final int TEXT_MUTED = 0x76889c;

    static final int ACCENT_GREEN = 0x8de6ac;
    static final int ACCENT_GOLD = 0xffd280;
    static final int ACCENT_RED = 0xff8a80;
    static final int ACCENT_BAR_IDLE = 0xff4e6882;

    static final int HEADER_HEIGHT = 42;

    private UiChrome() {}

    static void drawPanel(int left, int top, int right, int bottom) {
        Gui.func_73734_a(left, top, right, bottom, PANEL_BG);
        Gui.func_73734_a(left, top, right, top + 1, PANEL_BORDER);
        Gui.func_73734_a(left, bottom - 1, right, bottom, PANEL_BORDER);
        Gui.func_73734_a(left, top, left + 1, bottom, PANEL_BORDER);
        Gui.func_73734_a(right - 1, top, right, bottom, PANEL_BORDER);
    }

    static void drawHeader(FontRenderer fr, int left, int top, int right, String title, String badge, String subtitle) {
        int badgeWidth = 0;
        if (badge != null && !badge.isEmpty()) {
            badgeWidth = fr.func_78256_a(badge);
            fr.func_78276_b(badge, right - 12 - badgeWidth, top + 10, TEXT_MUTED);
        }
        int titleMax = Math.max(1, (right - left) - 24 - (badgeWidth > 0 ? badgeWidth + 8 : 0));
        drawTrimmed(fr, title, left + 12, top + 10, titleMax, TEXT_PRIMARY);
        if (subtitle != null && !subtitle.isEmpty()) {
            drawTrimmed(fr, subtitle, left + 12, top + 24, Math.max(1, (right - left) - 24), TEXT_SUB);
        }
        Gui.func_73734_a(left + 10, top + 38, right - 10, top + 39, DIVIDER);
    }

    static void drawFooterDivider(int left, int right, int footerButtonY) {
        Gui.func_73734_a(left + 10, footerButtonY - 7, right - 10, footerButtonY - 6, DIVIDER);
    }

    static void drawTrimmed(FontRenderer fr, String text, int x, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        fr.func_78276_b(fr.func_78269_a(text, Math.max(1, maxWidth)), x, y, color);
    }

    static void drawSectionHeader(FontRenderer fr, int x, int y, int maxWidth, String title, String note) {
        String label = title == null ? "" : title;
        int titleWidth = fr.func_78256_a(label);
        drawTrimmed(fr, label, x, y, maxWidth, ACCENT_GREEN);
        if (note != null && !note.isEmpty() && titleWidth + 12 < maxWidth) {
            drawTrimmed(fr, "  ·  " + note, x + titleWidth, y, maxWidth - titleWidth, TEXT_MUTED);
        }
    }
}
