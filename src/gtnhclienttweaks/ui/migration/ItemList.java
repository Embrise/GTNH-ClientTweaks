package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.ui.UiChrome;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;

/** Scrollable row list, tree connectors, scrollbar, and detail-panel inspection state. */
final class ItemList {
    enum Mark { NONE, SOME, ALL }
    SelectionView selection;

    static final class Row {
        Runnable children;
        Mark mark;

        void mark(boolean selected, boolean partial) {
            mark = partial ? Mark.SOME : selected ? Mark.ALL : Mark.NONE;
        }

        final String name, description, action;
        final int color;
        final Runnable click, more;
        int depth;
        int descColor = UiChrome.TEXT_SUB;
        String detail = "";
        int detailColor = UiChrome.TEXT_MUTED;
        String extra = "";
        int extraColor = UiChrome.ACCENT_GOLD;
        String packOrigin = "";
        String rightMeta = "";
        int rightMetaColor = 0xaaaaaa;
        boolean framed, compact;
        private int top;
        int frameBorder = 0xff3e3e3e;
        DetailRenderer.DetailCard detailCard;
        boolean sideOnlyDetail, editSettings;
        String inspectKey = "";

        Row(String name, String description, int color,
                Runnable click, String action, Runnable more) {
            this.name = name;
            this.description = description;
            this.color = color;
            this.click = click;
            this.action = action == null ? "" : action;
            this.more = more;
        }
    }

    final List<Row> rows = new ArrayList<>();
    Row hovered, inspectedRow;
    long hoverStart;
    String inspectedKey = "";
    boolean fullDetail;
    private int savedDetailScroll;
    boolean overDetail, draggingDetail, dragging, useSidePanel;
    int left, right, listY, rowH, capacity, offset;
    int detailLeft, detailRight, detailTop, detailBottom;
    private int viewport, contentHeight, lastOffset, revealIndex = -1;

    void clearForInit() {
        draggingDetail = false;
        dragging = false;
        hovered = null;
        overDetail = false;
        selection = null;
        savedDetailScroll = inspectedRow != null && inspectedRow.detailCard != null ? inspectedRow.detailCard.scrollY : 0;
        inspectedRow = null;
        lastOffset = capacity = contentHeight = 0;
        rows.clear();
    }

    void inspect(Row row) {
        inspectedKey = row.inspectKey;
        inspectedRow = row;
    }

    void restoreInspection(String key, int scroll) {
        inspectedKey = key;
        savedDetailScroll = scroll;
    }

    void clearInspected() {
        inspectedRow = null;
        inspectedKey = "";
        fullDetail = false;
    }

    void setBounds(int left, int right, int listY, int rowH, boolean useSidePanel,
                   int detailLeft, int detailRight, int detailTop, int detailBottom) {
        this.left = left;
        this.right = right;
        this.listY = listY;
        this.rowH = rowH;
        this.useSidePanel = useSidePanel;
        if (useSidePanel) fullDetail = false;
        this.detailLeft = fullDetail ? left : detailLeft;
        this.detailRight = fullDetail ? right : detailRight;
        this.detailTop = detailTop;
        this.detailBottom = detailBottom;
    }

    void finishInit(int listEnd) {
        detailBottom = listEnd;
        if (useSidePanel || fullDetail) {
            if (!inspectedKey.isEmpty()) {
                for (Row r : rows) {
                    if (r.detailCard != null && !r.detailCard.isEmpty() && inspectedKey.equals(r.inspectKey)) {
                        inspectedRow = r;
                        r.detailCard.scrollY = savedDetailScroll;
                        break;
                    }
                }
            }
            if (selection != null && selection.group != null && inspectedKey.equals(selection.group.inspectKey)) {
                inspect(selection.group);
                inspectedRow.detailCard.scrollY = savedDetailScroll;
            }
            if (inspectedRow == null && selection != null) {
                for (Row row : rows) {
                    if (row.editSettings) {
                        inspect(row);
                        break;
                    }
                }
            }
            if (inspectedRow == null) {
                for (Row r : rows) {
                    if (r.detailCard != null && !r.detailCard.isEmpty()) {
                        inspectedRow = r;
                        inspectedKey = r.inspectKey;
                        break;
                    }
                }
            }
        }
        viewport = Math.max(rowH, listEnd - listY);
        contentHeight = 0;
        for (Row row : rows) {
            row.top = contentHeight;
            contentHeight += height(row);
        }
        lastOffset = firstVisible(rows.size());
        // Expansion inserts children during this rebuild. Use their actual heights.
        if (revealIndex >= 0) {
            offset = Math.max(offset, firstVisible(Math.min(rows.size(), revealIndex + 2)));
            revealIndex = -1;
        }
        scroll(offset);
    }

