package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.opengl.GL11;

final class UiChrome {
    static final int CARD_BG = 0x70000000;
    static final int CARD_HOVER = 0x99555555;
    static final int TEXT_PRIMARY = 0xffffff;
    static final int TEXT_SUB = 0xcccccc;
    static final int TEXT_MUTED = 0x999999;
    static final int ACCENT_GREEN = 0x55ff55;
    static final int ACCENT_GOLD = 0xffff55;
    static final int ACCENT_RED = 0xff5555;

    private UiChrome() {}

    static String settingsTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.settings");
    }

    static String migrationTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.migration");
    }

    static final int COLUMN_WIDTH = 150;
    static final int ENTRY_WIDTH = 2 * COLUMN_WIDTH + 10;

    /** Settings and migration share columns and a content area; each page spaces its own rows. */
    static final class EntryLayout {
        final boolean tight;
        final int left, right, headingY, firstButtonY, statusY, actionY;

        EntryLayout(int width, int height) {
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

    static void entryTitle(FontRenderer fr, int width, String title) {
        centered(fr, title, width / 2, 15, width - 12, TEXT_PRIMARY);
        String credit = L10n.tr("gtnhclienttweaks.chrome.credit", BuildVersion.VALUE);
        if (fr.func_78256_a(credit) <= width - 12) {
            centered(fr, credit, width / 2, 30, width - 12, TEXT_SUB);
        } else {
            centered(fr, L10n.tr("gtnhclienttweaks.chrome.creditShort"), width / 2, 28, width - 12, TEXT_SUB);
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

    static String ellipsis(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(text) <= limit) return text;
        int dotsW = fr.func_78256_a("...");
        if (limit <= dotsW) return fr.func_78269_a("...", limit);
        String prefix = fr.func_78269_a(text, limit - dotsW);
        return prefix + "...";
    }

    static void drawPackTitle(FontRenderer fr, String file, String origin, int x, int y, int width) {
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
        fr.func_78261_a(separator + ellipsis(fr, origin, width - fileWidth - gap), x + fileWidth, y, 0x7ec8e3);
    }

    static String shortenFileName(FontRenderer fr, String name, int maxWidth) {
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

    static String shortenPath(FontRenderer fr, String path, int maxWidth) {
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

    static final class DetailEntry {
        final String label, value;
        final int color;
        final boolean isPath;
        final int gapBefore;
        final boolean dividerBefore;
        String trailing;
        int trailingColor;
        String rawKey;

        DetailEntry(String label, String value, int color, boolean isPath, int gapBefore) {
            this(label, value, color, isPath, gapBefore, false);
        }

        DetailEntry(String label, String value, int color, boolean isPath, int gapBefore, boolean dividerBefore) {
            this.label = label == null ? "" : label;
            this.value = value;
            this.color = color;
            this.isPath = isPath;
            this.gapBefore = gapBefore;
            this.dividerBefore = dividerBefore;
        }
    }

    static final class DetailCard {
        final String heading;
        final int headingColor;
        int accentBorder;
        String selection;

        void addFileRow(String path, String counts, boolean changed, boolean skipped) {
            DetailEntry entry = new DetailEntry("", path, changed ? 0x87d4ff : 0xc1cbd3, true, 7);
            entry.trailing = counts;
            entry.trailingColor = skipped ? ACCENT_GOLD : changed ? TEXT_PRIMARY : 0x9ca8af;
            entries.add(entry);
            layoutWidth = -1;
        }

        void addChange(String name, String key, String values) {
            DetailEntry entry = new DetailEntry("", name.isEmpty() ? key : name, 0xe8f0f5, false, 4);
            entry.rawKey = name.isEmpty() ? "" : key;
            entry.trailing = values;
            entry.trailingColor = 0xa7ed9d;
            entries.add(entry);
            layoutWidth = -1;
        }
        final List<DetailEntry> entries = new ArrayList<>();
        private boolean pendingDivider;
        int scrollY, maxScroll;
        private int trackTop, travel, thumbHeight, layoutWidth = -1, bodyHeight;
        private final List<DetailLine> lines = new ArrayList<>();

        boolean scroll(int delta) {
            int before = scrollY;
            scrollY = Math.max(0, Math.min(maxScroll, scrollY - Integer.signum(delta) * 33));
            return before != scrollY;
        }

        void drag(int y) {
            scrollY = Math.max(0, Math.min(maxScroll, Math.round(
                (y - trackTop - thumbHeight / 2f) * maxScroll / Math.max(1, travel))));
        }

        private void line(String value, int color, int height) {
            lines.add(new DetailLine(value, color, bodyHeight));
            bodyHeight += height;
        }

        private void comparisonLine(String label, int color, String before, String after, int column, int height) {
            DetailLine row = new DetailLine(label, color, bodyHeight);
            row.before = before;
            row.after = after;
            row.column = column;
            lines.add(row);
            bodyHeight += height;
        }

        private void layout(FontRenderer fr, int width) {
            if (width == layoutWidth) return;
            layoutWidth = width;
            lines.clear();
            bodyHeight = 0;
            if (selection == null)
                for (String text : wrapText(fr, heading, width)) line(text, headingColor, 11);
            if (!lines.isEmpty() && !entries.isEmpty()) line(null, 0, 6);
            String setting = L10n.tr("gtnhclienttweaks.migration.diff.setting");
            String current = L10n.tr("gtnhclienttweaks.migration.diff.current");
            String after = L10n.tr("gtnhclienttweaks.migration.diff.after");
            int column = Math.max(width / 5, Math.max(fr.func_78256_a(current), fr.func_78256_a(after)) + 4);
            int labelWidth = width - 2 * column - 24;
            boolean table = labelWidth >= fr.func_78256_a(setting);
            int changeIndex = 0;
            for (DetailEntry e : entries) {
                if (e.dividerBefore) line(null, 0, 6);
                else bodyHeight += e.gapBefore;
                if (!e.label.isEmpty()) line(e.label, 0x999999, 10);
                boolean change = e.rawKey != null;
                if (!change) changeIndex = 0;
                if (change && table && changeIndex == 0) {
                    comparisonLine(setting, 0xb2c7d5, current, after, column, 14);
                }
                int start = lines.size();
                int textWidth = change ? Math.max(1, width - 12) : width;
                String[] pair = change ? e.trailing.split(" → ", -1) : null;
                boolean columns = change && table && pair.length == 2
                    && fr.func_78256_a(e.value) <= labelWidth
                    && fr.func_78256_a(pair[0]) <= column && fr.func_78256_a(pair[1]) <= column;
                List<String> wrapped = e.isPath ? wrapPath(fr, e.value, textWidth) : wrapText(fr, e.value, textWidth);
                for (String text : wrapped) {
                    if (columns) comparisonLine(text, e.color, pair[0], pair[1], column, 11);
                    else line(text, e.color, 11);
                }
                if (!columns && e.trailing != null && !e.trailing.isEmpty()) {
                    DetailLine last = lines.get(lines.size() - 1);
                    if (!(change && table) && fr.func_78256_a(last.text) + 10 + fr.func_78256_a(e.trailing) <= textWidth) {
                        last.trailing = e.trailing;
                        last.trailingColor = e.trailingColor;
                    } else {
                        for (String text : wrapText(fr, e.trailing, textWidth)) line(text, e.trailingColor, 11);
                    }
                }
                if (change) {
                    if (!e.rawKey.isEmpty())
                        for (String text : wrapText(fr, e.rawKey, columns ? labelWidth : textWidth))
                            line(text, 0x97a8b5, 11);
                    if (columns) lines.get(start).rowHeight = bodyHeight - lines.get(start).y;
                    int fill = changeIndex++ % 2 == 0 ? 0x85304250 : 0x85233340;
                    for (int i = start; i < lines.size(); i++) {
                        DetailLine row = lines.get(i);
                        row.fill = fill;
                        row.first = i == start;
                        row.last = i == lines.size() - 1;
                    }
                    bodyHeight += 2;
                }
            }
        }

        DetailCard(String heading, int headingColor) {
            this.heading = heading == null ? "" : heading;
            this.headingColor = headingColor;
        }

        DetailCard divide() {
            if (!entries.isEmpty() || !heading.isEmpty()) pendingDivider = true;
            return this;
        }

        DetailCard add(String label, String value, int color) {
            return addSpaced(label, value, color, false, entries.isEmpty() ? 0 : 4);
        }

        DetailCard addPath(String label, String path, int color) {
            return addSpaced(label, path, color, true, entries.isEmpty() ? 0 : 4);
        }

        DetailCard addText(String text, int color) {
            return addSpaced("", text, color, false, entries.isEmpty() ? 0 : 4);
        }

        DetailCard addSpaced(String label, String value, int color, boolean isPath, int gapBefore) {
            if (value == null || value.isEmpty()) return this;
            layoutWidth = -1;
            entries.add(new DetailEntry(label, value, color, isPath, gapBefore, pendingDivider));
            pendingDivider = false;
            return this;
        }

        boolean isEmpty() {
            return heading.isEmpty() && entries.isEmpty();
        }
    }

    static void drawFrame(int left, int top, int right, int bottom, int border, int fill) {
        GuiScreen.func_73734_a(left + 1, top + 1, right - 1, bottom - 1, fill);
        GuiScreen.func_73734_a(left, top, right, top + 1, border);
        GuiScreen.func_73734_a(left, bottom - 1, right, bottom, border);
        GuiScreen.func_73734_a(left, top, left + 1, bottom, border);
        GuiScreen.func_73734_a(right - 1, top, right, bottom, border);
    }

    /** Wraps file paths preferentially after separator characters ('\\' or '/'). */
    static List<String> wrapPath(FontRenderer fr, String path, int maxWidth) {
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

    static List<String> wrapText(FontRenderer fr, String text, int maxWidth) {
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

    private static final class DetailLine {
        final String text;
        final int color, y;
        String trailing;
        int trailingColor;
        int fill, column, rowHeight;
        boolean first, last;
        String before, after;
        DetailLine(String text, int color, int y) {
            this.text = text;
            this.color = color;
            this.y = y;
        }
    }

    static void drawDetailTooltip(FontRenderer fr, DetailCard card, int mx, int my, int screenW, int screenH) {
        if (card == null || card.isEmpty()) return;
        int width = Math.min(300, screenW - 16);
        card.layout(fr, width - 20);
        int header = card.selection == null ? 0 : 17;
        int height = Math.min(screenH - 16, card.bodyHeight + 16 + header);
        int x = Math.max(8, Math.min(mx + 10, screenW - width - 8));
        int y = my + 14 + height <= screenH - 8 ? my + 14 : Math.max(8, my - height - 10);
        int border = card.accentBorder != 0 ? card.accentBorder : 0xff5a5a5a;
        drawFrame(x, y, x + width, y + height, border, 0xf2141418);
        int top = y + 8;
        if (header > 0) {
            preferenceHeader(fr, card, x + 8, top, width - 20);
            top += header;
        }
        if (card.bodyHeight > height - 16 - header) {
            drawTrimmed(fr, L10n.tr("gtnhclienttweaks.migration.diff.scroll"), x + 8, top, width - 20, ACCENT_GOLD);
            top += 14;
        }
        drawViewport(fr, card, x + 8, top, x + width, y + height - 7);
    }

    private static void preferenceHeader(FontRenderer fr, DetailCard card, int x, int y, int width) {
        int statusWidth = fr.func_78256_a(card.selection);
        drawTrimmed(fr, card.heading, x, y, Math.max(20, width - statusWidth - 12), TEXT_PRIMARY);
        fr.func_78261_a(card.selection, x + width - statusWidth, y, card.headingColor);
        GuiScreen.func_73734_a(x, y + 12, x + width, y + 13, 0x45a8c8dd);
    }

    static void drawDetailPanel(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
            String panelTitle, String emptyHint) {
        if (x2 - x1 < 40 || y2 - y1 < 30) return;
        int border = (card != null && card.accentBorder != 0) ? card.accentBorder : 0xff3e3e3e;
        drawFrame(x1, y1, x2, y2, border, 0x84000000);
        int x = x1 + 8, top = y1 + 24, bottom = y2 - 7, width = x2 - x1 - 20;
        if (card != null && card.selection != null) {
            preferenceHeader(fr, card, x, y1 + 8, width);
            drawViewport(fr, card, x, top + 2, x2, bottom);
            return;
        }
        drawTrimmed(fr, panelTitle, x, y1 + 8, width, 0x999999);
        GuiScreen.func_73734_a(x, y1 + 19, x2 - 8, y1 + 20, 0x28ffffff);
        if (card == null || card.isEmpty()) {
            for (String line : wrapText(fr, emptyHint, width)) {
                if (top + 9 > bottom) break;
                drawTrimmed(fr, line, x, top, width, 0x707070);
                top += 11;
            }
            return;
        }
        drawViewport(fr, card, x, top, x2, bottom);
        if (card.maxScroll > 0) {
            String hint = L10n.tr("gtnhclienttweaks.migration.diff.scroll");
            int start = x2 - 9 - fr.func_78256_a(hint);
            if (start > x + fr.func_78256_a(panelTitle) + 6)
                fr.func_78261_a(hint, start, y1 + 8, 0x9ebacc);
        }
    }

    private static void drawViewport(FontRenderer fr, DetailCard card, int x, int top, int right, int bottom) {
        int width = right - x - 12, height = bottom - top;
        if (height < 10) return;
        card.layout(fr, width);
        card.maxScroll = Math.max(0, card.bodyHeight - height);
        card.scrollY = Math.min(card.scrollY, card.maxScroll);
        for (DetailLine line : card.lines) {
            int y = top + line.y - card.scrollY;
            if (y < top) continue;
            if (y + 9 > bottom) break;
            if (line.text == null) GuiScreen.func_73734_a(x, y + 1, x + width, y + 2, 0x30ffffff);
            else {
                int inset = line.fill != 0 || line.column > 0 ? 6 : 0;
                if (line.fill != 0) {
                    int y1 = Math.max(top, y - (line.first ? 3 : 0));
                    int y2 = Math.min(bottom, y + (line.last ? 13 : 11));
                    GuiScreen.func_73734_a(x, y1, x + width, y2, line.fill);
                    GuiScreen.func_73734_a(x, y1, x + 2, y2, 0xff76b9df);
                }
                if (line.column > 0 && line.fill == 0) {
                    int middle = x + width - 12 - line.column;
                    int offset = (line.column + 12) / 2;
                    fr.func_78261_a(line.before, middle - offset - fr.func_78256_a(line.before) / 2, y,
                        line.color);
                    fr.func_78261_a(line.after, middle + offset - fr.func_78256_a(line.after) / 2, y,
                        line.color);
                }
                drawTrimmed(fr, line.text, x + inset, y, width - inset * 2, line.color);
                if (line.trailing != null)
                    fr.func_78261_a(line.trailing, x + width - inset - fr.func_78256_a(line.trailing), y, line.trailingColor);
            }
        }
        // Paint after all row backgrounds so continuation lines cannot cover the values.
        for (DetailLine row : card.lines) {
            if (row.rowHeight == 0) continue;
            int y = top + row.y - card.scrollY;
            if (y >= bottom) break;
            if (y + row.rowHeight <= top) continue;
            int widest = Math.max(fr.func_78256_a(row.before), fr.func_78256_a(row.after));
            float scale = Math.min(4f / 3f, row.column / (float) Math.max(1, widest));
            // Each 11px line ends with 2px of spacing below the 9px glyphs.
            float centerY = y + (row.rowHeight - 2) / 2f;
            if (centerY - 4.5f * scale < top || centerY + 4.5f * scale > bottom) continue;
            int middle = x + width - 12 - row.column;
            int offset = (row.column + 12) / 2;
            centeredValue(fr, row.before, middle - offset, centerY, scale, 0xd4dbe0);
            centeredValue(fr, "→", middle, centerY, scale, 0x94b2c5);
            centeredValue(fr, row.after, middle + offset, centerY, scale, 0xa7ed9d);
        }
        if (card.maxScroll > 0) {
            card.trackTop = top;
            card.thumbHeight = Math.max(10, height * height / card.bodyHeight);
            card.travel = height - card.thumbHeight;
            int thumb = top + Math.round((float) card.travel * card.scrollY / card.maxScroll);
            GuiScreen.func_73734_a(right - 7, top, right - 3, bottom, 0xff303030);
            GuiScreen.func_73734_a(right - 7, thumb, right - 3, thumb + card.thumbHeight, 0xff9ebacc);
        }
    }

    private static void centeredValue(FontRenderer fr, String text, int x, float y, float scale, int color) {
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(x - fr.func_78256_a(text) * scale / 2, y - 4.5f * scale, 0);
            GL11.glScalef(scale, scale, 1);
            fr.func_78261_a(text, 0, 0, color);
        } finally {
            GL11.glPopMatrix();
        }
    }

    static int measureDetailCard(FontRenderer fr, DetailCard card, int cardWidth) {
        if (card == null || card.isEmpty()) return 28;
        int padX = 10, padY = 8;
        int contentW = Math.max(40, cardWidth - padX * 2);
        List<String> headingLines = wrapText(fr, card.heading, contentW);
        int contentH = headingLines.size() * 11;
        boolean hasHeading = !headingLines.isEmpty();
        if (hasHeading && !card.entries.isEmpty()) contentH += 6;
        for (int i = 0; i < card.entries.size(); i++) {
            DetailEntry e = card.entries.get(i);
            if (e.dividerBefore && (i > 0 || hasHeading)) {
                contentH += 6;
            } else {
                contentH += (i == 0 && !hasHeading) ? 0 : e.gapBefore;
            }
            if (!e.label.isEmpty()) contentH += 10;
            List<String> lines = e.isPath ? wrapPath(fr, e.value, contentW) : wrapText(fr, e.value, contentW);
            contentH += lines.size() * 11;
        }
        return Math.max(28, contentH + padY * 2 - 2);
    }

    static void drawStaticDetailCard(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2) {
        if (card == null || x2 - x1 < 40 || y2 - y1 < 24) return;
        int border = card.accentBorder != 0 ? card.accentBorder : 0xff424242;
        drawFrame(x1, y1, x2, y2, border, 0x88000000);
        int padX = 10, padY = 8;
        renderCardBody(fr, card, x1 + padX, y1 + padY, Math.max(40, (x2 - x1) - padX * 2), y2 - 6);
    }

    private static void renderCardBody(FontRenderer fr, DetailCard card, int x, int cy, int contentW, int bottomLimit) {
        List<String> headingLines = wrapText(fr, card.heading, contentW);
        for (String hl : headingLines) {
            if (cy + 9 > bottomLimit) return;
            drawTrimmed(fr, hl, x, cy, contentW, card.headingColor);
            cy += 11;
        }
        boolean hasHeading = !headingLines.isEmpty();
        if (hasHeading && !card.entries.isEmpty() && cy + 6 <= bottomLimit) {
            GuiScreen.func_73734_a(x, cy + 1, x + contentW, cy + 2, 0x28ffffff);
            cy += 6;
        }

        for (int idx = 0; idx < card.entries.size(); idx++) {
            DetailEntry e = card.entries.get(idx);
            if (e.dividerBefore && (idx > 0 || hasHeading)) {
                if (cy + 6 > bottomLimit) return;
                GuiScreen.func_73734_a(x, cy + 1, x + contentW, cy + 2, 0x28ffffff);
                cy += 6;
            } else {
                cy += (idx == 0 && !hasHeading) ? 0 : e.gapBefore;
            }
            if (cy + 10 > bottomLimit) return;
            if (!e.label.isEmpty()) {
                drawTrimmed(fr, e.label, x, cy, contentW, 0x8c8c8c);
                cy += 10;
            }
            List<String> lines = e.isPath ? wrapPath(fr, e.value, contentW) : wrapText(fr, e.value, contentW);
            for (int i = 0; i < lines.size(); i++) {
                if (cy + 9 > bottomLimit) return;
                boolean truncatedNext = (cy + 20 > bottomLimit)
                    && (i + 1 < lines.size() || idx + 1 < card.entries.size());
                String drawnLine = truncatedNext ? ellipsis(fr, lines.get(i) + "...", contentW) : lines.get(i);
                drawTrimmed(fr, drawnLine, x, cy, contentW, e.color);
                if (truncatedNext) return;
                cy += 11;
            }
        }
    }

    static void drawProgressBar(int left, int top, int right, int bottom, int current, int total) {
        if (total <= 0 || current < 0 || right - left < 8 || bottom - top < 4) return;
        drawFrame(left, top, right, bottom, 0xff171717, 0xff555555);
        int span = right - left - 2;
        int filled = (int) ((long) span * Math.min(current, total) / total);
        if (filled > 0) {
            GuiScreen.func_73734_a(left + 1, top + 1, left + 1 + filled, bottom - 1, 0xff80b438);
        }
    }

    static void drawBusyStatus(FontRenderer fr, int x, int y, int width, String title, String message,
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
