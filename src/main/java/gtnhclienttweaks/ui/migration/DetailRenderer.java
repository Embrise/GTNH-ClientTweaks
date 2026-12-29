package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import static gtnhclienttweaks.ui.shared.UiChrome.*;

/** Measurement, drawing and scrolling share the same detail rows. */
final class DetailRenderer {
    private DetailRenderer() {}

    private static final int INSET = 6, MARK = 12, GAP = 4, ARROW_WIDTH = 16;
    private static final int GLYPH = 8, PITCH = 11, ROW_PAD = 5;
    // A plan's two states use one colour throughout the result row, not per value or action.
    static final int IMPORT_SELECTED_TEXT = 0x9be69b, IMPORT_RETAINED_TEXT = TEXT_SECONDARY;
    private static final int HELP_WIDTH = 11, HELP_HEIGHT = 9, HELP_GAP = 3, TIP_PAD = 5;

    private enum HelpKind {
        SKIPPED("helpSkipped"), DEFAULT_CHANGE("helpDefaults");
        final String key;
        HelpKind(String key) { this.key = "gtnhclienttweaks.migration.diff." + key; }
    }

    /** Compact, read-only observation label with its own independent help icon. */
    private static final class HelpSpan {
        final String text;
        final int left, color, icon;
        final HelpKind kind;
        HelpSpan(String text, int left, int color, int icon, HelpKind kind) {
            this.text = text; this.left = left; this.color = color; this.icon = icon; this.kind = kind;
        }
    }

    private static final class HelpHover {
        final HelpKind kind;
        final int x, y;
        HelpHover(HelpKind kind, int x, int y) { this.kind = kind; this.x = x; this.y = y; }
    }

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
        String rawKey, keep, use, fileCounts, note;
        String skippedStat = "", defaultsStat = "";
        Runnable toggle, open;
        boolean checked, bothOfficialDefaults;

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
        String hoveredKey = "", hoveredHelp = "";
        Comparison comparison = Comparison.IMPORT;
        private int viewX, viewTop, viewRight, viewBottom, viewClipTop;
        private CompareTable compareTable;

        private final List<ValueCell> choices = new ArrayList<>();

        private ValueCell hit(int x, int y) {
            if (x < viewX || x >= viewRight || y < viewTop || y >= viewBottom) return null;
            int localY = y - viewTop + scrollY;
            for (ValueCell cell : choices) {
                if (cell.top > localY) break;
                if (localY < cell.bottom && x >= viewX + cell.left && x < viewX + cell.right) {
                    return cell.hit(y, viewTop, viewBottom, scrollY) ? cell : null;
                }
            }
            return null;
        }

        void click(int x, int y) {
            if (compareTable != null) {
                DetailEntry selected = compareTable.hit(x - viewX, y - viewTop + scrollY, viewClipTop - viewTop + scrollY,
                    viewBottom - viewTop + scrollY);
                if (selected != null && x >= viewX && x < viewRight && y >= viewClipTop && y < viewBottom) {
                    selected.toggle.run();
                    return;
                }
            }
            ValueCell cell = hit(x, y);
            if (cell != null) {
                if (cell.source != cell.entry.checked) cell.entry.toggle.run();
                return;
            }
            if (x < viewX || x >= viewRight || y < viewClipTop || y >= viewBottom) return;
            for (DetailLine line : lines) {
                int lineY = viewTop + line.y - scrollY;
                if (lineY > y) break;
                if (line.open != null && lineY >= viewClipTop && lineY + 9 <= viewBottom
                        && y >= lineY && y < lineY + 9 && x >= viewX + line.inset
                        && x < viewX + line.inset + line.textWidth) {
                    line.open.run();
                    return;
                }
            }
        }

        DetailEntry addFile(String path, String counts, int color, int countColor) {
            return addSelection(path, counts, color, countColor, true);
        }

        DetailEntry addSelection(String name, String status, int color, int statusColor, boolean isPath) {
            DetailEntry entry = new DetailEntry("", name, color, isPath, 7);
            entry.fileCounts = status;
            entry.trailingColor = statusColor;
            entries.add(entry);
            layoutWidth = -1;
            return entry;
        }

        DetailEntry addChange(String name, String key, SettingChange change) {
            DetailEntry entry = new DetailEntry("", name.isEmpty() ? key : name, TEXT_PRIMARY, false, 0);
            entry.rawKey = name.isEmpty() ? "" : key;
            entry.change = change;
            entry.trailingColor = ACCENT_GREEN;
            entries.add(entry);
            layoutWidth = -1;
            return entry;
        }

        final List<DetailEntry> entries = new ArrayList<>();
        private boolean pendingDivider;
        int scrollY, maxScroll;
        private int trackTop, travel, thumbHeight, layoutWidth = -1, bodyHeight, scrollStep = 33;
        private final List<DetailLine> lines = new ArrayList<>();

        private void clearViewport() {
            viewX = viewRight = viewTop = viewBottom = viewClipTop = maxScroll = 0;
            hoveredKey = hoveredHelp = "";
        }

        boolean scroll(int delta) {
            int before = scrollY;
            scrollY = Math.max(0, Math.min(maxScroll, scrollY - Integer.signum(delta) * scrollStep));
            if (before != scrollY) hoveredHelp = "";
            return before != scrollY;
        }