    int listRight() { return right; }

    int rowLeft(Row row) { return left + 16 * row.depth; }

    // Render disclosure triangles independently of the active resource pack's glyph coverage.
    private static void drawDisclosure(int x, int y, boolean open, int color) {
        for (int i = 0; i < 4; i++) {
            int span = 3 - i;
            if (open) GuiScreen.func_73734_a(x - span, y - 2 + i, x + span + 1, y - 1 + i, color);
            else GuiScreen.func_73734_a(x + 1 - i, y - span, x + 2 - i, y + span + 1, color);
        }
    }

    private int height(Row row) { return row.compact ? 17 : rowH; }

    private int top(int index) { return index == rows.size() ? contentHeight : rows.get(index).top; }

    int rowY(int index) { return listY + top(index) - top(offset); }

    private int firstVisible(int end) {
        int start = end;
        while (start > 0 && top(end) - top(start - 1) <= viewport) start--;
        return start;
    }

    void reveal(int index) { revealIndex = index; }

    void scroll(int position) {
        offset = Math.max(0, Math.min(lastOffset, position));
        int end = offset;
        while (end < rows.size() && top(end + 1) - top(offset) <= viewport) end++;
        capacity = end - offset;
    }

    void scrollKey(int code) {
        if (fullDetail) {
            if (code == 200 || code == 201) inspectedRow.detailCard.scroll(1);
            if (code == 208 || code == 209) inspectedRow.detailCard.scroll(-1);
            return;
        }
        if (lastOffset == 0) return;
        if (code == 200) scroll(offset - 1);
        else if (code == 208) scroll(offset + 1);
        else if (code == 201) scroll(firstVisible(offset));
        else if (code == 209) scroll(offset + capacity);
    }

    void wheel(int delta, boolean canBrowse) {
        if (!canBrowse || delta == 0) return;
        if (fullDetail || (useSidePanel && overDetail)) {
            if (inspectedRow != null) inspectedRow.detailCard.scroll(delta);
            return;
        }
        if (!useSidePanel && hovered != null && System.nanoTime() - hoverStart >= 300000000L
                && hovered.detailCard.scroll(delta)) return;
        if (lastOffset > 0) scroll(offset - Integer.signum(delta));
    }

    private int listBottomGap() { return !rows.isEmpty() && rows.get(0).framed ? 5 : 2; }
    private int track() { return viewport - listBottomGap(); }
    private int thumb() { return Math.max(12, (int) ((long) track() * viewport / contentHeight)); }

