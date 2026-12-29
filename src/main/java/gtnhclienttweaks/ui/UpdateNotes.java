package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;

import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.update.UpdateManifest;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;

/** Layout and rendering of wrapped release notes and plain failure details. */
final class UpdateNotes extends Gui {
    static final int NOTE_STEP = 12;
    private static final int HEADING_STEP = 15;
    private static final int ITEM_GAP = 4;
    private static final int PARAGRAPH_GAP = 5;
    private static final int TOPIC_GAP = 8;
    static final String BOLD = "\u00a7l";
    static final int NOTE_INSET = 14;
    private static final int LIST_INDENT = 5;
    private static final int LABEL_GAP = 5;
    private static final int BADGE_PADDING = 17;
    private static final int BODY_COLOR = 0xf7f7f7;

    // Authored note markers. Draw small pixel icons without relying on font coverage.
    private enum Badge {
        IMPORTANT(0xff293e59, 0xffadceff, 0x407e7e7c404040L, new String(new char[]{'重', '要'}), "Important"),
        NEW(0xff30452a, 0xffbce69e, 0x0008083e080800L, new String(new char[]{'新', '增'}), "New"),
        IMPROVED(0xff1c404d, 0xff91ddf4, 0x000f0305091020L, new String(new char[]{'优', '化'}), "Improved"),
        FIXED(0xff1d443b, 0xff91e6c6, 0x00010244281000L, new String(new char[]{'修', '复'}), "Fixed"),
        TIP(0xff3e3356, 0xffd7bcff, 0x0800180808081cL, new String(new char[]{'提', '示'}), "Tip");

        final int color, ink;
        final long icon;
        final String[] markers;

        Badge(int color, int ink, long icon, String... markers) {
            this.color = color;
            this.ink = ink;
            this.icon = icon;
            this.markers = markers;
        }

        static Badge find(String marker) {
            for (Badge badge : values())
                for (String name : badge.markers)
                    if (name.equals(marker)) return badge;
            return null;
        }
    }

    // One line of the real reader (or a small vertical gap), including its own
    // layout. No parallel text/indent/heading arrays to keep synchronized.
    private static final class NoteLine {
        final String text, label;
        final int indent, height, color;
        final boolean heading;

        NoteLine(String text, int indent, int height, int color, boolean heading, String label) {
            this.text = text;
            this.indent = indent;
            this.height = height;
            this.color = color;
            this.heading = heading;
            this.label = label;
        }
    }

    private final List<NoteLine> rows = new ArrayList<>();
    private int labelColumn;

    int size() { return rows.size(); }
    int height(int index) { return rows.get(index).height; }

    void failure(FontRenderer font, String detailText, int maxWidth) {
        rows.clear();
        // Keep even unbroken paths/error tokens readable. Do not interpret the error as release notes.
        for (String line : UiChrome.wrapText(font, detailText, maxWidth)) {
            if (font.getStringWidth(line) > maxWidth) {
                for (String part : UiChrome.wrapPath(font, line, maxWidth))
                    rows.add(new NoteLine(part, 0, NOTE_STEP, BODY_COLOR, false, null));
            } else rows.add(new NoteLine(line, 0, NOTE_STEP, BODY_COLOR, false, null));
        }
    }

    void release(FontRenderer fr, UpdateManifest source, String current, int maxWidth) {
        rows.clear();
        if (source == null || source.summary.isEmpty()) return;
        Map<String, String> groups = source.notesSince(current);
        labelColumn = 0;
        for (String text : groups.values()) {
            for (Badge badge : Badge.values()) {
                for (String marker : badge.markers) {
                    if (text.contains("【" + marker + "】"))
                        labelColumn = Math.max(labelColumn, fr.getStringWidth(marker));
                }
            }
        }
        labelColumn += BADGE_PADDING + LABEL_GAP;
        for (Map.Entry<String, String> group : groups.entrySet()) {
            if (groups.size() > 1) {
                if (!rows.isEmpty()) rows.add(new NoteLine("", 0, TOPIC_GAP, 0, false, null));
                rows.add(new NoteLine(ModVersion.displayVersion(group.getKey()), 0, HEADING_STEP,
                    UiChrome.TEXT_PRIMARY, true, null));
            }
            appendText(rows, fr, group.getValue(), maxWidth);
        }
    }