        void drag(int y) {
            scrollY = Math.max(0, Math.min(maxScroll, Math.round(
                (y - trackTop - thumbHeight / 2f) * maxScroll / Math.max(1, travel))));
            hoveredHelp = "";
        }

        private void line(String value, int color, int height) {
            lines.add(new DetailLine(value, color, bodyHeight));
            bodyHeight += height;
        }

        private void finishRow(int start) {
            bodyHeight += ROW_PAD - (PITCH - GLYPH);
            DetailLine row = lines.get(start);
            row.rowHeight = bodyHeight - row.y + ROW_PAD;
            for (int i = start; i < lines.size(); i++) lines.get(i).inset = INSET;
        }

        // Raw keys are identifiers, not sentences. Prefer a section boundary and avoid a one-letter tail.
        private void identifier(FontRenderer fr, String key, int width, int color) {
            for (String part : identifierParts(fr, key, width)) line(part, color, PITCH);
        }

        private void fileRow(FontRenderer fr, DetailEntry entry, int width) {
            List<String> parts = entry.isPath ? wrapPath(fr, entry.value, width) : wrapText(fr, entry.value, width);
            for (String part : parts) line(part, entry.color, PITCH);
            if (!entry.fileCounts.isEmpty()) {
                if (parts.isEmpty()) line("", entry.color, PITCH);
                int countWidth = fr.getStringWidth(entry.fileCounts);
                if (countWidth > width) {
                    for (String part : wrapText(fr, entry.fileCounts, width)) line(part, entry.trailingColor, PITCH);
                } else {
                    DetailLine last = lines.get(lines.size() - 1);
                    if (fr.getStringWidth(last.text) + 8 + countWidth > width) line("", 0, PITCH);
                    DetailLine counts = lines.get(lines.size() - 1);
                    counts.fileCounts = entry.fileCounts;
                    counts.trailingColor = entry.trailingColor;
                }
            }
        }

        // Only the current card's own observation summary has help icons.
        private void helpLines(FontRenderer fr, DetailEntry entry, int width) {
            String[] values = {entry.skippedStat, entry.defaultsStat};
            HelpKind[] kinds = {HelpKind.SKIPPED, HelpKind.DEFAULT_CHANGE};
            DetailLine current = null;
            int used = 0;
            for (int i = 0; i < values.length; i++) {
                if (values[i].isEmpty()) continue;
                int reserve = HELP_GAP + HELP_WIDTH;
                List<String> parts = helpParts(fr, values[i], Math.max(1, width - reserve));
                for (int j = 0; j < parts.size(); j++) {
                    String part = parts.get(j);
                    HelpKind kind = j == parts.size() - 1 ? kinds[i] : null;
                    int textWidth = fr.getStringWidth(part), size = textWidth + (kind == null ? 0 : reserve);
                    if (current == null || j > 0 || used + size > width) {
                        line("", TEXT_SUB, PITCH);
                        current = lines.get(lines.size() - 1);
                        current.help = new ArrayList<>();
                        used = 0;
                    }
                    current.help.add(new HelpSpan(part, used, ACCENT_GOLD,
                        used + textWidth + HELP_GAP, kind));
                    used += size + 8;
                }
            }
        }

        private void changeRow(FontRenderer fr, DetailEntry e, int width, int column) {
            boolean exportValues = comparison == Comparison.EXPORT;
            int start = lines.size();
            bodyHeight += ROW_PAD;
            int space = width - 2 * INSET;
            SettingChange change = e.change;
            boolean fits = column > 0 && fr.getStringWidth(change.value) <= column
                && (exportValues || change.before != null && fr.getStringWidth(change.before) <= column);
            int reserve = exportValues ? column : 2 * column + ARROW_WIDTH;
            boolean inline = fits && fr.getStringWidth(e.value) + 6 <= space - reserve;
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
            if (!e.rawKey.isEmpty()) identifier(fr, e.rawKey, space, TEXT_MUTED);
            finishRow(start);
        }

        // Choose one layout for the whole file. If stacking makes more complete actions fit,
        // prioritize their readable values over keeping the setting name in the same row.
        private int choiceWidth(FontRenderer fr, int width) {
            int space = Math.max(1, width - 2 * INSET);
            int stackColumn = Math.max(1, (space - GAP) / 2);
            int name = space / 3;
            int inlineColumn = Math.max(1, (space - name - 2 * GAP) / 2);
            int longestAction = 0;
            int inlineFit = 0, stackFit = 0, inlineRows = 0, count = 0;
            for (DetailEntry entry : entries) {
                if (entry.toggle == null) continue;
                entry.keep = comparison.skip(entry.change);
                entry.use = comparison.apply(entry.change);
                int keep = fr.getStringWidth(entry.keep) + MARK + 6;
                int use = fr.getStringWidth(entry.use) + MARK + 6;
                int action = Math.max(keep, use);
                longestAction = Math.max(longestAction, action);
                if (keep <= inlineColumn) inlineFit++;
                if (use <= inlineColumn) inlineFit++;
                if (keep <= stackColumn) stackFit++;
                if (use <= stackColumn) stackFit++;
                if (action <= inlineColumn) inlineRows++;
                count++;
            }
            if (count == 0 || stackFit > inlineFit || inlineRows * 2 <= count) return 0;
            return Math.min(inlineColumn, Math.max(longestAction, space / 4));
        }

