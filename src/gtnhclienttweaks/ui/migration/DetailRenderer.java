package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.opengl.GL11;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Measurement, drawing and scrolling share the same detail rows. */
final class DetailRenderer {
    private DetailRenderer() {}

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
        private int trackTop, travel, thumbHeight, layoutWidth = -1, bodyHeight, scrollStep = 33;
        private final List<DetailLine> lines = new ArrayList<>();

        boolean scroll(int delta) {
            int before = scrollY;
            scrollY = Math.max(0, Math.min(maxScroll, scrollY - Integer.signum(delta) * scrollStep));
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
                    comparisonLine(setting, 0xb2c7d5, current, after, column, 16);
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
                    bodyHeight += 3;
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
        card.scrollStep = Math.min(33, Math.max(1, height - 10));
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
                    int y2 = Math.min(bottom, y + (line.last ? 12 : 11));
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
        card.layout(fr, Math.max(40, cardWidth - 20));
        return Math.max(28, card.bodyHeight + 14);
    }

    // Use the same wrapped lines for measurement, painting and scrollbar hit testing.
    static void drawStaticDetailCard(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2) {
        if (card == null || x2 - x1 < 40 || y2 - y1 < 24) return;
        drawFrame(x1, y1, x2, y2, card.accentBorder != 0 ? card.accentBorder : 0xff424242, 0x88000000);
        drawViewport(fr, card, x1 + 8, y1 + 7, x2, y2 - 7);
    }
}
