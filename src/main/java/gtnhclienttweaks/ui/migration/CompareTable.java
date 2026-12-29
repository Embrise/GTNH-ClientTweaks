package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import static gtnhclienttweaks.ui.shared.UiChrome.*;
import static gtnhclienttweaks.ui.migration.DetailRenderer.*;

/** One projected result and one reversible action for each import setting. */
final class CompareTable {
    private static final int CELL_GAP = 6, BUTTON_PAD = 5, MIN_BUTTON_HEIGHT = 20;
    private static final int BUTTON_EDGE = 0xff686868, BUTTON_FILL = 0xff242424;
    private final int width, nameWidth, resultX, resultWidth, actionWidth;
    final int actionX;
    private final int headerTop;
    final int headerBottom;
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

    private int rowAt(int y) {
        return RowLookup.at(rows.size(), i -> rows.get(i).bottom, y);
    }

    DetailEntry hit(int x, int y, int clip, int bottom) {
        int index = rowAt(y);
        if (index == rows.size()) return null;
        CompareRow row = rows.get(index);
        return y >= row.top && row.buttonHit(x, y, clip, bottom) ? row.entry : null;
    }

    String draw(FontRenderer fr, int x, int top, int clip, int bottom, int scroll, int mx, int my) {
        String key = "";
        for (int i = rowAt(clip - top + scroll); i < rows.size(); i++) {
            CompareRow row = rows.get(i);
            int y = top + row.top - scroll;
            if (y >= bottom) break;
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
