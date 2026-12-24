package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;

public final class UiChrome {
    public static final int CARD_BG = 0x70000000;
    public static final int LIST_BG = 0x84000000;
    public static final int LIST_EDGE = 0xff3e3e3e;
    public static final int FOCUS_BG = 0xe6304b5d;
    public static final int FOCUS_EDGE = 0xff76acca;
    public static final int WARNING_EDGE = 0xffb8862b;
    public static final int TREE_LINE = 0xff817d78;
    // A calm, continuous surface for the migration selection tree and its details.
    public static final int TREE_PANEL_BG = 0xb2000000;
    public static final int TREE_FOCUS_BG = 0x803e5362;
    public static final int TREE_GUIDE = 0xff62686a;
    public static final int TREE_CHECKED = 0x9dd49d;
    public static final int TREE_PARTIAL = 0xe1be79;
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
        public final boolean tight;
        public final int left, right, headingY, firstButtonY, statusY, actionY;

        public EntryLayout(int width, int height) {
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
    }

    public static void entryTitle(FontRenderer fr, int width, String title) {
        centered(fr, title, width / 2, 15, width - 12, TEXT_PRIMARY);
        String credit = L10n.tr("gtnhclienttweaks.chrome.credit", BuildVersion.VALUE);
        if (fr.func_78256_a(credit) <= width - 12) {
            centered(fr, credit, width / 2, 30, width - 12, TEXT_SUB);
        } else {
            centered(fr, L10n.tr("gtnhclienttweaks.chrome.creditShort"), width / 2, 28, width - 12, TEXT_SUB);
            centered(fr, "v" + BuildVersion.VALUE, width / 2, 39, width - 12, TEXT_SUB);
        }
    }

    public static void drawHeader(FontRenderer fr, int left, int top, int right, String title, String subtitle) {
        centered(fr, title, (left + right) / 2, top + 6, right - left - 16, TEXT_PRIMARY);
        centered(fr, subtitle, (left + right) / 2, top + 23, right - left - 16, TEXT_SUB);
    }

    public static void centered(FontRenderer fr, String text, int center, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        String line = fr.func_78269_a(text, Math.max(1, maxWidth));
        fr.func_78261_a(line, center - fr.func_78256_a(line) / 2, y, color);
    }

    public static void drawTrimmed(FontRenderer fr, String text, int x, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        fr.func_78261_a(fr.func_78269_a(text, Math.max(1, maxWidth)), x, y, color);
    }

