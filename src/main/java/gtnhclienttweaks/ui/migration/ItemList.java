package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.ui.shared.UiChrome;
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
    enum Interaction { DEFAULT, ENTRY, REVIEW, INSTANCE }
    Interaction interaction = Interaction.DEFAULT;
    private static final int DETAIL_CONTROL_WIDTH = 60;
    // Match the actual source-card text metrics. The five-pixel gap is outside the visible card.
    private static final int INSTANCE_PADDING = 6, INSTANCE_LINE = 12, INSTANCE_GLYPH = 9, INSTANCE_GAP = 5;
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
        int height(ItemList list, FontRenderer font, Row row);
        void click(ItemList list, int index, int x, int button);
        void draw(ItemList list, FontRenderer fr, Row row, int y, int bottom, boolean hover, int mx);
    }
    RowView rowView;

    static final class SourceLine {
        final String left, right;
        final int leftColor, rightColor;
        SourceLine(String left, int leftColor, String right, int rightColor) {
            this.left = left;
            this.leftColor = leftColor;
            this.right = right;
            this.rightColor = rightColor;
        }
    }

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
        final List<SourceLine> instanceLines = new ArrayList<>();

        Row(String name, String description, int color, Runnable click) {
            this.name = name;
            this.description = description;
            this.color = color;
            this.click = click;
        }
    }

    final List<Row> rows = new ArrayList<>();
    Row inspectedRow;
    String inspectedKey = "";
    boolean fullDetail;
    private int savedDetailScroll;
    boolean draggingDetail, dragging, useSidePanel;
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
        interaction = Interaction.DEFAULT;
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
        if (sortInactive) siblings.sort(Comparator.comparing((Row row) -> row.inactive)
            // Top-level groups already have a semantic order, with mod information after data groups.
            // No-data rows sink at every depth; nested available branches additionally come before leaves.
            .thenComparing(row -> parent != null && !row.disclosable()));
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
            if (rowView != null || interaction == Interaction.REVIEW) {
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
        if (!row.inspectKey.equals(inspectedKey) && row.detailCard != null) row.detailCard.scrollY = 0;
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

    void finishInit(int listEnd, FontRenderer font) {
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
        viewport = Math.max(0, listEnd - listY);
        contentHeight = 0;
        for (Row row : rows) {
            row.top = contentHeight;
            contentHeight += height(row, font);
        }
        if (interaction == Interaction.INSTANCE) {
            // Instance cards may be taller than the entire list. Only this page stores
            // scroll positions in pixels, keeping every part of a long path reachable.
            lastOffset = Math.max(0, contentHeight - viewport);
            revealKey = null;
            scroll(offset);
            return;
        }
        lastOffset = Math.min(Math.max(0, rows.size() - 1), firstVisible(rows.size()));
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

    private void drawBranches(Row row, int y, int bottom) {
        int start = Math.max(listY, y - 2), middle = (y + bottom) / 2;
        for (Row branch = row; branch.parent != null; branch = branch.parent) {
            int x = rowLeft(branch.parent) + TREE_NODE_INSET;
            if (branch == row)
                GuiScreen.drawRect(x, middle, rowLeft(row), middle + 1, UiChrome.TREE_LINE);
            if (branch.hasNextSibling || branch == row)
                GuiScreen.drawRect(x, start, x + 1, branch.hasNextSibling ? bottom : middle, UiChrome.TREE_LINE);
        }
    }

    // Render disclosure triangles independently of the active resource pack's glyph coverage.
    static void drawDisclosure(int x, int y, boolean open, int color) {
        drawDisclosure(x, y, 4, open, color);
    }

    static void drawDisclosure(int x, int y, int depth, boolean open, int color) {
        for (int i = 0; i < depth; i++) {
            int span = depth - 1 - i, step = i - depth / 2;
            if (open) GuiScreen.drawRect(x - span, y + step, x + span + 1, y + step + 1, color);
            else GuiScreen.drawRect(x + step, y - span, x + step + 1, y + span + 1, color);
        }
    }

    private int height(Row row, FontRenderer font) {
        if (interaction == Interaction.INSTANCE && !row.instanceLines.isEmpty())
            return 2 * INSTANCE_PADDING + INSTANCE_GLYPH + INSTANCE_GAP
                + INSTANCE_LINE * (row.instanceLines.size() - 1);
        if (row.inactive) return 17;
        return rowView == null ? rowH : rowView.height(this, font, row);
    }

    private int top(int index) { return index == rows.size() ? contentHeight : rows.get(index).top; }

    int rowY(int index) { return listY + top(index) - (interaction == Interaction.INSTANCE ? offset : top(offset)); }

    private int rowAtPixel(int pixel) {
        return RowLookup.at(rows.size(), i -> top(i + 1), pixel);
    }

    int firstVisibleIndex() {
        return interaction == Interaction.INSTANCE ? rowAtPixel(offset) : offset;
    }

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
        int first = firstVisibleIndex(), end = first;
        if (interaction == Interaction.INSTANCE) {
            while (end < rows.size() && top(end) < offset + viewport && viewport > 0) end++;
        } else {
            while (end < rows.size() && top(end + 1) - top(offset) <= viewport) end++;
        }
        capacity = end - first;
    }

    void scrollKey(int code) {
        if (fullDetail) {
            if (inspectedRow == null || inspectedRow.detailCard == null) return;
            if (code == 200 || code == 201) inspectedRow.detailCard.scroll(1);
            if (code == 208 || code == 209) inspectedRow.detailCard.scroll(-1);
            return;
        }
        if (lastOffset == 0) return;
        if (interaction == Interaction.INSTANCE) {
            int pageStep = Math.max(12, viewport - 12);
            if (code == 200) scroll(offset - 12);
            else if (code == 208) scroll(offset + 12);
            else if (code == 201) scroll(offset - pageStep);
            else if (code == 209) scroll(offset + pageStep);
            return;
        }
        if (code == 200) scroll(offset - 1);
        else if (code == 208) scroll(offset + 1);
        else if (code == 201) scroll(firstVisible(offset));
        else if (code == 209) scroll(offset + capacity);
    }

    void wheel(int delta, int x, int y, boolean canBrowse) {
        if (!canBrowse || delta == 0) return;
        if ((fullDetail || useSidePanel) && x >= detailLeft && x < detailRight
                && y >= detailTop && y < detailBottom) {
            if (inspectedRow != null) inspectedRow.detailCard.scroll(delta);
            return;
        }
        if (!fullDetail && x >= left && x <= right + 12 && y >= listY
                && y < listY + viewport && lastOffset > 0)
            scroll(offset - Integer.signum(delta) * (interaction == Interaction.INSTANCE ? 12 : 1));
    }

    private int listBottomGap() { return !rows.isEmpty() && rows.get(0).framed ? 5 : 2; }
    private int track() { return viewport - listBottomGap(); }
    private int thumb() { return Math.max(12, (int) ((long) track() * viewport / contentHeight)); }

    private void drag(int y) {
        int span = Math.max(1, track() - thumb());
        if (interaction == Interaction.INSTANCE) {
            scroll(Math.round((y - listY - thumb() / 2.0f) * lastOffset / span));
            return;
        }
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
        if (rows.isEmpty() || x < left || x >= listRight() || y < listY || y >= listY + viewport) return -1;
        int first = firstVisibleIndex();
        int pixel = y - listY + (interaction == Interaction.INSTANCE ? offset : top(offset));
        int index = rowAtPixel(pixel);
        if (index < first || index >= first + capacity || index >= rows.size()) return -1;
        Row row = rows.get(index);
        int bottom = top(index + 1) - (row.framed ? 5 : 2);
        return x >= rowLeft(row) && pixel < bottom ? index : -1;
    }

    private boolean hasDetail(Row row) {
        return row.detailCard != null && !row.detailCard.isEmpty();
    }

    private void openDetail(Row row) {
        inspect(row);
        if (!useSidePanel) fullDetail = true;
    }

    private int textY(Row row, int y, int bottom) {
        if (!row.detail.isEmpty() || !row.extra.isEmpty()) return y + 4;
        if (row.description.isEmpty()) return (y + bottom - 8) / 2;
        if (row.framed) return rowH >= 42 ? y + 7 : Math.max(y + 4, y + (rowH - 26) / 2);
        return y + (rowH - 20) / 2;
    }

    private int entryControlLeft() { return right - DETAIL_CONTROL_WIDTH + 2; }

    boolean handleRowClick(int x, int y, int button) {
        return handleRowClick(x, y, button, true);
    }

    boolean handleRowClick(int x, int y, int button, boolean allowActions) {
        if (button != 0 && button != 1) return false;
        if ((useSidePanel || fullDetail) && inspectedRow != null && x >= detailLeft && x < detailRight
                && y >= detailTop && y < detailBottom) {
            if (button != 0) return false;
            if (allowActions) inspectedRow.detailCard.click(x, y);
            return true;
        }
        if (fullDetail) return false;
        int index = rowAt(x, y);
        if (index < 0) return false;
        Row r = rows.get(index);
        if (rowView != null) {
            if (!allowActions) return false;
            rowView.click(this, index, x, button);
            return true;
        }
        int top = rowY(index), bottom = rowY(index + 1) - (r.framed ? 5 : 2);
        if (interaction == Interaction.INSTANCE) {
            if (button != 0 || !allowActions || r.click == null) return false;
            r.click.run();
            return true;
        }
        if (interaction == Interaction.ENTRY) {
            int cy = (top + bottom) / 2;
            boolean control = x >= entryControlLeft() && x < right - 4 && y >= cy - 7 && y < cy + 7;
            if (hasDetail(r) && (button == 1 || control || r.click == null)) {
                openDetail(r);
                return true;
            }
            if (button == 0 && allowActions && r.click != null) {
                if (hasDetail(r)) inspect(r);
                r.click.run();
                return true;
            }
            return false;
        }
        if (interaction == Interaction.REVIEW) {
            if (button != 0) return false;
            int mx = rowLeft(r) + 10, my = textY(r, top, bottom);
            if (r.mark != null && x >= mx && x < mx + 11 && y >= my - 1 && y < my + 10) {
                if (allowActions && r.click != null) r.click.run();
                return true;
            }
            if (tree != null && r.disclosable() && x >= right - 24) {
                toggleBranch(index);
                return true;
            }
            if (hasDetail(r)) {
                openDetail(r);
                return true;
            }
            return false;
        }
        if (button != 0 || !allowActions) return false;
        if (hasDetail(r)) inspect(r);
        if (r.disclosable() && tree != null) toggleBranch(index);
        else if (r.click != null) r.click.run();
        return true;
    }

    Row draw(FontRenderer fr, int mx, int my, boolean canBrowse, boolean reviewPage) {
        if (interaction == Interaction.INSTANCE) return drawInstances(fr, mx, my, canBrowse);
        if (fullDetail) {
            drawPanel(fr, mx, my);
            return null;
        }
        int end = listRight();
        int hoveredIndex = canBrowse ? rowAt(mx, my) : -1;
        Row hoveredRow = hoveredIndex < 0 ? null : rows.get(hoveredIndex);
        if (viewport > 0 && rowView == null && !rows.isEmpty() && !rows.get(0).framed)
            UiChrome.drawFrame(left, listY, right, listY + viewport, UiChrome.LIST_EDGE, UiChrome.LIST_BG);
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            int idx = i + offset;
            Row row = rows.get(idx);
            int y = rowY(idx);
            int startX = rowLeft(row);
            int cardBottom = rowY(idx + 1) - (row.framed ? 5 : 2);
            boolean overRow = (row == hoveredRow);
            boolean hover = overRow && (row.click != null || hasDetail(row) || tree != null && row.disclosable());
            drawBranches(row, y, cardBottom);
            if (useSidePanel && row == inspectedRow) {
                int edge = row.frameBorder == UiChrome.WARNING_EDGE ? UiChrome.WARNING_EDGE : UiChrome.FOCUS_EDGE;
                UiChrome.drawFrame(startX, y, end, cardBottom, edge, UiChrome.FOCUS_BG);
            } else if (row.framed) {
                UiChrome.drawFrame(startX, y, end, cardBottom, row.frameBorder, hover ? 0xcc222222 : UiChrome.LIST_BG);
            } else if (rowView != null) {
                GuiScreen.drawRect(startX, y, end, cardBottom, overRow ? 0xc0303030 : UiChrome.CARD_BG);
            } else if (hover) {
                GuiScreen.drawRect(startX, y, end, cardBottom, UiChrome.CARD_HOVER);
            }
            if (rowView != null) {
                rowView.draw(this, fr, row, y, cardBottom, overRow, mx);
                continue;
            }
            int padX = row.framed || reviewPage || interaction == Interaction.REVIEW ? 10 : 8;
            boolean multiLine = !row.detail.isEmpty() || !row.extra.isEmpty();
            int pitch = row.framed ? 12 : 11;
            int ty = textY(row, y, cardBottom);
            if (row.mark != null) {
                UiChrome.drawChoiceMark(startX + padX, ty, row.mark == Mark.ALL, row.mark == Mark.SOME, hover);
                startX += 16;
            }
            boolean entryControl = interaction == Interaction.ENTRY && hasDetail(row);
            int controls = entryControl ? DETAIL_CONTROL_WIDTH : row.disclosable() ? 24 : 10;
            int tw = end - startX - padX - controls;
            int titleWidth = tw;
            if (!row.rightMeta.isEmpty()) {
                int metaW = fr.getStringWidth(row.rightMeta);
                if (tw - metaW - 10 >= Math.min(120, fr.getStringWidth(row.name))) {
                    titleWidth -= metaW + 10;
                    UiChrome.drawTrimmed(fr, row.rightMeta, end - controls - metaW, ty, metaW, row.rightMetaColor);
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
            if (ty + pitch + 9 <= cardBottom)
                UiChrome.drawTrimmed(fr, description, startX + padX, ty + pitch, tw, row.descColor);
            if (multiLine) {
                int nextY = ty + pitch * 2;
                if (!row.detail.isEmpty() && nextY + 9 <= cardBottom) {
                    UiChrome.drawTrimmed(fr, row.detail, startX + padX, nextY, tw, row.detailColor);
                    nextY += pitch;
                }
                if (!row.extra.isEmpty() && nextY + 9 <= cardBottom) {
                    String shownExtra = row.framed ? UiChrome.ellipsis(fr, row.extra, tw) : row.extra;
                    UiChrome.drawTrimmed(fr, shownExtra, startX + padX, nextY, tw, row.extraColor);
                }
            }

            if (entryControl) {
                int cy = (y + cardBottom) / 2;
                int cx = entryControlLeft(), cr = end - 4;
                boolean controlHover = mx >= cx && mx < cr && my >= cy - 7 && my < cy + 7;
                UiChrome.drawFrame(cx, cy - 7, cr, cy + 7,
                    controlHover ? UiChrome.FOCUS_EDGE : UiChrome.LIST_EDGE, UiChrome.LIST_BG);
                String label = L10n.tr("gtnhclienttweaks.migration.btn.detail");
                int labelWidth = fr.getStringWidth(label);
                UiChrome.drawTrimmed(fr, label, cx + Math.max(3, (cr - cx - labelWidth) / 2),
                    cy - 4, cr - cx - 6, controlHover ? UiChrome.TEXT_HOVER : UiChrome.TEXT_SECONDARY);
            } else if (row.disclosable())
                drawDisclosure(end - 12, (y + cardBottom) / 2, isExpanded(row), hover ? 0xffffffff : 0xffb8b8b8);
        }

        if (useSidePanel) drawPanel(fr, mx, my);

        drawScrollbar(mx, my, canBrowse);
        return hoveredRow;
    }

    private void drawScrollbar(int mx, int my, boolean canBrowse) {
        if (lastOffset > 0 && track() > 8) {
            int sx = right + 4;
            int sh = track();
            int th = thumb();
            int pos = interaction == Interaction.INSTANCE ? offset : top(offset);
            int limit = interaction == Interaction.INSTANCE ? lastOffset : top(lastOffset);
            int tyBar = listY + (int) ((long) pos * (sh - th) / Math.max(1, limit));
            boolean barHover = canBrowse && mx >= right + 2 && mx <= right + 12
                && my >= listY && my < listY + sh;
            GuiScreen.drawRect(sx, listY, sx + 6, listY + sh, 0x66000000);
            int thumbColor = dragging ? 0xffffffff : barHover ? 0xffd8d8d8 : 0xff9a9a9a;
            GuiScreen.drawRect(sx + 1, tyBar, sx + 5, tyBar + th, thumbColor);
        }
    }

    private Row drawInstances(FontRenderer fr, int mx, int my, boolean canBrowse) {
        int first = firstVisibleIndex(), hovered = canBrowse ? rowAt(mx, my) : -1;
        int viewportBottom = listY + viewport;
        for (int i = first; i < first + capacity; i++) {
            Row row = rows.get(i);
            int y = rowY(i), bottom = rowY(i + 1) - INSTANCE_GAP;
            int clippedTop = Math.max(listY, y), clippedBottom = Math.min(viewportBottom, bottom);
            if (clippedTop >= clippedBottom) continue;
            int bg = i == hovered && row.click != null ? 0xcc222222 : UiChrome.LIST_BG;
            GuiScreen.drawRect(left, clippedTop, right, clippedBottom, bg);
            GuiScreen.drawRect(left, clippedTop, left + 1, clippedBottom, row.frameBorder);
            GuiScreen.drawRect(right - 1, clippedTop, right, clippedBottom, row.frameBorder);
            if (y >= listY) GuiScreen.drawRect(left, y, right, y + 1, row.frameBorder);
            if (bottom <= viewportBottom) GuiScreen.drawRect(left, bottom - 1, right, bottom, row.frameBorder);
            for (int j = 0; j < row.instanceLines.size(); j++) {
                int ty = y + INSTANCE_PADDING + INSTANCE_LINE * j;
                if (ty < listY || ty + INSTANCE_GLYPH > viewportBottom) continue;
                SourceLine line = row.instanceLines.get(j);
                if (!line.left.isEmpty()) fr.drawStringWithShadow(line.left, left + 10, ty, line.leftColor);
                if (!line.right.isEmpty()) fr.drawStringWithShadow(line.right,
                    right - 10 - fr.getStringWidth(line.right), ty, line.rightColor);
            }
        }
        drawScrollbar(mx, my, canBrowse);
        return hovered < 0 ? null : rows.get(hovered);
    }

    private void drawPanel(FontRenderer fr, int mx, int my) {
        DetailRenderer.drawDetailPanel(fr, inspectedRow == null ? null : inspectedRow.detailCard,
            detailLeft, detailTop, detailRight, detailBottom,
            L10n.tr("gtnhclienttweaks.migration.detail.title"),
            L10n.tr("gtnhclienttweaks.migration.detail.emptyHint"), mx, my);
    }

    String rangeText() {
        int first = firstVisibleIndex();
        return !fullDetail && lastOffset > 0 && capacity > 0 ? (first + 1) + "-" + (first + capacity) + " / " + rows.size() : "";
    }
}