        private void choiceRow(FontRenderer fr, DetailEntry entry, int width, int col) {
            int start = lines.size();
            int space = width - 2 * INSET;
            int nameWidth = col == 0 ? space : space - 2 * (col + GAP);
            bodyHeight += (CHOICE_HEIGHT - GLYPH) / 2;
            int valueY = bodyHeight;
            if (entry.rawKey.isEmpty()) identifier(fr, entry.value, nameWidth, entry.color);
            else for (String part : wrapText(fr, entry.value, nameWidth)) identifier(fr, part, nameWidth, entry.color);
            for (int i = start; i < lines.size(); i++) {
                DetailLine label = lines.get(i);
                label.inset = INSET;
                label.key = entry.rawKey;
            }
            if (col == 0) {
                col = (space - GAP) / 2;
                valueY = bodyHeight + 4;
            }
            int right = width - INSET;
            ValueCell first = new ValueCell(fr, entry, entry.keep, right - 2 * col - GAP, col, valueY, false);
            ValueCell second = new ValueCell(fr, entry, entry.use, right - col, col, valueY, true);
            first.bottom = second.bottom = Math.max(bodyHeight + 1, Math.max(first.bottom, second.bottom));
            choices.add(first);
            choices.add(second);
            bodyHeight = first.bottom + 2;
            if (comparison == Comparison.DEFAULTS && entry.change.before != null) {
                String reference = L10n.tr("gtnhclienttweaks.migration.diff.ruleDefault", entry.change.before);
                for (String part : wrapText(fr, reference, space)) line(part, TEXT_SUB, PITCH);
            }
        }

        private void note(FontRenderer fr, String note, int width) {
            if (note == null || note.isEmpty()) return;
            bodyHeight += 4;
            for (String part : wrapText(fr, note, width)) line(part, ACCENT_GOLD, PITCH);
        }

        private void layout(FontRenderer fr, int width) {
            if (width == layoutWidth) return;
            layoutWidth = width;
            lines.clear();
            choices.clear();
            compareTable = null;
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
            int column = Math.max(width / 5, Math.max(exportValues ? 0 : fr.getStringWidth(current),
                fr.getStringWidth(after)) + 4);
            int reserve = exportValues ? column : 2 * column + ARROW_WIDTH;
            int choiceWidth = comparison == Comparison.IMPORT ? 0 : choiceWidth(fr, width);
            boolean headerShown = false;
            for (DetailEntry e : entries) {
                if (e.dividerBefore) line(null, 0, 6);
                else bodyHeight += e.gapBefore;
                if (!e.label.isEmpty()) line(e.label, 0x999999, 10);
                if (e.fileCounts != null) {
                    fileRow(fr, e, width);
                    continue;
                }
                if (!e.skippedStat.isEmpty() || !e.defaultsStat.isEmpty()) {
                    helpLines(fr, e, width);
                    continue;
                }
                if (e.change != null) {
                    if (e.toggle != null) {
                        if (comparison == Comparison.IMPORT) {
                            if (compareTable == null) {
                                compareTable = new CompareTable(fr, width, bodyHeight);
                                bodyHeight = compareTable.headerBottom;
                            }
                            bodyHeight = compareTable.add(fr, e, bodyHeight);
                        } else {
                            choiceRow(fr, e, width, choiceWidth);
                            note(fr, e.note, width);
                        }
                        continue;
                    }
                    int inset = INSET;
                    boolean table = (exportValues || e.change.before != null)
                        && width - reserve - inset - INSET >= fr.getStringWidth(setting) + 6;
                    if (!headerShown && table) {
                        headerShown = true;
                        DetailLine header = new DetailLine(setting, TEXT_SUB, bodyHeight + 5);
                        header.inset = inset;
                        header.column = column;
                        header.before = exportValues ? null : current;
                        header.after = after;
                        header.trailingColor = TEXT_SUB;
                        lines.add(header);
                        bodyHeight += 18;
                    }
                    changeRow(fr, e, width, table ? column : 0);
                    note(fr, e.note, width);
                    continue;
                }
                // Read-only skipped settings have no action row to hover over. Draw
                // the original key as scrollable content, like a reviewed change.
                if (e.rawKey != null && !e.rawKey.isEmpty()) {
                    if (!e.value.equals(e.rawKey)) {
                        for (String text : wrapText(fr, e.value, width)) identifier(fr, text, width, e.color);
                    }
                    identifier(fr, e.rawKey, width, e.value.equals(e.rawKey) ? e.color : TEXT_MUTED);
                    continue;
                }
                int first = lines.size();
                if (e.open != null) identifier(fr, e.value, width, e.color);
                else {
                    List<String> wrapped = e.isPath ? wrapPath(fr, e.value, width) : wrapText(fr, e.value, width);
                    for (String text : wrapped) line(text, e.color, 11);
                }
                for (int i = first; i < lines.size(); i++) {
                    DetailLine value = lines.get(i);
                    value.key = e.rawKey;
                    value.open = e.open;
                    value.textWidth = Math.min(width, fr.getStringWidth(value.text));
                }
            }
        }