    public static String ellipsis(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(text) <= limit) return text;
        int dotsW = fr.func_78256_a("...");
        if (limit <= dotsW) return fr.func_78269_a("...", limit);
        String prefix = fr.func_78269_a(text, limit - dotsW);
        return prefix + "...";
    }

    public static void drawPackTitle(FontRenderer fr, String file, String origin, int x, int y, int width) {
        String separator = " | ";
        int gap = fr.func_78256_a(separator);
        int fileMin = Math.min(fr.func_78256_a(file), Math.max(72, width / 2));
        int originWidth = Math.min(fr.func_78256_a(origin), width - fileMin - gap);
        if (originWidth < fr.func_78256_a("...")) {
            drawTrimmed(fr, shortenFileName(fr, file, width), x, y, width, TEXT_PRIMARY);
            return;
        }
        String shown = shortenFileName(fr, file, width - gap - originWidth);
        int fileWidth = fr.func_78256_a(shown);
        fr.func_78261_a(shown, x, y, TEXT_PRIMARY);
        fr.func_78261_a(separator + ellipsis(fr, origin, width - fileWidth - gap), x + fileWidth, y, ACCENT_BLUE);
    }

    public static String shortenFileName(FontRenderer fr, String name, int maxWidth) {
        if (name == null || name.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(name) <= limit) return name;
        int dot = name.lastIndexOf('.');
        String ext = (dot > 0 && name.length() - dot <= 8) ? name.substring(dot) : "";
        String stem = ext.isEmpty() ? name : name.substring(0, dot);
        if (!ext.isEmpty()) {
            if (stem.length() > 10) {
                String tail = "..." + stem.substring(stem.length() - 6) + ext;
                int tailW = fr.func_78256_a(tail);
                if (tailW + 24 <= limit) {
                    return fr.func_78269_a(stem, limit - tailW) + tail;
                }
            }
            String tail = "..." + ext;
            int tailW = fr.func_78256_a(tail);
            if (tailW + 12 <= limit) {
                return fr.func_78269_a(stem, limit - tailW) + tail;
            }
        }
        return ellipsis(fr, name, limit);
    }

    public static String shortenPath(FontRenderer fr, String path, int maxWidth) {
        if (path == null || path.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(path) <= limit) return path;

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
            if (fr.func_78256_a(ellipsis + sep + candidateTail) <= limit) {
                tail = candidateTail;
            } else {
                break;
            }
        }
        String joined = ellipsis + sep + tail;
        if (fr.func_78256_a(joined) <= limit) return joined;

        String noPrefix = "..." + sep + parts.get(parts.size() - 1);
        if (fr.func_78256_a(noPrefix) <= limit) return noPrefix;
        return tailEllipsis(fr, path, limit);
    }

    private static String tailEllipsis(FontRenderer fr, String text, int limit) {
        if (fr.func_78256_a(text) <= limit) return text;
        for (int i = 1; i < text.length(); i++) {
            String candidate = "..." + text.substring(i);
            if (fr.func_78256_a(candidate) <= limit) return candidate;
        }
        return fr.func_78269_a("...", limit);
    }

    /** A recessed checkbox, including a dash for partial selections, independent of font coverage. */
    public static void drawChoiceMark(int x, int y, boolean checked, boolean partial, boolean hover) {
        drawChoiceMark(x, y, 11, checked, partial, hover);
    }

    public static void drawChoiceMark(int x, int y, int size, boolean checked, boolean partial, boolean hover) {
        int edge = partial ? ACCENT_GOLD : checked ? ACCENT_GREEN : TEXT_SECONDARY;
        drawChoiceMark(x, y, size, checked, partial, hover, edge, edge);
    }

    /** Allow a quieter frame and mark while keeping the same recessed native-style checkbox. */
    public static void drawChoiceMark(int x, int y, int size, boolean checked, boolean partial,
                                      boolean hover, int edge, int mark) {
        drawFrame(x, y - 1, x + size, y + size - 1, hover ? 0xffffffff : 0xff000000 | edge, 0xff000000);
        int middle = y + (size - 3) / 2;
        if (partial) GuiScreen.func_73734_a(x + 3, middle, x + size - 3, middle + 1, 0xff000000 | mark);
        else if (checked) for (int i = 0; i < size - 4; i++) {
            int dy = y + (size + 1) / 2 - Math.abs(size / 4 - i);
            GuiScreen.func_73734_a(x + 2 + i, dy, x + 3 + i, dy + 2, 0xff000000 | mark);
        }
    }

    public static void drawFrame(int left, int top, int right, int bottom, int border, int fill) {
        GuiScreen.func_73734_a(left + 1, top + 1, right - 1, bottom - 1, fill);
        GuiScreen.func_73734_a(left, top, right, top + 1, border);
        GuiScreen.func_73734_a(left, bottom - 1, right, bottom, border);
        GuiScreen.func_73734_a(left, top, left + 1, bottom, border);
        GuiScreen.func_73734_a(right - 1, top, right, bottom, border);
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
            if (cur.length() > 0 && fr.func_78256_a(cur.toString() + seg) <= limit) {
                cur.append(seg);
                continue;
            }
            if (cur.length() > 0) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (fr.func_78256_a(seg) <= limit) {
                cur.append(seg);
            } else {
                String rem = seg;
                while (!rem.isEmpty()) {
                    if (fr.func_78256_a(rem) <= limit) {
                        cur.append(rem);
                        break;
                    }
                    String piece = fr.func_78269_a(rem, limit);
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
            for (Object line : fr.func_78271_c(part, limit)) {
                lines.add(String.valueOf(line));
            }
        }
        return lines;
    }

    public static void drawProgressBar(int left, int top, int right, int bottom, int current, int total) {
        if (total <= 0 || current < 0 || right - left < 8 || bottom - top < 4) return;
        drawFrame(left, top, right, bottom, 0xff171717, 0xff555555);
        int span = right - left - 2;
        int filled = (int) ((long) span * Math.min(current, total) / total);
        if (filled > 0) {
            GuiScreen.func_73734_a(left + 1, top + 1, left + 1 + filled, bottom - 1, 0xff80b438);
        }
    }

    public static void drawBusyStatus(FontRenderer fr, int x, int y, int width, String title, String message,
            int current, int total, boolean centered) {
        int barWidth = total > 0 && current >= 0 ? Math.min(56, width / 5) : 0;
        int textOffset = barWidth > 0 ? barWidth + 6 : 0;
        int available = width - textOffset;
        String percent = total > 0 && current >= 0 ? "  " + Math.min(100, 100L * current / total) + "%" : "";
        int labelWidth = available - fr.func_78256_a(percent);
        String label = message == null || message.isEmpty() ? title : message;
        if (!title.isEmpty() && !title.equals(label)) {
            String combined = title + " | " + label;
            if (fr.func_78256_a(combined) <= labelWidth) label = combined;
        }
        String text = ellipsis(fr, label, labelWidth) + percent;
        // Center the bar and its final, possibly shortened label as one unit.
        if (centered) x += Math.max(0, available - fr.func_78256_a(text)) / 2;
        if (barWidth > 0) drawProgressBar(x, y + 2, x + barWidth, y + 7, current, total);
        drawTrimmed(fr, text, x + textOffset, y, available, TEXT_PRIMARY);
    }
}
