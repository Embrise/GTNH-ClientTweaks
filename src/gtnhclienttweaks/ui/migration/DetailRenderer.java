package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Measurement, drawing and scrolling share the same detail rows. */
final class DetailRenderer {
    private DetailRenderer() {}

    private static final int INSET = 6, MARK = 12, GAP = 4, ARROW_WIDTH = 16;
    private static final int GLYPH = 8, PITCH = 11, ROW_PAD = 5;

    enum Comparison {
        IMPORT, DEFAULTS, EXPORT;

        String skip(SettingChange change) {
            if (this != IMPORT) return L10n.tr("gtnhclienttweaks.migration.diff.omit");
            return change.before == null ? L10n.tr("gtnhclienttweaks.migration.diff.leaveEmpty")
                : L10n.tr("gtnhclienttweaks.migration.diff.keep", change.before);
        }

        String apply(SettingChange change) {
            return L10n.tr(this != IMPORT ? "gtnhclienttweaks.migration.diff.include"
                : change.before == null ? "gtnhclienttweaks.migration.diff.add" : "gtnhclienttweaks.migration.diff.use",
                change.value);
        }

        String summary(SettingChange change) {
            if (change.before == null || this == EXPORT) return apply(change);
            if (this == DEFAULTS) return apply(change) + "  |  "
                + L10n.tr("gtnhclienttweaks.migration.diff.ruleDefault", change.before);
            return change.before + " → " + change.value;
        }
    }

    static final class DetailEntry {
        final String label, value;
        final int color;
        final boolean isPath;
        final int gapBefore;
        final boolean dividerBefore;
        SettingChange change;
        int trailingColor;
        String rawKey;
        Runnable toggle;
        boolean checked;

        void selectable(boolean checked, Runnable toggle) {
            this.checked = checked;
            this.toggle = toggle;
        }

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
        Comparison comparison = Comparison.IMPORT;
        private int viewX, viewTop, viewRight, viewBottom;

        private final List<ValueCell> choices = new ArrayList<>();

        private ValueCell hit(int x, int y) {
            if (x < viewX || x >= viewRight || y < viewTop || y >= viewBottom) return null;
            int localY = y - viewTop + scrollY;
            for (ValueCell cell : choices) {
                if (cell.top > localY) break;
                if (localY < cell.bottom && x >= viewX + cell.left && x < viewX + cell.right)
                    return cell;
            }
            return null;
        }

        void click(int x, int y) {
            ValueCell cell = hit(x, y);
            if (cell != null && cell.source != cell.entry.checked)
                cell.entry.toggle.run();
        }

