package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.ui.UiChrome;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;

/** Scrollable row list, scrollbar, and detail-panel inspection state. */
final class ItemList {
    enum Mark { NONE, SOME, ALL }
    /** Fixed groups expose their children without adding a disclosure action. */
    enum Disclosure { CLOSED, OPEN, FIXED }

    /** Transient rows are rebuilt from current data; only explicit choices survive a refresh. */
    static final class TreeState {
        private final Map<String, Boolean> overrides = new HashMap<>();

        boolean isOpen(Row row) {
            if (row.children == null) return false;
            if (row.disclosure == Disclosure.FIXED) return true;
            return overrides.getOrDefault(row.inspectKey, row.disclosure == Disclosure.OPEN);
        }

        void toggle(Row row) {
            if (row.disclosable()) overrides.put(row.inspectKey, !isOpen(row));
        }

        // Selection's branches default closed; this includes nested opens hidden by a closed ancestor.
        boolean hasExpanded() { return overrides.containsValue(Boolean.TRUE); }

        void clear() { overrides.clear(); }
    }

    /** A custom row view owns its surfaces and click targets, and keeps inspection pinned until a click. */
    interface RowView {
        void click(ItemList list, int index, int x);
        void drawBackground(ItemList list, Row row, int y, int bottom, boolean hover, int mx);
        int treeAnchor(Row row, int y, int bottom);
        void draw(ItemList list, FontRenderer fr, Row row, int y, int bottom, boolean hover, int mx);
    }
    RowView rowView;

    static final class Row {
        Consumer<List<Row>> children;
        Disclosure disclosure = Disclosure.CLOSED;
        Mark mark;

        boolean disclosable() {
            return children != null && disclosure != Disclosure.FIXED;
        }

        Row mark(boolean selected, boolean partial) {
            mark = partial ? Mark.SOME : selected ? Mark.ALL : Mark.NONE;
            return this;
        }

        final String name, description;
        final int color;
        final Runnable click;
        int depth;
        private Row parent;
        private boolean hasNextSibling;
        int descColor = UiChrome.TEXT_SUB;
        String detail = "";
        int detailColor = UiChrome.TEXT_MUTED;
        String extra = "";
        int extraColor = UiChrome.ACCENT_GOLD;
        String packOrigin = "";
        String rightMeta = "";
        int rightMetaColor = UiChrome.TEXT_SECONDARY;
        boolean framed, inactive;
        private int top;
        int frameBorder = UiChrome.LIST_EDGE;
        DetailRenderer.DetailCard detailCard;
        String inspectKey = "";

