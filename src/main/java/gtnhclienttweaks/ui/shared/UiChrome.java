package gtnhclienttweaks.ui.shared;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.update.UpdateManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.opengl.GL11;

public final class UiChrome {
    public static final String VERSION = VersionRules.parseBuild(BuildVersion.VALUE).displayVersion();
    public static final int CARD_BG = 0x70000000;
    public static final int LIST_BG = 0x84000000;
    public static final int LIST_EDGE = 0xff3e3e3e;
    public static final int FOCUS_BG = 0xe6304b5d;
    public static final int FOCUS_EDGE = 0xff76acca;
    public static final int WARNING_EDGE = 0xffb8862b;
    public static final int TREE_LINE = 0xff817d78;
    public static final int CHOICE_HEIGHT = 20;
    public static final int CARD_HOVER = 0x28ffffff;
    public static final int TEXT_HOVER = 0xffffa0;
    public static final int TEXT_SECONDARY = 0xaaaaaa;
    public static final int TEXT_PRIMARY = 0xffffff;
    public static final int TEXT_SUB = 0xcccccc;
    public static final int TEXT_MUTED = 0x999999;
    public static final int ACCENT_GREEN = 0x55ff55;
    public static final int ACCENT_BLUE = 0x7ec8e3;
    public static final int ACCENT_GOLD = 0xffff55;
    public static final int ACCENT_RED = 0xff5555;

    private UiChrome() {}