    private void drag(int y) {
        int span = Math.max(1, track() - thumb());
        int target = Math.round((y - listY - thumb() / 2.0f) * top(lastOffset) / span);
        int lo = 0, hi = lastOffset;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (top(mid) < target) lo = mid + 1;
            else hi = mid;
        }
        if (lo > 0 && target - top(lo - 1) < top(lo) - target) lo--;
        scroll(lo);
    }

    boolean mouseDrag(int y, int button) {
        if (draggingDetail && button == 0 && inspectedRow != null) {
            inspectedRow.detailCard.drag(y);
            return true;
        }
        if (dragging && button == 0) {
            drag(y);
            return true;
        }
        return false;
    }

    void mouseReleased() {
        draggingDetail = false;
        dragging = false;
    }

    boolean handleScrollbarClick(int x, int y, int button, boolean canBrowse) {
        if (canBrowse && button == 0 && (useSidePanel || fullDetail) && inspectedRow != null
                && x >= detailRight - 10 && x < detailRight && y >= detailTop + 22 && y < detailBottom
                && inspectedRow.detailCard.maxScroll > 0) {
            draggingDetail = true;
            inspectedRow.detailCard.drag(y);
            return true;
        }
        if (fullDetail) return false;
        // Scrollbar, wheel and hover are read-only even while the source list is growing.
        if (canBrowse && button == 0 && lastOffset > 0 && track() > 8
                && x >= right + 2 && x <= right + 12
                && y >= listY && y < listY + track()) {
            dragging = true;
            drag(y);
            return true;
        }
        return false;
    }

    private int rowAt(int x, int y) {
        if (rows.isEmpty() || x < left || x >= listRight() || y < listY) return -1;
        for (int i = offset; i < offset + capacity; i++) {
            Row row = rows.get(i);
            int bottom = rowY(i + 1);
            if (y < bottom) return x >= rowLeft(row) && y < bottom - (row.framed ? 5 : 2) ? i : -1;
        }
        return -1;
    }

    boolean handleRowClick(FontRenderer fr, int x, int y, int button) {
        if (button != 0) return false;
        if ((useSidePanel || fullDetail) && inspectedRow != null && x >= detailLeft && x < detailRight
                && y >= detailTop && y < detailBottom) {
            inspectedRow.detailCard.click(x, y);
            return true;
        }
        if (fullDetail) return false;
        if (selection != null && selection.headerAt(x, y)) {
            selection.click(selection.group, x);
            return true;
        }
        int index = rowAt(x, y);
        if (index < 0) return false;
        Row r = rows.get(index);
        if (selection != null) {
            selection.click(r, x);
            return true;
        }
        boolean titleClick = overDisclosure(fr, r, x);
        if (r.detailCard != null && !r.detailCard.isEmpty()) {
            inspectedRow = r;
            inspectedKey = r.inspectKey;
        }
        if (titleClick) r.more.run();
        else if (r.click != null) r.click.run();
        return true;
    }

    private boolean overDisclosure(FontRenderer fr, Row row, int x) {
        if (row.more == null) return false;
        if (row.click == row.more) return true;
        // Match the actual prefix and text inset, including partial and empty checkboxes.
        int end = row.name.indexOf("] ");
        String prefix = end >= 0 && row.name.startsWith("[") ? row.name.substring(0, end + 2) : "";
        return x >= rowLeft(row) + 8 + fr.func_78256_a(prefix);
    }

    boolean hasMoreAtLevel(int index, int level) {
        for (int j = index + 1; j < rows.size(); j++) {
            int d = rows.get(j).depth;
            if (d <= level) return false;
            if (d == level + 1) return true;
        }
        return false;
    }

    Row draw(FontRenderer fr, int mx, int my, boolean canBrowse, boolean reviewPage, boolean scanningDisks) {
        if (fullDetail) {
            drawPanel(fr, mx, my);
            return null;
        }
        int end = listRight();
        int hoveredIndex = canBrowse ? rowAt(mx, my) : -1;
        Row hoveredRow = hoveredIndex < 0 ? null : rows.get(hoveredIndex);
        overDetail = mx >= detailLeft && mx < detailRight && my >= detailTop && my < detailBottom;
        if (selection != null) selection.drawHeader(fr, mx, my);
        if (!draggingDetail && selection == null && hoveredRow != null
                && hoveredRow.detailCard != null && !hoveredRow.detailCard.isEmpty()) {
            if (inspectedRow != hoveredRow) hoveredRow.detailCard.scrollY = 0;
            inspectedRow = hoveredRow;
            inspectedKey = hoveredRow.inspectKey;
        }
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            int idx = i + offset;
            Row row = rows.get(idx);
            int y = rowY(idx);
            int startX = rowLeft(row);
            int cardBottom = rowY(idx + 1) - (row.framed ? 5 : 2);
            if (selection != null) {
                selection.drawRow(fr, row, y, cardBottom, useSidePanel && row == inspectedRow, row == hoveredRow, mx);
                continue;
            }
            if (row.depth > 0) {
                int lineTop = i == 0 ? y : y - 2;
                int midY = y + (cardBottom - y) / 2;
                for (int level = 0; level < row.depth; level++) {
                    int lx = left + level * 16 + 7;
                    boolean more = hasMoreAtLevel(idx, level);
                    if (level < row.depth - 1) {
                        if (more) GuiScreen.func_73734_a(lx, lineTop, lx + 1, cardBottom, 0xff808080);
                    } else {
                        int lineBottom = more ? cardBottom : midY + 1;
                        GuiScreen.func_73734_a(lx, lineTop, lx + 1, lineBottom, 0xff808080);
                    }
                }
                GuiScreen.func_73734_a(startX - 9, midY, startX, midY + 1, 0xff808080);
            }
            boolean overRow = (row == hoveredRow);
            boolean hover = overRow && row.click != null;
            boolean disabled = row.click == null && row.more == null && !row.action.isEmpty();
            boolean isInspected = useSidePanel && row == inspectedRow;
            boolean isActive = useSidePanel ? (isInspected || (hover && row.detailCard == null)) : hover;
            boolean warnFrame = row.framed && row.frameBorder == 0xffb8862b;
            boolean bluePreview = useSidePanel || scanningDisks;
            if (row.framed) {
                int borderColor = isActive
                    ? (warnFrame ? 0xffe0a840 : bluePreview ? 0xff6fa8c8 : 0xff909090)
                    : row.frameBorder;
                int fillColor = isActive
                    ? (bluePreview ? 0xcc1a2530 : 0xcc222222)
                    : 0x84000000;
                UiChrome.drawFrame(startX, y, end, cardBottom, borderColor, fillColor);
            } else {
                if (isActive) {
                    GuiScreen.func_73734_a(startX, y, end, cardBottom, useSidePanel ? 0xff6fa8c8 : 0xff808080);
                }
                int inset = isActive ? 1 : 0;
                int fillColor = disabled || (row.compact && !isActive) ? 0x44000000
                    : isActive ? (useSidePanel ? 0xcc1a2530 : 0xcc222222)
                    : UiChrome.CARD_BG;
                GuiScreen.func_73734_a(startX + inset, y + inset, end - inset, cardBottom - inset, fillColor);
            }

            if (row.compact) {
                int textY = y + (cardBottom - y - 8) / 2;
                int space = end - startX - 16;
                int reason = Math.min(fr.func_78256_a(row.description), Math.max(0, space - 10
                    - Math.min(fr.func_78256_a(row.name), space / 2)));
                int title = Math.max(0, space - reason - 10);
                UiChrome.drawTrimmed(fr, UiChrome.ellipsis(fr, row.name, title), startX + 8, textY, title, row.color);
                UiChrome.drawTrimmed(fr, UiChrome.ellipsis(fr, row.description, reason),
                    end - 8 - reason, textY, reason, isActive ? row.descColor : 0x747474);
                continue;
            }
            String action = row.action;
            int aw = action.isEmpty() ? 10 : Math.max(22, fr.func_78256_a(action) + 14);
            int padX = row.framed || reviewPage ? 10 : 8;
            int tw = end - startX - (row.framed ? 20 : 10 + aw);
            boolean multiLine = !row.detail.isEmpty() || !row.extra.isEmpty();
            int pitch = row.framed ? 12 : 11;
            int ty;
            if (row.framed) {
                if (multiLine) {
                    ty = (!row.extra.isEmpty() || !row.detail.isEmpty()) ? y + 4
                        : rowH >= 42 ? y + 7 : y + 5;
                } else {
                    ty = rowH >= 42 ? y + 7 : Math.max(y + 4, y + (rowH - 5 - 21) / 2);
                }
            } else {
                ty = multiLine ? y + 4 : y + (rowH - 20) / 2;
            }
            int titleWidth = tw;
            if (!row.rightMeta.isEmpty()) {
                int metaW = fr.func_78256_a(row.rightMeta);
                if (tw - metaW - 10 >= Math.min(120, fr.func_78256_a(row.name))) {
                    titleWidth -= metaW + 10;
                    UiChrome.drawTrimmed(fr, row.rightMeta, end - padX - metaW, ty, metaW, row.rightMetaColor);
                }
            }
            String description = row.description;
            if (!row.packOrigin.isEmpty()) {
                UiChrome.drawPackTitle(fr, row.name, row.packOrigin, startX + padX, ty, titleWidth);
                description = UiChrome.shortenPath(fr, description, tw);
            } else {
                String shownName = row.framed ? UiChrome.shortenFileName(fr, row.name, titleWidth) : row.name;
                UiChrome.drawTrimmed(fr, shownName, startX + padX, ty, titleWidth, row.color);
            }
            UiChrome.drawTrimmed(fr, description, startX + padX, ty + pitch, tw,
                disabled ? UiChrome.TEXT_MUTED : row.descColor);
            if (multiLine) {
                int nextY = ty + pitch * 2;
                if (!row.detail.isEmpty()) {
                    UiChrome.drawTrimmed(fr, row.detail, startX + padX, nextY, tw, row.detailColor);
                    nextY += pitch;
                }
                if (!row.extra.isEmpty()) {
                    String shownExtra = row.framed ? UiChrome.ellipsis(fr, row.extra, tw) : row.extra;
                    UiChrome.drawTrimmed(fr, shownExtra, startX + padX, nextY, tw, row.extraColor);
                }
            }

            if (!action.isEmpty()) {
                boolean expandHover = hover && overDisclosure(fr, row, mx);
                int actionColor = disabled ? UiChrome.TEXT_MUTED
                    : "\u25bc".equals(row.action) ? (expandHover ? 0xffffff : UiChrome.ACCENT_GOLD)
                    : (expandHover ? UiChrome.ACCENT_GOLD : 0xb8b8b8);
                if ("\u25bc".equals(row.action) || "\u25c0".equals(row.action)) {
                    drawDisclosure(end - 13, (y + cardBottom) / 2, "\u25bc".equals(row.action), 0xff000000 | actionColor);
                    continue;
                }
                int actionW = fr.func_78256_a(action);
                UiChrome.drawTrimmed(fr, action, end - actionW - 9,
                    y + (cardBottom - y - 8) / 2, aw - 6, actionColor);
            }
        }

        if (useSidePanel) drawPanel(fr, mx, my);

        if (lastOffset > 0 && track() > 8) {
            int sx = right + 4;
            int sh = track();
            int th = thumb();
            int tyBar = listY + (int) ((long) top(offset) * (sh - th) / top(lastOffset));
            boolean barHover = canBrowse && mx >= right + 2 && mx <= right + 12
                && my >= listY && my < listY + sh;
            GuiScreen.func_73734_a(sx, listY, sx + 6, listY + sh, 0x66000000);
            int thumbColor = dragging ? 0xffffffff : barHover ? 0xffd8d8d8 : 0xff9a9a9a;
            GuiScreen.func_73734_a(sx + 1, tyBar, sx + 5, tyBar + th, thumbColor);
        }
        return hoveredRow;
    }

    private void drawPanel(FontRenderer fr, int mx, int my) {
        DetailRenderer.drawDetailPanel(fr, inspectedRow == null ? null : inspectedRow.detailCard,
            detailLeft, detailTop, detailRight, detailBottom,
            L10n.tr("gtnhclienttweaks.migration.detail.title"),
            L10n.tr("gtnhclienttweaks.migration.detail.emptyHint"), mx, my);
    }

    void drawNarrowTooltip(FontRenderer fr, Row row, int mx, int my, int screenW, int screenH) {
        Row eligible = (row != null && !row.sideOnlyDetail && !row.editSettings
            && row.detailCard != null && !row.detailCard.isEmpty()) ? row : null;
        if (eligible != hovered) {
            hovered = eligible;
            if (hovered != null) hovered.detailCard.scrollY = 0;
            hoverStart = System.nanoTime();
        }
        if (hovered == null || System.nanoTime() - hoverStart < 300000000L) return;
        DetailRenderer.drawDetailTooltip(fr, hovered.detailCard, mx, my, screenW, screenH);
    }

    String rangeText() {
        return !fullDetail && lastOffset > 0 ? (offset + 1) + "-" + (offset + capacity) + " / " + rows.size() : "";
    }
}