        Row(String name, String description, int color, Runnable click) {
            this.name = name;
            this.description = description;
            this.color = color;
            this.click = click;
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
    private int viewport, contentHeight, lastOffset;
    private String revealKey;
    private boolean revealChild;
    private TreeState tree;
    private Runnable treeRefresh;

    void clearForInit() {
        draggingDetail = false;
        dragging = false;
        hovered = null;
        overDetail = false;
        rowView = null;
        tree = null;
        treeRefresh = null;
        savedDetailScroll = inspectedRow != null && inspectedRow.detailCard != null ? inspectedRow.detailCard.scrollY : 0;
        inspectedRow = null;
        lastOffset = capacity = contentHeight = 0;
        rows.clear();
    }

    /** Flatten only visible branches, assigning their actual relationship and ordering in one pass. */
    void bindTree(List<Row> roots, TreeState state, boolean sortInactive, Runnable refresh) {
        List<Row> rootRows = new ArrayList<>(roots);
        rows.clear();
        tree = state;
        treeRefresh = refresh;
        appendTree(rootRows, null, sortInactive);
    }

    private void appendTree(List<Row> siblings, Row parent, boolean sortInactive) {
        if (sortInactive) siblings.sort(Comparator.comparing(row -> row.inactive));
        for (int i = 0; i < siblings.size(); i++) {
            Row row = siblings.get(i);
            row.parent = parent;
            row.depth = parent == null ? 0 : parent.depth + 1;
            row.hasNextSibling = i + 1 < siblings.size();
            rows.add(row);
            if (!isExpanded(row)) continue;
            List<Row> children = new ArrayList<>();
            row.children.accept(children);
            appendTree(children, row, sortInactive);
        }
    }

    boolean isExpanded(Row row) { return tree != null && tree.isOpen(row); }

    private Row findRow(String key) {
        if (key == null || key.isEmpty()) return null;
        for (Row row : rows) if (key.equals(row.inspectKey)) return row;
        return null;
    }

    void toggleBranch(int index) {
        Row row = rows.get(index);
        if (tree == null || !row.disclosable()) return;
        boolean closing = isExpanded(row);
        tree.toggle(row);
        if (closing) {
            // A pinned selection detail must not refer to a now-hidden descendant.
            if (rowView != null) {
                Row focus = findRow(inspectedKey);
                for (Row parent = focus == null ? null : focus.parent; parent != null; parent = parent.parent) {
                    if (parent == row) {
                        inspect(row);
                        break;
                    }
                }
            }
        } else reveal(row, true);
        treeRefresh.run();
    }

    void collapseAll() {
        if (tree == null || !tree.hasExpanded()) return;
        Row focus = findRow(inspectedKey);
        if (focus != null) {
            while (focus.parent != null) focus = focus.parent;
            if (!focus.inspectKey.equals(inspectedKey)) inspect(focus);
            reveal(focus, false);
        }
        tree.clear();
        offset = 0;
        treeRefresh.run();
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
        revealKey = null;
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
        // The visible index may have moved during a rebuild; find the actual branch by stable key.
        Row reveal = findRow(revealKey);
        if (reveal != null) {
            int index = rows.indexOf(reveal), end = index + 1;
            if (revealChild && end < rows.size() && rows.get(end).parent == reveal) end++;
            offset = Math.max(Math.min(offset, index), firstVisible(end));
        }
        revealKey = null;
        scroll(offset);
    }

    int listRight() { return right; }

    static final int TREE_NODE_INSET = 7;

    int rowLeft(Row row) { return left + 16 * row.depth; }

    private void drawBranches(Row row, int y, int bottom, boolean hasVisibleChildren) {
        boolean selection = rowView != null;
        int start = Math.max(listY, y - 2);
        int middle = selection ? rowView.treeAnchor(row, y, bottom) : (y + bottom) / 2;
        int color = selection ? UiChrome.TREE_GUIDE : UiChrome.TREE_LINE;
        int node = rowLeft(row) + TREE_NODE_INSET;
        for (Row branch = row; branch.parent != null; branch = branch.parent) {
            int x = rowLeft(branch.parent) + TREE_NODE_INSET;
            if (branch == row)
                GuiScreen.func_73734_a(x, middle, selection ? node + 1 : rowLeft(row), middle + 1, color);
            if (branch.hasNextSibling || branch == row)
                GuiScreen.func_73734_a(x, start, x + 1, branch.hasNextSibling ? bottom : middle, color);
        }
        if (selection) {
            if (hasVisibleChildren) GuiScreen.func_73734_a(node, middle, node + 1, bottom, color);
            // An anchor for each top-level category; child elbows are already their own markers.
            if (row.depth == 0) GuiScreen.func_73734_a(node - 1, middle - 1, node + 2, middle + 2, color);
        }
    }

    // Render disclosure triangles independently of the active resource pack's glyph coverage.
    static void drawDisclosure(int x, int y, boolean open, int color) {
        drawDisclosure(x, y, 4, open, color);
    }

    static void drawDisclosure(int x, int y, int depth, boolean open, int color) {
        for (int i = 0; i < depth; i++) {
            int span = depth - 1 - i, step = i - depth / 2;
            if (open) GuiScreen.func_73734_a(x - span, y + step, x + span + 1, y + step + 1, color);
            else GuiScreen.func_73734_a(x + step, y - span, x + step + 1, y + span + 1, color);
        }
    }

    private int height(Row row) {
        if (row.inactive) return 17;
        return rowView != null && row.description.isEmpty() ? UiChrome.CHOICE_HEIGHT : rowH;
    }

    private int top(int index) { return index == rows.size() ? contentHeight : rows.get(index).top; }

    int rowY(int index) { return listY + top(index) - top(offset); }

    private int firstVisible(int end) {
        int start = end;
        while (start > 0 && top(end) - top(start - 1) <= viewport) start--;
        return start;
    }

    private void reveal(Row row, boolean child) {
        revealKey = row.inspectKey;
        revealChild = child;
    }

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

    boolean handleRowClick(int x, int y, int button) {
        if (button != 0) return false;
        if ((useSidePanel || fullDetail) && inspectedRow != null && x >= detailLeft && x < detailRight
                && y >= detailTop && y < detailBottom) {
            inspectedRow.detailCard.click(x, y);
            return true;
        }
        if (fullDetail) return false;
        int index = rowAt(x, y);
        if (index < 0) return false;
        Row r = rows.get(index);
        if (rowView != null) {
            rowView.click(this, index, x);
            return true;
        }
        if (r.detailCard != null && !r.detailCard.isEmpty()) inspect(r);
        if (r.disclosable() && tree != null) toggleBranch(index);
        else if (r.click != null) r.click.run();
        return true;
    }

    Row draw(FontRenderer fr, int mx, int my, boolean canBrowse, boolean reviewPage) {
        if (fullDetail) {
            drawPanel(fr, mx, my);
            return null;
        }
        int end = listRight();
        int hoveredIndex = canBrowse ? rowAt(mx, my) : -1;
        Row hoveredRow = hoveredIndex < 0 ? null : rows.get(hoveredIndex);
        overDetail = mx >= detailLeft && mx < detailRight && my >= detailTop && my < detailBottom;
        if (!draggingDetail && rowView == null && hoveredRow != null
                && hoveredRow.detailCard != null && !hoveredRow.detailCard.isEmpty()) {
            if (inspectedRow != hoveredRow) hoveredRow.detailCard.scrollY = 0;
            inspectedRow = hoveredRow;
            inspectedKey = hoveredRow.inspectKey;
        }
        if (rowView != null) GuiScreen.func_73734_a(left, listY, right, listY + viewport, UiChrome.TREE_PANEL_BG);
        else if (!rows.isEmpty() && !rows.get(0).framed)
            UiChrome.drawFrame(left, listY, right, listY + viewport, UiChrome.LIST_EDGE, UiChrome.LIST_BG);
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            int idx = i + offset;
            Row row = rows.get(idx);
            int y = rowY(idx);
            int startX = rowLeft(row);
            int cardBottom = rowY(idx + 1) - (row.framed ? 5 : 2);
            boolean overRow = (row == hoveredRow);
            boolean hover = overRow && (row.click != null || tree != null && row.disclosable());
            if (rowView != null) {
                rowView.drawBackground(this, row, y, cardBottom, overRow, mx);
                drawBranches(row, y, cardBottom, idx + 1 < rows.size() && rows.get(idx + 1).depth > row.depth);
                rowView.draw(this, fr, row, y, cardBottom, overRow, mx);
                continue;
            }
            drawBranches(row, y, cardBottom, false);
            if (useSidePanel && row == inspectedRow) {
                int edge = row.frameBorder == UiChrome.WARNING_EDGE ? UiChrome.WARNING_EDGE : UiChrome.FOCUS_EDGE;
                UiChrome.drawFrame(startX, y, end, cardBottom, edge, UiChrome.FOCUS_BG);
            } else if (row.framed) {
                UiChrome.drawFrame(startX, y, end, cardBottom, row.frameBorder, hover ? 0xcc222222 : UiChrome.LIST_BG);
            } else if (hover) {
                GuiScreen.func_73734_a(startX, y, end, cardBottom, UiChrome.CARD_HOVER);
            }
            int padX = row.framed || reviewPage ? 10 : 8;
            boolean multiLine = !row.detail.isEmpty() || !row.extra.isEmpty();
            int pitch = row.framed ? 12 : 11;
            int ty = y + 4;
            if (!multiLine) {
                if (row.description.isEmpty()) ty = (y + cardBottom - 8) / 2;
                else if (row.framed) ty = rowH >= 42 ? y + 7 : Math.max(y + 4, y + (rowH - 26) / 2);
                else ty = y + (rowH - 20) / 2;
            }
            if (row.mark != null) {
                UiChrome.drawChoiceMark(startX + padX, ty, row.mark == Mark.ALL, row.mark == Mark.SOME, hover);
                startX += 16;
            }
            int tw = end - startX - padX - (row.disclosable() ? 24 : 10);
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
            UiChrome.drawTrimmed(fr, description, startX + padX, ty + pitch, tw, row.descColor);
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

            if (row.disclosable())
                drawDisclosure(end - 12, (y + cardBottom) / 2, isExpanded(row), hover ? 0xffffffff : 0xffb8b8b8);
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
            L10n.tr("gtnhclienttweaks.migration.detail.emptyHint"), mx, my, rowView != null);
    }

    void drawNarrowTooltip(FontRenderer fr, Row row, int mx, int my, int screenW, int screenH) {
        Row eligible = (row != null && row.detailCard != null && !row.detailCard.isEmpty()) ? row : null;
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