    void draw(FontRenderer font, int left, int y, int notesWidth, int offset, int capacity) {
        for (int i = 0; i < capacity; i++) {
            NoteLine row = rows.get(offset + i);
            if (!row.text.isEmpty()) {
                int x = left + NOTE_INSET + row.indent;
                if (row.label != null) {
                    drawBadge(font, row.label, x - labelColumn, y);
                }
                UiChrome.drawTrimmed(font, (row.heading ? BOLD : "") + row.text,
                    x, y, notesWidth - (x - left) - NOTE_INSET, row.color);
            }
            y += row.height;
        }
    }

    private void drawBadge(FontRenderer font, String marker, int x, int y) {
        Badge badge = Badge.find(marker);
        int width = labelColumn - LABEL_GAP;
        drawRect(x, y - 1, x + width, y + 9, badge.color);
        for (int row = 0; row < 7; row++) {
            int bits = (int) (badge.icon >> (8 * (6 - row)));
            for (int col = 0; col < 7; col++) {
                if ((bits & (64 >> col)) != 0)
                    drawRect(x + 3 + col, y + 1 + row, x + 4 + col, y + 2 + row, badge.ink);
            }
        }
        UiChrome.centered(font, marker, x + 14 + (width - BADGE_PADDING) / 2, y,
            width - BADGE_PADDING, badge.ink);
    }

    private void appendText(List<NoteLine> lines, FontRenderer fr, String text, int maxWidth) {
        boolean paragraph = false;
        BreakIterator breaks = BreakIterator.getLineInstance(Locale.ROOT);
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                paragraph = true;
                continue;
            }
            String para = line.replaceFirst("^[-*+\\u2022\\u00b7]\\s+", "");
            boolean item = !para.equals(line) || para.matches("^\\d+[.)]\\s+.*");
            boolean topic = !item && para.length() > 2 && para.startsWith("【")
                && para.indexOf('】') == para.length() - 1;
            if (!lines.isEmpty()) {
                NoteLine previous = lines.get(lines.size() - 1);
                int gap = topic ? TOPIC_GAP : paragraph ? PARAGRAPH_GAP : item ? ITEM_GAP : 0;
                if (gap > 0 && !previous.heading && !previous.text.isEmpty())
                    lines.add(new NoteLine("", 0, gap, 0, false, null));
            }
            paragraph = false;
            int indent = item ? LIST_INDENT * (Character.isWhitespace(raw.charAt(0)) ? 2 : 1) : 0;
            if (topic) para = para.substring(1, para.length() - 1);
            String label = null;
            if (!topic && para.startsWith("【")) {
                int close = para.indexOf('】');
                if (close > 1 && close + 1 < para.length()) {
                    String marker = para.substring(1, close);
                    String body = para.substring(close + 1).trim();
                    if (Badge.find(marker) != null && !body.isEmpty()
                            && maxWidth - indent - labelColumn >= fr.getStringWidth(marker)) {
                        label = marker;
                        indent = Math.max(0, indent - LIST_INDENT) + labelColumn;
                        para = body;
                    }
                }
            }
            int available = Math.max(1, maxWidth - indent);
            // Respect legal Unicode line breaks. Only rebalance a short final
            // fragment; do not force per-version line breaks into the source.
            breaks.setText(para);
            String style = topic ? BOLD : "";
            for (int from = 0; from < para.length();) {
                int fit = from;
                while (fit < para.length()) {
                    int next = fit + Character.charCount(para.codePointAt(fit));
                    if (fit > from && fr.getStringWidth(style + para.substring(from, next)) > available) break;
                    fit = next;
                }
                int end = fit == para.length() ? fit : breaks.preceding(fit + 1);
                if (end <= from) end = fit;
                while (end < para.length() && para.length() - end < available
                        && fr.getStringWidth(style + para.substring(end)) < Math.min(36, available / 4)) {
                    int earlier = breaks.preceding(end);
                    if (earlier <= from || fr.getStringWidth(style + para.substring(from, earlier)) < available * 2 / 3
                            || fr.getStringWidth(style + para.substring(earlier)) > available) break;
                    end = earlier;
                }
                lines.add(new NoteLine(para.substring(from, end), indent, topic ? HEADING_STEP : NOTE_STEP,
                    topic ? UiChrome.ACCENT_BLUE : BODY_COLOR, topic, from == 0 ? label : null));
                from = end;
            }
        }
    }
}