        DetailCard(String heading, int headingColor) {
            this.heading = heading == null ? "" : heading;
            this.headingColor = headingColor;
        }

        DetailCard divide() {
            // Both heading styles already separate the title from the first entry.
            if (!entries.isEmpty()) pendingDivider = true;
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

        /** Keep the visible statistics as text; the question marks are separate non-actionable decor. */
        void addAttention(String text, String skipped, String defaults) {
            if (text.isEmpty()) return;
            addText(text, ACCENT_GOLD);
            DetailEntry entry = entries.get(entries.size() - 1);
            entry.skippedStat = skipped;
            entry.defaultsStat = defaults;
        }

        DetailCard addLink(String label, String value, int color, Runnable open) {
            if (value == null || value.isEmpty()) return this;
            addSpaced(label, value, color, false, entries.isEmpty() ? 0 : 4);
            entries.get(entries.size() - 1).open = open;
            return this;
        }

        void addReadOnlySetting(String name, String rawKey, int color) {
            if (name == null || name.isEmpty()) name = rawKey;
            if (name == null || name.isEmpty()) return;
            addSpaced("", name, color, false, 0);
            entries.get(entries.size() - 1).rawKey = rawKey;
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
        int inset, column, rowHeight, textWidth;
        Runnable open;
        String before, after, key, fileCounts;
        boolean arrow;
        List<HelpSpan> help;
        DetailLine(String text, int color, int y) {
            this.text = text;
            this.color = color;
            this.y = y;
        }
    }

    private static void preferenceHeader(FontRenderer fr, DetailCard card, int x, int y, int width) {
        int statusWidth = fr.getStringWidth(card.selection);
        int available = Math.max(20, width - statusWidth - 12);
        drawTrimmed(fr, shortenPath(fr, card.heading, available), x, y, available, TEXT_PRIMARY);
        fr.drawStringWithShadow(card.selection, x + width - statusWidth, y, card.headingColor);
        GuiScreen.drawRect(x, y + 12, x + width, y + 13, 0x40ffffff);
    }

    static void drawDetailPanel(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
            String panelTitle, String emptyHint) {
        drawDetailPanel(fr, card, x1, y1, x2, y2, panelTitle, emptyHint, -1, -1);
    }

    static void drawDetailPanel(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
            String panelTitle, String emptyHint, int mx, int my) {
        if (x2 - x1 < 40 || y2 - y1 < 30) {
            if (card != null) card.clearViewport();
            return;
        }
        int border = (card != null && card.accentBorder != 0) ? card.accentBorder : LIST_EDGE;
        drawFrame(x1, y1, x2, y2, border, LIST_BG);
        int x = x1 + 8, top = y1 + 24, bottom = y2 - 7, width = x2 - x1 - 20;
        if (card != null && card.selection != null) {
            preferenceHeader(fr, card, x, y1 + 8, width);
            drawViewport(fr, card, x, top + 2, x2, bottom, mx, my);
            return;
        }
        drawTrimmed(fr, panelTitle, x, y1 + 8, width, 0x999999);
        GuiScreen.drawRect(x, y1 + 19, x2 - 8, y1 + 20, 0x28ffffff);
        if (card == null || card.isEmpty()) {
            for (String line : wrapText(fr, emptyHint, width)) {
                if (top + 9 > bottom) break;
                drawTrimmed(fr, line, x, top, width, 0x707070);
                top += 11;
            }
            return;
        }
        drawViewport(fr, card, x, top, x2, bottom, mx, my);
        if (card.maxScroll > 0) {
            String hint = L10n.tr("gtnhclienttweaks.migration.diff.scroll");
            int start = x2 - 9 - fr.getStringWidth(hint);
            if (start > x + fr.getStringWidth(panelTitle) + 6)
                fr.drawStringWithShadow(hint, start, y1 + 8, TEXT_MUTED);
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
        card.hoveredKey = card.hoveredHelp = "";
        if (height < 10 || width < 1) {
            card.clearViewport();
            return;
        }
        card.layout(fr, width);
        card.scrollStep = Math.min(card.choices.isEmpty() && card.compareTable == null ? 33 : CHOICE_HEIGHT,
            Math.max(1, height - 10));
        card.maxScroll = Math.max(0, card.bodyHeight - height);
        card.scrollY = Math.min(card.scrollY, card.maxScroll);
        int clip = top;
        if (card.compareTable != null && card.compareTable.pinHeader(card.scrollY, height))
            clip += card.compareTable.headerHeight();
        card.viewClipTop = clip;
        ValueCell hover = card.hit(mx, my);
        HelpHover help = null;
        for (DetailLine line : card.lines) {
            int y = top + line.y - card.scrollY;
            if (y - ROW_PAD >= bottom) break;
            if (line.rowHeight > 0) {
                int rowTop = y - ROW_PAD;
                int rowEnd = rowTop + line.rowHeight;
                if (rowEnd <= clip) continue;
                GuiScreen.drawRect(x, Math.max(clip, rowTop), x + width, Math.min(bottom, rowEnd), CARD_BG);
                if (rowTop > clip) GuiScreen.drawRect(x, rowTop, x + width, rowTop + 1, 0x30ffffff);
            }
            if (y < clip || y + 9 > bottom) continue;
            if (line.help != null) {
                HelpHover over = drawHelpLine(fr, line.help, x, y, width, mx, my);
                if (over != null) help = over;
                continue;
            }
            if (line.text == null) GuiScreen.drawRect(x, y + 1, x + width, y + 2, 0x30ffffff);
            else {
                if (line.key != null && !line.key.isEmpty() && my >= y && my < y + 9
                        && mx >= x + line.inset && mx < x + line.inset + fr.getStringWidth(line.text))
                    card.hoveredKey = line.key;
                if (line.column > 0) drawValues(fr, line, x, y, width);
                if (line.fileCounts != null)
                    fr.drawStringWithShadow(line.fileCounts, x + width - fr.getStringWidth(line.fileCounts), y,
                        line.trailingColor);
                boolean linkHover = line.open != null && my >= y && my < y + 9
                    && mx >= x + line.inset && mx < x + line.inset + line.textWidth;
                drawTrimmed(fr, line.text, x + line.inset, y, width - line.inset - (line.inset == 0 ? 0 : INSET),
                    linkHover ? TEXT_HOVER : line.color);
                if (linkHover) GuiScreen.drawRect(x + line.inset, y + 8,
                    x + line.inset + Math.min(line.textWidth, width - line.inset), y + 9, TEXT_HOVER);
            }
        }
        for (ValueCell cell : card.choices) {
            if (cell.top - card.scrollY >= height) break;
            if (cell.bottom > card.scrollY) cell.draw(fr, x, top, bottom, card.scrollY, cell == hover);
        }
        if (card.compareTable != null) {
            String key = card.compareTable.draw(fr, x, top, clip, bottom, card.scrollY, mx, my);
            if (!key.isEmpty()) card.hoveredKey = key;
        }
        if (card.maxScroll > 0) {
            card.trackTop = top;
            card.thumbHeight = Math.max(10, height * height / card.bodyHeight);
            card.travel = height - card.thumbHeight;
            int thumb = top + Math.round((float) card.travel * card.scrollY / card.maxScroll);
            GuiScreen.drawRect(right - 7, top, right - 3, bottom, 0xff303030);
            GuiScreen.drawRect(right - 7, thumb, right - 3, thumb + card.thumbHeight, 0xff999999);
        }
        if (help != null) drawHelpTip(fr, card, help, x, clip, x + width, bottom);
    }

    private static List<String> helpParts(FontRenderer fr, String value, int width) {
        List<String> parts = new ArrayList<>();
        for (String part : wrapText(fr, value, width)) parts.addAll(identifierParts(fr, part, width));
        return parts;
    }

    private static HelpHover drawHelpLine(FontRenderer fr, List<HelpSpan> spans, int x, int y, int width, int mx, int my) {
        HelpHover hovered = null;
        for (HelpSpan span : spans) {
            drawTrimmed(fr, span.text, x + span.left, y, width - span.left, span.color);
            if (span.kind == null || span.icon + HELP_WIDTH > width) continue;
            int icon = x + span.icon;
            boolean over = mx >= icon && mx < icon + HELP_WIDTH && my >= y && my < y + HELP_HEIGHT;
            // No border or button surface: this is a quiet explanation glyph, not a control.
            centered(fr, "?", icon + HELP_WIDTH / 2, y, HELP_WIDTH - 2, over ? TEXT_PRIMARY : TEXT_MUTED);
            if (over) hovered = new HelpHover(span.kind, icon, y);
        }
        return hovered;
    }

    /** Only the currently drawn icon can reveal help. Keep the popup inside the detail viewport,
     * and prefer space above the setting controls; a narrow fallback stays left of action buttons. */
    private static void drawHelpTip(FontRenderer fr, DetailCard card, HelpHover icon, int left, int top, int right, int bottom) {
        String text = L10n.tr(icon.kind.key);
        int maxWidth = Math.min(218, right - left), aboveActions = bottom, actionLeft = right;
        if (card.compareTable != null) {
            aboveActions = Math.min(aboveActions, card.viewTop + card.compareTable.headerBottom - card.scrollY);
            actionLeft = Math.min(actionLeft, left + card.compareTable.actionX);
        }
        for (ValueCell cell : card.choices) {
            aboveActions = Math.min(aboveActions, card.viewTop + cell.top - card.scrollY);
            actionLeft = Math.min(actionLeft, left + cell.left);
        }
        if (maxWidth <= 2 * TIP_PAD) return;
        List<String> textLines = helpParts(fr, text, maxWidth - 2 * TIP_PAD);
        int tipHeight = textLines.size() * PITCH + 2 * TIP_PAD - 2;
        int tipX = Math.min(Math.max(left, icon.x), right - maxWidth);
        int tipY = icon.y - tipHeight - HELP_GAP;
        if (tipY < top) tipY = icon.y + HELP_HEIGHT + HELP_GAP;
        if (tipY < top || tipY + tipHeight > aboveActions) {
            // No full-width gap by the icon: use only the non-action part of the current viewport.
            maxWidth = Math.min(maxWidth, actionLeft - left - (actionLeft < right ? HELP_GAP : 0));
            if (maxWidth <= 2 * TIP_PAD) return;
            textLines = helpParts(fr, text, maxWidth - 2 * TIP_PAD);
            tipHeight = textLines.size() * PITCH + 2 * TIP_PAD - 2;
            if (tipHeight > bottom - top) return;
            tipX = left;
            tipY = Math.max(top, Math.min(icon.y + HELP_HEIGHT + HELP_GAP, bottom - tipHeight));
        }
        if (tipHeight > bottom - top || tipY < top || tipY + tipHeight > bottom) return;
        drawFrame(tipX, tipY, tipX + maxWidth, tipY + tipHeight, 0xff6a6a6a, 0xff202020);
        int y = tipY + TIP_PAD;
        for (String line : textLines) {
            drawTrimmed(fr, line, tipX + TIP_PAD, y, maxWidth - 2 * TIP_PAD, TEXT_PRIMARY);
            y += PITCH;
        }
        card.hoveredHelp = text;
    }

    /** Preserve every raw identifier character, preferring section boundaries and avoiding orphan tails. */
    private static List<String> identifierParts(FontRenderer fr, String key, int width) {
        List<String> parts = new ArrayList<>();
        while (fr.getStringWidth(key) > width && key.length() > 1) {
            int limit = Math.max(1, fr.trimStringToWidth(key, width).length());
            int split = Math.min(limit, Math.max(1, key.length() - 4));
            for (int i = split; i > limit / 2; i--) {
                if (".:_/".indexOf(key.charAt(i - 1)) >= 0) {
                    split = i;
                    break;
                }
            }
            parts.add(key.substring(0, split));
            key = key.substring(split);
        }
        parts.add(key);
        return parts;
    }

    /** One projected result and one reversible action for each import setting. */
    private static final class CompareTable {
        private static final int CELL_GAP = 6, BUTTON_PAD = 5, MIN_BUTTON_HEIGHT = 20;
        private static final int BUTTON_EDGE = 0xff686868, BUTTON_FILL = 0xff242424;
        private final int width, nameWidth, resultX, resultWidth, actionX, actionWidth;
        private final int headerTop, headerBottom;
        private final List<String> nameHeader, resultHeader;
        private final List<CompareRow> rows = new ArrayList<>();
        private int end;

        CompareTable(FontRenderer fr, int width, int y) {
            this.width = width;
            int available = Math.max(3, width - 2 * INSET - 2 * CELL_GAP);
            // A single bounded action column for the entire file, never sized by an outlier value.
            actionWidth = Math.max(1, Math.min(160, available * 48 / 100));
            int textSpace = Math.max(2, available - actionWidth);
            nameWidth = Math.max(1, textSpace * 56 / 100);
            resultWidth = Math.max(1, textSpace - nameWidth);
            resultX = INSET + nameWidth + CELL_GAP;
            actionX = width - INSET - actionWidth;
            nameHeader = wrapCell(fr, L10n.tr("gtnhclienttweaks.migration.diff.tableSetting"), nameWidth);
            resultHeader = wrapCell(fr, L10n.tr("gtnhclienttweaks.migration.compare.after"), width - INSET - resultX);
            headerTop = y;
            headerBottom = y + 2 * ROW_PAD + PITCH * Math.max(nameHeader.size(), resultHeader.size());
            end = headerBottom;
        }

        int add(FontRenderer fr, DetailEntry entry, int y) {
            CompareRow row = new CompareRow(fr, entry, y);
            rows.add(row);
            return end = row.bottom;
        }

        int headerHeight() { return headerBottom - headerTop; }

        boolean pinHeader(int scroll, int height) {
            return scroll > headerTop && end - scroll > headerHeight() && height >= headerHeight() + 16;
        }

        DetailEntry hit(int x, int y, int clip, int bottom) {
            for (CompareRow row : rows) {
                if (y < row.top) break;
                if (y < row.bottom && row.buttonHit(x, y, clip, bottom)) return row.entry;
            }
            return null;
        }

        String draw(FontRenderer fr, int x, int top, int clip, int bottom, int scroll, int mx, int my) {
            String key = "";
            for (CompareRow row : rows) {
                int y = top + row.top - scroll;
                if (y >= bottom) break;
                int rowBottom = top + row.bottom - scroll;
                if (rowBottom <= clip) continue;
                if (y >= clip) GuiScreen.drawRect(x, y, x + width, y + 1, 0x28ffffff);
                String hovered = row.draw(fr, x, top - scroll, clip, bottom, mx, my);
                if (!hovered.isEmpty()) key = hovered;
            }
            int headerY = clip > top ? top : top + headerTop - scroll;
            if (headerY < bottom && headerY + headerHeight() > top) {
                GuiScreen.drawRect(x, Math.max(top, headerY), x + width,
                    Math.min(bottom, headerY + headerHeight()), 0xff252525);
                drawLines(fr, nameHeader, x + INSET, headerY + ROW_PAD, nameWidth, top, bottom, TEXT_SUB);
                drawLines(fr, resultHeader, x + resultX, headerY + ROW_PAD, width - INSET - resultX,
                    top, bottom, TEXT_SUB);
            }
            return key;
        }

        private static List<String> wrapCell(FontRenderer fr, String text, int width) {
            List<String> parts = new ArrayList<>();
            for (String value : wrapText(fr, text, width)) {
                while (fr.getStringWidth(value) > width && value.length() > 1) {
                    int split = Math.max(1, fr.trimStringToWidth(value, width).length());
                    parts.add(value.substring(0, split));
                    value = value.substring(split);
                }
                parts.add(value);
            }
            return parts;
        }

        private static void drawLines(FontRenderer fr, List<String> parts, int x, int y, int width,
                                      int clip, int bottom, int color) {
            for (String part : parts) {
                if (y >= clip && y + 9 <= bottom) drawTrimmed(fr, part, x, y, width, color);
                y += PITCH;
            }
        }

        private final class CompareRow {
            final DetailEntry entry;
            final int top, bottom, resultSpace, textTop, textHeight, actionLeft, actionRight, actionTop, actionBottom, noteTop;
            final List<String> name, before, after, bring, cancel, notes;

            CompareRow(FontRenderer fr, DetailEntry entry, int y) {
                this.entry = entry;
                this.top = y;
                String current = entry.change.before == null
                    ? L10n.tr("gtnhclienttweaks.migration.diff.noCurrentValue") : entry.change.before;
                String old = entry.change.value;
                String bringLabel = L10n.tr(entry.bothOfficialDefaults
                    ? "gtnhclienttweaks.migration.compare.useOldDefault"
                    : "gtnhclienttweaks.migration.compare.bring", old);
                String cancelLabel = entry.change.before == null
                    ? L10n.tr("gtnhclienttweaks.migration.compare.cancelMissing")
                    : L10n.tr("gtnhclienttweaks.migration.compare.cancel", current);
                // Keep the usual columns, but let a genuinely long result use the rest of the upper row.
                boolean stacked = Math.max(fr.getStringWidth(current), fr.getStringWidth(old)) > resultWidth;
                resultSpace = stacked ? width - INSET - resultX : resultWidth;
                name = entry.rawKey.isEmpty() ? identifierParts(fr, entry.value, nameWidth)
                    : wrapCell(fr, entry.value, nameWidth);
                before = wrapCell(fr, current, resultSpace);
                after = wrapCell(fr, old, resultSpace);
                int textBlock = Math.max(blockHeight(name), Math.max(blockHeight(before), blockHeight(after)));
                actionRight = width - INSET;
                actionLeft = actionX;
                int buttonTextW = Math.max(1, actionWidth - 2 * BUTTON_PAD);
                bring = wrapCell(fr, bringLabel, buttonTextW);
                cancel = wrapCell(fr, cancelLabel, buttonTextW);
                int buttonHeight = Math.max(MIN_BUTTON_HEIGHT,
                    Math.max(blockHeight(bring), blockHeight(cancel)) + 2 * BUTTON_PAD);
                textTop = y + ROW_PAD;
                textHeight = stacked ? textBlock : Math.max(textBlock, buttonHeight);
                actionTop = stacked ? textTop + textHeight + 3 : textTop + (textHeight - buttonHeight) / 2;
                actionBottom = actionTop + buttonHeight;
                int contentBottom = Math.max(textTop + textHeight, actionBottom);
                notes = wrapCell(fr, entry.note, width - 2 * INSET);
                noteTop = contentBottom + 4;
                bottom = (notes.isEmpty() ? contentBottom : noteTop + notes.size() * PITCH) + ROW_PAD;
            }

            private int blockHeight(List<String> parts) {
                return Math.max(9, (parts.size() - 1) * PITCH + 9);
            }

            private List<String> actionText() { return entry.checked ? cancel : bring; }

            private int actionTextTop() {
                return actionTop + (actionBottom - actionTop - blockHeight(actionText())) / 2;
            }

            boolean buttonHit(int x, int y, int clip, int bottom) {
                if (x < actionLeft || x >= actionRight || y < actionTop || y >= actionBottom) return false;
                if (actionTop >= clip && actionBottom <= bottom) return true;
                // A continuation line can be used, but clipped lines and invisible padding cannot.
                int line = actionTextTop();
                for (String ignored : actionText()) {
                    if (line >= clip && line + 9 <= bottom && y >= line && y < line + 9) return true;
                    line += PITCH;
                }
                return false;
            }

            String draw(FontRenderer fr, int x, int origin, int clip, int bottom, int mx, int my) {
                int textY = origin + textTop + (textHeight - blockHeight(name)) / 2;
                List<String> result = entry.checked ? after : before;
                int resultY = origin + textTop + (textHeight - blockHeight(result)) / 2;
                int rowColor = entry.checked ? IMPORT_SELECTED_TEXT : IMPORT_RETAINED_TEXT;
                drawLines(fr, name, x + INSET, textY, nameWidth, clip, bottom, rowColor);
                drawLines(fr, result, x + resultX, resultY, resultSpace, clip, bottom, rowColor);
                String key = "";
                for (String part : name) {
                    if (!entry.rawKey.isEmpty() && textY >= clip && textY + 9 <= bottom
                            && mx >= x + INSET && mx < x + INSET + fr.getStringWidth(part)
                            && my >= textY && my < textY + 9) key = entry.rawKey;
                    textY += PITCH;
                }
                int y1 = origin + actionTop, y2 = origin + actionBottom;
                if (y1 < bottom && y2 > clip) {
                    boolean hover = buttonHit(mx - x, my - origin, clip - origin, bottom - origin);
                    int left = x + actionLeft, right = x + actionRight;
                    int visibleTop = Math.max(clip, y1), visibleBottom = Math.min(bottom, y2);
                    int edge = hover ? 0xffaaaaaa : BUTTON_EDGE;
                    GuiScreen.drawRect(left, visibleTop, right, visibleBottom, hover ? 0xff343434 : BUTTON_FILL);
                    GuiScreen.drawRect(left, visibleTop, left + 1, visibleBottom, edge);
                    GuiScreen.drawRect(right - 1, visibleTop, right, visibleBottom, edge);
                    if (y1 >= clip) GuiScreen.drawRect(left, y1, right, y1 + 1, edge);
                    if (y2 <= bottom) GuiScreen.drawRect(left, y2 - 1, right, y2, edge);
                    int lineY = origin + actionTextTop();
                    for (String part : actionText()) {
                        int textWidth = fr.getStringWidth(part);
                        int available = Math.max(1, right - left - 2 * BUTTON_PAD);
                        int textX = left + BUTTON_PAD + Math.max(0, (available - textWidth) / 2);
                        if (lineY >= clip && lineY + 9 <= bottom)
                            drawTrimmed(fr, part, textX, lineY, available, rowColor);
                        lineY += PITCH;
                    }
                }
                drawLines(fr, notes, x + INSET, origin + noteTop, width - 2 * INSET, clip, bottom, TEXT_MUTED);
                return key;
            }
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
            for (String line : fr.getStringWidth(action) <= space ? java.util.Collections.singletonList(action) : wrapText(fr, action, space)) {
                while (fr.getStringWidth(line) > space && line.length() > 1) {
                    int split = Math.max(1, fr.trimStringToWidth(line, space).length());
                    text.add(line.substring(0, split));
                    line = line.substring(split);
                }
                text.add(line);
            }
            bottom = y + text.size() * PITCH + 1;
        }

        // Include the square and its border when clipping an action or testing a click.
        private boolean visible(int y, int start, int end) {
            return y + 3 >= start && y + 14 <= end;
        }

        boolean hit(int mouseY, int start, int end, int scroll) {
            int y = start + top - scroll;
            for (int i = 0; i < text.size(); i++, y += PITCH) {
                if (mouseY >= y + 3 && mouseY < y + 14 && visible(y, start, end)) return true;
            }
            return false;
        }

        void draw(FontRenderer fr, int x, int start, int end, int scroll, boolean hover) {
            boolean chosen = entry.checked == source;
            int y = start + top - scroll;
            if (hover) GuiScreen.drawRect(x + left, Math.max(start, y), x + right,
                Math.min(end, start + bottom - scroll), CARD_HOVER);
            for (String part : text) {
                if (visible(y, start, end)) {
                    if (y == start + top - scroll) drawChoiceMark(x + left + 2, y + 4, chosen, false, hover);
                    fr.drawStringWithShadow(part, x + left + MARK + 4, y + 4,
                        chosen ? ACCENT_GREEN : hover ? TEXT_HOVER : TEXT_SECONDARY);
                }
                y += PITCH;
            }
        }
    }

    private static void drawValues(FontRenderer fr, DetailLine line, int x, int y, int width) {
        int right = x + width - INSET - line.column / 2;
        fr.drawStringWithShadow(line.after, right - fr.getStringWidth(line.after) / 2, y, line.trailingColor);
        if (line.before == null) return;
        int left = right - ARROW_WIDTH - line.column;
        fr.drawStringWithShadow(line.before, left - fr.getStringWidth(line.before) / 2, y, TEXT_SUB);
        if (!line.arrow) return;
        int middle = (left + right) / 2, cy = y + GLYPH / 2;
        GuiScreen.drawRect(middle - 4, cy, middle + 4, cy + 1, 0xffaaaaaa);
        for (int i = 0; i < 4; i++)
            GuiScreen.drawRect(middle + 1 + i, cy - 3 + i, middle + 2 + i, cy + 4 - i, 0xffaaaaaa);
    }

    static int measureDetailCard(FontRenderer fr, DetailCard card, int cardWidth) {
        if (card == null || card.isEmpty()) return 28;
        card.layout(fr, Math.max(40, cardWidth - 20));
        return Math.max(28, card.bodyHeight + 14);
    }

    // Use the same wrapped lines for measurement, painting and scrollbar hit testing.
    static void drawStaticDetailCard(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2) {
        drawStaticDetailCard(fr, card, x1, y1, x2, y2, false);
    }

    static void drawStaticDetailCard(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
                                     boolean balancedPadding) {
        if (card == null) return;
        if (x2 - x1 < 40 || y2 - y1 < 24) {
            card.clearViewport();
            return;
        }
        drawFrame(x1, y1, x2, y2, card.accentBorder != 0 ? card.accentBorder : LIST_EDGE, LIST_BG);
        // Import paths have 9px glyphs on an 11px pitch. Shift by one pixel to balance the visual
        // top and bottom padding; the viewport height and every scroll/hit calculation stay the same.
        drawViewport(fr, card, x1 + 8, y1 + (balancedPadding ? 8 : 7), x2, y2 - (balancedPadding ? 6 : 7));
    }
}