        DetailEntry addChange(String name, String key, SettingChange change) {
            DetailEntry entry = new DetailEntry("", name.isEmpty() ? key : name, 0xe8f0f5, false, 0);
            entry.rawKey = name.isEmpty() ? "" : key;
            entry.change = change;
            entry.trailingColor = 0xa7ed9d;
            entries.add(entry);
            layoutWidth = -1;
            return entry;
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

        private void finishRow(int start, int fill) {
            bodyHeight += ROW_PAD - (PITCH - GLYPH);
            DetailLine row = lines.get(start);
            row.rowHeight = bodyHeight - row.y + ROW_PAD;
            row.fill = fill;
            for (int i = start; i < lines.size(); i++) lines.get(i).inset = INSET;
        }

        // Raw keys are identifiers, not sentences. Prefer a section boundary and avoid a one-letter tail.
        private void identifier(FontRenderer fr, String key, int width, int color) {
            while (fr.func_78256_a(key) > width && key.length() > 1) {
                int limit = Math.max(1, fr.func_78269_a(key, width).length());
                int split = Math.min(limit, Math.max(1, key.length() - 4));
                for (int i = split; i > limit / 2; i--) {
                    if (".:_/".indexOf(key.charAt(i - 1)) >= 0) {
                        split = i;
                        break;
                    }
                }
                line(key.substring(0, split), color, PITCH);
                key = key.substring(split);
            }
            line(key, color, PITCH);
        }

        private void changeRow(FontRenderer fr, DetailEntry e, int width, int column, int index) {
            boolean exportValues = comparison == Comparison.EXPORT;
            int start = lines.size();
            bodyHeight += ROW_PAD;
            int space = width - 2 * INSET;
            SettingChange change = e.change;
            boolean fits = column > 0 && fr.func_78256_a(change.value) <= column
                && (exportValues || change.before != null && fr.func_78256_a(change.before) <= column);
            int reserve = exportValues ? column : 2 * column + ARROW_WIDTH;
            boolean inline = fits && fr.func_78256_a(e.value) + 6 <= space - reserve;
            int color = e.color;
            if (e.rawKey.isEmpty()) identifier(fr, e.value, space, color);
            else for (String part : wrapText(fr, e.value, space)) line(part, color, PITCH);
            if (lines.size() == start) line("", e.color, PITCH);
            if (fits) {
                if (!inline) line("", 0, PITCH);
                DetailLine values = lines.get(lines.size() - 1);
                values.column = column;
                values.before = exportValues ? null : change.before;
                values.arrow = comparison == Comparison.IMPORT;
                values.after = change.value;
                values.trailingColor = e.trailingColor;
            } else {
                for (String part : wrapText(fr, comparison.summary(change), space))
                    line(part, e.trailingColor, PITCH);
            }
            if (!e.rawKey.isEmpty()) identifier(fr, e.rawKey, space, 0x92a2ae);
            finishRow(start, index % 2 == 0 ? 0x9930404b : 0x9925343f);
        }

        // Each choice names its effect, even when the file heading has scrolled out of view.
        private void choiceRow(FontRenderer fr, DetailEntry entry, int width, int index) {
            String keep = comparison.skip(entry.change);
            String use = comparison.apply(entry.change);
            int start = lines.size();
            int space = width - 2 * INSET;
            int col = (space - GAP) / 2;
            bodyHeight += ROW_PAD;
            if (entry.rawKey.isEmpty()) identifier(fr, entry.value, space, entry.color);
            else {
                for (String part : wrapText(fr, entry.value, space)) line(part, entry.color, PITCH);
                if (fr.func_78256_a(entry.value) + fr.func_78256_a(entry.rawKey) + 10 <= space)
                    lines.get(start).key = entry.rawKey;
                else identifier(fr, entry.rawKey, space, 0x92a2ae);
            }
            int valueY = bodyHeight + 5;
            int right = width - INSET;
            ValueCell first = new ValueCell(fr, entry, keep, right - 2 * col - GAP, col, valueY, false);
            ValueCell second = new ValueCell(fr, entry, use, right - col, col, valueY, true);
            first.bottom = second.bottom = Math.max(first.bottom, second.bottom);
            choices.add(first);
            choices.add(second);
            bodyHeight = first.bottom + 3;
            if (comparison == Comparison.DEFAULTS && entry.change.before != null) {
                String reference = L10n.tr("gtnhclienttweaks.migration.diff.ruleDefault", entry.change.before);
                for (String part : wrapText(fr, reference, space)) line(part, TEXT_SUB, PITCH);
            }
            finishRow(start, index % 2 == 0 ? 0x9930404b : 0x9925343f);
        }

        private void layout(FontRenderer fr, int width) {
            if (width == layoutWidth) return;
            layoutWidth = width;
            lines.clear();
            choices.clear();
            bodyHeight = 0;
            if (selection == null)
                for (String text : wrapText(fr, heading, width)) line(text, headingColor, 11);
            if (!lines.isEmpty() && !entries.isEmpty()) line(null, 0, 6);
            String setting = L10n.tr("gtnhclienttweaks.migration.diff.setting");
            boolean exportValues = comparison == Comparison.EXPORT;
            String current = L10n.tr(comparison == Comparison.DEFAULTS ? "gtnhclienttweaks.migration.diff.default"
                : "gtnhclienttweaks.migration.diff.current");
            String after = L10n.tr(comparison != Comparison.IMPORT ? "gtnhclienttweaks.migration.diff.export"
                : "gtnhclienttweaks.migration.diff.after");
            int column = Math.max(width / 5, Math.max(exportValues ? 0 : fr.func_78256_a(current),
                fr.func_78256_a(after)) + 4);
            int reserve = exportValues ? column : 2 * column + ARROW_WIDTH;
            int changeIndex = 0;
            for (DetailEntry e : entries) {
                if (e.dividerBefore) line(null, 0, 6);
                else bodyHeight += e.gapBefore;
                if (!e.label.isEmpty()) line(e.label, 0x999999, 10);
                if (e.rawKey != null) {
                    if (e.toggle != null) {
                        choiceRow(fr, e, width, changeIndex++);
                        continue;
                    }
                    int inset = INSET;
                    boolean table = (exportValues || e.change.before != null)
                        && width - reserve - inset - INSET >= fr.func_78256_a(setting) + 6;
                    if (changeIndex == 0 && table) {
                        DetailLine header = new DetailLine(setting, 0xb2c7d5, bodyHeight + 5);
                        header.inset = inset;
                        header.column = column;
                        header.before = exportValues ? null : current;
                        header.after = after;
                        header.trailingColor = 0xb2c7d5;
                        lines.add(header);
                        bodyHeight += 18;
                    }
                    changeRow(fr, e, width, table ? column : 0, changeIndex++);
                    continue;
                }
                List<String> wrapped = e.isPath ? wrapPath(fr, e.value, width) : wrapText(fr, e.value, width);
                for (String text : wrapped) line(text, e.color, 11);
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
        int trailingColor;
        int inset, fill, column, rowHeight;
        String before, after, key;
        boolean arrow;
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
        int available = Math.max(20, width - statusWidth - 12);
        drawTrimmed(fr, shortenPath(fr, card.heading, available), x, y, available, TEXT_PRIMARY);
        fr.func_78261_a(card.selection, x + width - statusWidth, y, card.headingColor);
        GuiScreen.func_73734_a(x, y + 12, x + width, y + 13, 0x45a8c8dd);
    }

    static void drawDetailPanel(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
            String panelTitle, String emptyHint) {
        drawDetailPanel(fr, card, x1, y1, x2, y2, panelTitle, emptyHint, -1, -1);
    }

    static void drawDetailPanel(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
            String panelTitle, String emptyHint, int mx, int my) {
        if (x2 - x1 < 40 || y2 - y1 < 30) return;
        int border = (card != null && card.accentBorder != 0) ? card.accentBorder : 0xff3e3e3e;
        drawFrame(x1, y1, x2, y2, border, 0x84000000);
        int x = x1 + 8, top = y1 + 24, bottom = y2 - 7, width = x2 - x1 - 20;
        if (card != null && card.selection != null) {
            preferenceHeader(fr, card, x, y1 + 8, width);
            drawViewport(fr, card, x, top + 2, x2, bottom, mx, my);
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
        drawViewport(fr, card, x, top, right, bottom, -1, -1);
    }

    private static void drawViewport(FontRenderer fr, DetailCard card, int x, int top, int right, int bottom,
                                     int mx, int my) {
        int width = right - x - 12, height = bottom - top;
        card.viewX = x;
        card.viewTop = top;
        card.viewRight = x + width;
        card.viewBottom = bottom;
        if (height < 10) return;
        card.layout(fr, width);
        card.scrollStep = Math.min(33, Math.max(1, height - 10));
        card.maxScroll = Math.max(0, card.bodyHeight - height);
        card.scrollY = Math.min(card.scrollY, card.maxScroll);
        ValueCell hover = card.hit(mx, my);
        for (DetailLine line : card.lines) {
            int y = top + line.y - card.scrollY;
            if (y - ROW_PAD >= bottom) break;
            if (line.rowHeight > 0 && y - ROW_PAD + line.rowHeight > top)
                GuiScreen.func_73734_a(x, Math.max(top, y - ROW_PAD), x + width,
                    Math.min(bottom, y - ROW_PAD + line.rowHeight), line.fill);
            if (y < top || y + 9 > bottom) continue;
            if (line.text == null) GuiScreen.func_73734_a(x, y + 1, x + width, y + 2, 0x30ffffff);
            else {
                if (line.key != null)
                    fr.func_78261_a(line.key, x + width - INSET - fr.func_78256_a(line.key), y, 0x92a2ae);
                if (line.column > 0) drawValues(fr, line, x, y, width);
                drawTrimmed(fr, line.text, x + line.inset, y, width - line.inset - (line.inset == 0 ? 0 : INSET), line.color);
            }
        }
        for (ValueCell cell : card.choices) {
            if (cell.top - card.scrollY >= height) break;
            if (cell.bottom > card.scrollY) cell.draw(fr, x, top, bottom, card.scrollY, cell == hover);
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

    /** Local coordinates shared by drawing, scrolling and hit testing. */
    private static final class ValueCell {
        final DetailEntry entry;
        final boolean source;
        final int left, right, top;
        int bottom;
        final List<String> text = new ArrayList<>();

        ValueCell(FontRenderer fr, DetailEntry entry, String action, int left, int width, int y, boolean source) {
            this.entry = entry;
            this.source = source;
            this.left = left;
            this.right = left + width;
            this.top = y - 4;
            int space = width - MARK - 6;
            for (String line : wrapText(fr, action, space)) {
                while (fr.func_78256_a(line) > space && line.length() > 1) {
                    int split = Math.max(1, fr.func_78269_a(line, space).length());
                    text.add(line.substring(0, split));
                    line = line.substring(split);
                }
                text.add(line);
            }
            bottom = y + text.size() * PITCH + 1;
        }

        void draw(FontRenderer fr, int x, int start, int end, int scroll, boolean hover) {
            boolean chosen = entry.checked == source;
            int y = start + top - scroll;
            int ink = source ? 0xa7ed9d : 0x9bd6ff;
            int fill = chosen ? source ? 0xff244634 : 0xff26435a : 0xff19232c;
            int border = hover ? 0xffffffff : chosen ? 0xff000000 | ink : 0xff53636e;
            int y1 = Math.max(start, y), y2 = Math.min(end, start + bottom - scroll);
            GuiScreen.func_73734_a(x + left, y1, x + right, y2, border);
            if (y2 - y1 > 2)
                GuiScreen.func_73734_a(x + left + 1, y1 + 1, x + right - 1, y2 - 1, fill);
            for (String part : text) {
                if (y + 4 >= start && y + 13 <= end) {
                    if (chosen && y == start + top - scroll) {
                        for (int i = 0; i < 6; i++) {
                            int dy = y + 9 - Math.abs(2 - i);
                            GuiScreen.func_73734_a(x + left + 3 + i, dy, x + left + 4 + i, dy + 2, 0xff000000 | ink);
                        }
                    }
                    int center = x + (left + right + MARK) / 2;
                    fr.func_78261_a(part, center - fr.func_78256_a(part) / 2, y + 4,
                        hover ? TEXT_PRIMARY : chosen ? ink : 0xc1cbd3);
                }
                y += PITCH;
            }
        }
    }

    private static void drawValues(FontRenderer fr, DetailLine line, int x, int y, int width) {
        int right = x + width - INSET - line.column / 2;
        fr.func_78261_a(line.after, right - fr.func_78256_a(line.after) / 2, y, line.trailingColor);
        if (line.before == null) return;
        int left = right - ARROW_WIDTH - line.column;
        fr.func_78261_a(line.before, left - fr.func_78256_a(line.before) / 2, y, 0xc3d0d9);
        if (!line.arrow) return;
        int middle = (left + right) / 2, cy = y + GLYPH / 2;
        GuiScreen.func_73734_a(middle - 4, cy, middle + 4, cy + 1, 0xff91adbc);
        for (int i = 0; i < 4; i++)
            GuiScreen.func_73734_a(middle + 1 + i, cy - 3 + i, middle + 2 + i, cy + 4 - i, 0xff91adbc);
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