    public static String settingsTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.settings");
    }

    public static String migrationTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.migration");
    }

    public static final int COLUMN_WIDTH = 150;
    public static final int ENTRY_WIDTH = 2 * COLUMN_WIDTH + 10;

    /** Settings and migration share columns and a content area; each page spaces its own rows. */
    public static final class EntryLayout {
        private final int width;
        private final String credit, detail;
        public final boolean tight;
        public final int left, right, headingY, firstButtonY, statusY, actionY;

        public EntryLayout(int width, int height) {
            this.width = width;
            UpdateManager.View view = UpdateManager.view();
            ModVersion.Header header = ModVersion.header(view.current(), view.updateBase(), true);
            credit = header.version();
            detail = header.detail();
            left = width / 2 - ENTRY_WIDTH / 2;
            right = left + ENTRY_WIDTH - COLUMN_WIDTH;
            tight = height < 280;
            if (tight) {
                headingY = Math.max(50, Math.min(62, height - 180 - 6));
                firstButtonY = headingY + 11;
                statusY = headingY + 136;
                actionY = headingY + 147;
            } else {
                int preferred = Math.max(68, height / 6 + 32) - 6;
                headingY = Math.max(54, Math.min(preferred, height - 206 - 10));
                firstButtonY = headingY + 12;
                statusY = headingY + 156;
                actionY = headingY + 170;
            }
        }

        public void drawTitle(FontRenderer fr, String title) {
            centered(fr, title, width / 2, 15, width - 12, TEXT_PRIMARY);
            versionLine(fr, credit, width / 2, detail.isEmpty() ? 30 : 28, width - 12, TEXT_SUB);
            if (!detail.isEmpty()) versionLine(fr, detail, width / 2, 39, width - 12, TEXT_MUTED);
        }
    }

    // Preserve the hash on narrow screens even for a long stage and task name.
    public static void versionLine(FontRenderer fr, String text, int center, int y, int width, int color) {
        int length = fr.getStringWidth(text);
        if (length <= width) {
            fr.drawStringWithShadow(text, center - length / 2, y, color);
            return;
        }
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(center, 0, 0);
            GL11.glScalef((float) Math.max(1, width) / length, 1, 1);
            fr.drawStringWithShadow(text, -length / 2, y, color);
        } finally {
            GL11.glPopMatrix();
        }
    }

    public static void drawHeader(FontRenderer fr, int left, int top, int right, String title, String subtitle) {
        centered(fr, title, (left + right) / 2, top + 6, right - left - 16, TEXT_PRIMARY);
        centered(fr, subtitle, (left + right) / 2, top + 23, right - left - 16, TEXT_SUB);
    }

    public static void centered(FontRenderer fr, String text, int center, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        String line = fr.trimStringToWidth(text, Math.max(1, maxWidth));
        fr.drawStringWithShadow(line, center - fr.getStringWidth(line) / 2, y, color);
    }

    public static void drawTrimmed(FontRenderer fr, String text, int x, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        fr.drawStringWithShadow(fr.trimStringToWidth(text, Math.max(1, maxWidth)), x, y, color);
    }

    public static String ellipsis(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.getStringWidth(text) <= limit) return text;
        int dotsW = fr.getStringWidth("...");
        if (limit <= dotsW) return fr.trimStringToWidth("...", limit);
        String prefix = fr.trimStringToWidth(text, limit - dotsW);
        return prefix + "...";
    }

    public static void drawPackTitle(FontRenderer fr, String file, String origin, int x, int y, int width) {
        String separator = " | ";
        int gap = fr.getStringWidth(separator);
        int fileMin = Math.min(fr.getStringWidth(file), Math.max(72, width / 2));
        int originWidth = Math.min(fr.getStringWidth(origin), width - fileMin - gap);
        if (originWidth < fr.getStringWidth("...")) {
            drawTrimmed(fr, shortenFileName(fr, file, width), x, y, width, TEXT_PRIMARY);
            return;
        }
        String shown = shortenFileName(fr, file, width - gap - originWidth);
        int fileWidth = fr.getStringWidth(shown);
        fr.drawStringWithShadow(shown, x, y, TEXT_PRIMARY);
        fr.drawStringWithShadow(separator + ellipsis(fr, origin, width - fileWidth - gap), x + fileWidth, y, ACCENT_BLUE);
    }

    public static String shortenFileName(FontRenderer fr, String name, int maxWidth) {
        if (name == null || name.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.getStringWidth(name) <= limit) return name;
        int dot = name.lastIndexOf('.');
        String ext = (dot > 0 && name.length() - dot <= 8) ? name.substring(dot) : "";
        String stem = ext.isEmpty() ? name : name.substring(0, dot);
        if (!ext.isEmpty()) {
            if (stem.length() > 10) {
                String tail = "..." + stem.substring(stem.length() - 6) + ext;
                int tailW = fr.getStringWidth(tail);
                if (tailW + 24 <= limit) {
                    return fr.trimStringToWidth(stem, limit - tailW) + tail;
                }
            }
            String tail = "..." + ext;
            int tailW = fr.getStringWidth(tail);
            if (tailW + 12 <= limit) {
                return fr.trimStringToWidth(stem, limit - tailW) + tail;
            }
        }
        return ellipsis(fr, name, limit);
    }

    public static String shortenPath(FontRenderer fr, String path, int maxWidth) {
        if (path == null || path.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.getStringWidth(path) <= limit) return path;

        String sep = path.indexOf('\\') >= 0 ? "\\" : "/";
        String prefix = "";
        String body = path;
        if (path.length() >= 3 && path.charAt(1) == ':' && (path.charAt(2) == '\\' || path.charAt(2) == '/')) {
            prefix = path.substring(0, 3);
            body = path.substring(3);
        } else if (path.startsWith("\\\\")) {
            int next = path.indexOf('\\', 2);
            int share = next > 0 ? path.indexOf('\\', next + 1) : -1;
            if (share > 0) {
                prefix = path.substring(0, share + 1);
                body = path.substring(share + 1);
            }
        } else if (path.startsWith("/")) {
            prefix = "/";
            body = path.substring(1);
        }

        String[] rawParts = body.split("[\\\\/]+");
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String p : rawParts) {
            if (!p.isEmpty()) parts.add(p);
        }
        if (parts.isEmpty()) {
            return tailEllipsis(fr, path, limit);
        }

        String ellipsis = prefix + "...";
        String tail = parts.get(parts.size() - 1);
        for (int i = parts.size() - 2; i >= 0; i--) {
            String candidateTail = parts.get(i) + sep + tail;
            if (fr.getStringWidth(ellipsis + sep + candidateTail) <= limit) {
                tail = candidateTail;
            } else {
                break;
            }
        }
        String joined = ellipsis + sep + tail;
        if (fr.getStringWidth(joined) <= limit) return joined;

        String noPrefix = "..." + sep + parts.get(parts.size() - 1);
        if (fr.getStringWidth(noPrefix) <= limit) return noPrefix;
        return tailEllipsis(fr, path, limit);
    }

    private static String tailEllipsis(FontRenderer fr, String text, int limit) {
        if (fr.getStringWidth(text) <= limit) return text;
        for (int i = 1; i < text.length(); i++) {
            String candidate = "..." + text.substring(i);
            if (fr.getStringWidth(candidate) <= limit) return candidate;
        }
        return fr.trimStringToWidth("...", limit);
    }

    /** A recessed checkbox, including a dash for partial selections, independent of font coverage. */
    public static void drawChoiceMark(int x, int y, boolean checked, boolean partial, boolean hover) {
        int edge = partial ? ACCENT_GOLD : checked ? ACCENT_GREEN : TEXT_SECONDARY;
        drawFrame(x, y - 1, x + 11, y + 10, hover ? 0xffffffff : 0xff000000 | edge, 0xff000000);
        if (partial) GuiScreen.drawRect(x + 3, y + 4, x + 8, y + 5, 0xff000000 | ACCENT_GOLD);
        else if (checked) for (int i = 0; i < 7; i++) {
            int dy = y + 6 - Math.abs(2 - i);
            GuiScreen.drawRect(x + 2 + i, dy, x + 3 + i, dy + 2, 0xff000000 | ACCENT_GREEN);
        }
    }

    public static void drawFrame(int left, int top, int right, int bottom, int border, int fill) {
        GuiScreen.drawRect(left + 1, top + 1, right - 1, bottom - 1, fill);
        GuiScreen.drawRect(left, top, right, top + 1, border);
        GuiScreen.drawRect(left, bottom - 1, right, bottom, border);
        GuiScreen.drawRect(left, top, left + 1, bottom, border);
        GuiScreen.drawRect(right - 1, top, right, bottom, border);
    }

    /** Wraps file paths preferentially after separator characters ('\\' or '/'). */
    public static List<String> wrapPath(FontRenderer fr, String path, int maxWidth) {
        if (path == null || path.isEmpty()) return Collections.emptyList();
        int limit = Math.max(24, maxWidth);
        List<String> segments = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '\\' || c == '/') {
                segments.add(path.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < path.length()) segments.add(path.substring(start));

        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String seg : segments) {
            if (cur.length() > 0 && fr.getStringWidth(cur.toString() + seg) <= limit) {
                cur.append(seg);
                continue;
            }
            if (cur.length() > 0) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (fr.getStringWidth(seg) <= limit) {
                cur.append(seg);
            } else {
                String rem = seg;
                while (!rem.isEmpty()) {
                    if (fr.getStringWidth(rem) <= limit) {
                        cur.append(rem);
                        break;
                    }
                    String piece = fr.trimStringToWidth(rem, limit);
                    int take = Math.max(1, piece.length());
                    lines.add(rem.substring(0, take));
                    rem = rem.substring(take);
                }
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    public static List<String> wrapText(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        int limit = Math.max(24, maxWidth);
        List<String> lines = new ArrayList<>();
        for (String part : text.split("\n")) {
            if (part.isEmpty()) {
                lines.add("");
                continue;
            }
            for (Object line : fr.listFormattedStringToWidth(part, limit)) {
                lines.add(String.valueOf(line));
            }
        }
        return lines;
    }

    /** Use normal text wrapping first, then split any still-overwide line.
     * Some resource fonts cannot find a word boundary in long localized labels or paths. */
    public static List<String> wrapTextWithPathFallback(FontRenderer fr, String text, int width) {
        List<String> lines = new ArrayList<>();
        for (String line : wrapText(fr, text, width)) {
            if (fr.getStringWidth(line) <= width) lines.add(line);
            else lines.addAll(wrapPath(fr, line, width));
        }
        return lines;
    }

    public static void drawProgressBar(int left, int top, int right, int bottom, int current, int total) {
        if (total <= 0 || current < 0 || right - left < 8 || bottom - top < 4) return;
        drawFrame(left, top, right, bottom, 0xff171717, 0xff555555);
        int span = right - left - 2;
        int filled = (int) ((long) span * Math.min(current, total) / total);
        if (filled > 0) {
            GuiScreen.drawRect(left + 1, top + 1, left + 1 + filled, bottom - 1, 0xff80b438);
        }
    }

    /** Same frame for measured and unmeasured work; an unknown phase never implies a fraction completed. */
    public static void drawActivityBar(int left, int top, int right, int bottom, int current, int total,
                                       long elapsedMs) {
        if (total > 0 && current >= 0) {
            drawProgressBar(left, top, right, bottom, current, total);
            return;
        }
        if (right - left < 8 || bottom - top < 4) return;
        drawFrame(left, top, right, bottom, 0xff171717, 0xff555555);
        int span = right - left - 2;
        int marker = Math.min(span, Math.max(3, Math.min(12, span / 4)));
        int travel = span - marker;
        int step = travel == 0 ? 0 : (int) ((Math.max(0L, elapsedMs) / 70L) % (2L * travel));
        int offset = Math.min(step, 2 * travel - step);
        GuiScreen.drawRect(left + 1 + offset, top + 1, left + 1 + offset + marker,
            bottom - 1, 0xff80b438);
    }

    public static void drawBusyStatus(FontRenderer fr, int x, int y, int width, String title, String message,
            int current, int total, long elapsedMs) {
        if (width <= 0) return;
        // x/width already describe the fixed page or centered home container. Stage changes never move it.
        int barWidth = Math.min(56, width / 5);
        if (barWidth < 8) barWidth = 0;
        int textOffset = barWidth > 0 ? barWidth + 6 : 0;
        int available = width - textOffset;
        String percent = total > 0 && current >= 0 ? "  " + Math.min(100, 100L * current / total) + "%" : "";
        // Only an exceptionally narrow row where even the percentage itself cannot fit omits it.
        if (fr.getStringWidth(percent) >= available) percent = "";
        int labelWidth = available - fr.getStringWidth(percent);
        String label = message == null || message.isEmpty() ? title : message;
        if (title != null && !title.isEmpty() && !title.equals(label)) {
            String combined = title + " | " + label;
            if (fr.getStringWidth(combined) <= labelWidth) label = combined;
        }
        String text = ellipsis(fr, label, labelWidth) + percent;
        if (barWidth > 0) drawActivityBar(x, y + 2, x + barWidth, y + 7, current, total, elapsedMs);
        drawTrimmed(fr, text, x + textOffset, y, available, TEXT_PRIMARY);
    }
}
