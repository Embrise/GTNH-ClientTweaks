package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Keep the whole selection visible. Only disclosure keys, never old rows, survive a refresh. */
final class SelectionView implements ItemList.RowView {
    private static final int END_INSET = 7, CHECK_SIZE = 15, DISCLOSURE_DEPTH = 5;
    static final int TITLE_INSET = ItemList.TREE_NODE_INSET + 8;
    static final int CHECK_WIDTH = 26, DISCLOSURE_WIDTH = 24;
    private final Set<String> expanded = new HashSet<>();
    private final Runnable refresh;
    private String resumeKey;
    private int resumeOffset, resumeScroll;

    SelectionView(Runnable refresh) {
        this.refresh = refresh;
    }

    void reset() {
        expanded.clear();
        resumeKey = null;
    }

    boolean hasExpanded() { return !expanded.isEmpty(); }

    void collapseAll(ItemList list) {
        if (expanded.isEmpty()) return;
        Row root = null;
        int rootIndex = -1;
        for (Row row : list.rows) {
            if (row.depth == 0) { root = row; rootIndex++; }
            if (row.inspectKey.equals(list.inspectedKey)) {
                if (row.depth > 0 && root != null) list.inspect(root);
                list.reveal(rootIndex);
                break;
            }
        }
        // Reset both visible and remembered nested branches, without touching a selection.
        expanded.clear();
        list.offset = 0;
        refresh.run();
    }

    void remember(ItemList list) {
        Row row = list.inspectedRow;
        resumeKey = list.inspectedKey;
        resumeOffset = list.offset;
        resumeScroll = row == null || row.detailCard == null ? 0 : row.detailCard.scrollY;
    }

    void bind(ItemList list, List<Row> roots) {
        list.rowView = this;
        append(list.rows, roots, 0);
        if (resumeKey != null) {
            list.restoreInspection(resumeKey, resumeScroll);
            list.offset = resumeOffset;
            resumeKey = null;
        }
    }

    private void append(List<Row> visible, List<Row> siblings, int depth) {
        // Stable within each branch, including notices added after the migration groups.
        siblings.sort(java.util.Comparator.comparing(row -> row.inactive));
        for (Row row : siblings) {
            row.depth = depth;
            visible.add(row);
            if (row.children == null || !expanded.contains(row.inspectKey)) continue;
            List<Row> children = new ArrayList<>();
            row.children.accept(children);
            append(visible, children, depth + 1);
        }
    }

    /** Keep both action positions aligned across nesting levels; names never share their click targets. */
    static int disclosureStart(ItemList list) { return list.right - DISCLOSURE_WIDTH; }

    static int checkboxStart(ItemList list) { return disclosureStart(list) - CHECK_WIDTH; }

    static int bodyRight(ItemList list, Row row) {
        if (row.mark != null) return checkboxStart(list);
        return row.children != null ? disclosureStart(list) : list.right;
    }

    static int textRight(ItemList list, Row row) { return bodyRight(list, row) - END_INSET; }

    @Override
    public void click(ItemList list, int index, int x) {
        Row row = list.rows.get(index);
        if (row.mark != null && x >= checkboxStart(list) && x < disclosureStart(list)) {
            // A checkbox changes the selection, never what the player is inspecting.
            row.click.run();
        } else if (row.children != null && x >= disclosureStart(list)) {
            if (expanded.remove(row.inspectKey)) {
                for (int i = index + 1; i < list.rows.size(); i++) {
                    Row child = list.rows.get(i);
                    if (child.depth <= row.depth) break;
                    // Keep descendant disclosure state, but don't inspect a hidden row.
                    if (child.inspectKey.equals(list.inspectedKey)) list.inspect(row);
                }
            } else {
                expanded.add(row.inspectKey);
                list.reveal(index);
            }
            refresh.run();
        } else if (x < bodyRight(list, row) && row.detailCard != null && !row.detailCard.isEmpty()) {
            list.inspect(row);
            list.fullDetail = !list.useSidePanel;
        }
    }

    @Override
    public void draw(ItemList list, FontRenderer fr, Row row, int y, int bottom, boolean hover, int mx) {
        int left = list.rowLeft(row), x = left + TITLE_INSET;
        int bodyEnd = bodyRight(list, row), right = textRight(list, row);
        int check = checkboxStart(list), disclosure = disclosureStart(list);
        boolean bodyHover = hover && mx < bodyEnd;
        boolean checkHover = hover && row.mark != null && mx >= check && mx < disclosure;
        boolean disclosureHover = hover && row.children != null && mx >= disclosure;
        // One continuous row surface; only the icon responds to action hover.
        int background = list.useSidePanel && row == list.inspectedRow ? FOCUS_BG
            : bodyHover ? 0xc0303030 : CARD_BG;
        GuiScreen.func_73734_a(left, y, list.right, bottom, background);
        int middle = (y + bottom) / 2, nodeX = left + ItemList.TREE_NODE_INSET;
        // Continue the incoming tree connector to a small, consistent leading node marker.
        if (row.depth > 0)
            GuiScreen.func_73734_a(left, middle, nodeX, middle + 1, TREE_LINE);
        if (row.children != null && expanded.contains(row.inspectKey))
            GuiScreen.func_73734_a(nodeX, middle, nodeX + 1, bottom, TREE_LINE);
        GuiScreen.func_73734_a(nodeX, middle - 4, nodeX + 2, middle + 4, TREE_LINE);
        int titleY = row.inactive || row.description.isEmpty() ? (y + bottom - 8) / 2 : y + 3;
        if (row.mark != null) {
            drawChoiceMark(check + (CHECK_WIDTH - CHECK_SIZE) / 2, y + (bottom - y - CHECK_SIZE) / 2 + 1,
                CHECK_SIZE, row.mark == ItemList.Mark.ALL, row.mark == ItemList.Mark.SOME, checkHover);
        }
        int space = Math.max(0, right - x);
        String count = row.rightMeta.isEmpty() ? "" : " (" + row.rightMeta + ")";
        if (row.inactive) {
            int limit = space - Math.min(fr.func_78256_a(row.name), space / 2) - 8;
            String shown = ellipsis(fr, row.description, Math.max(0, limit));
            int width = fr.func_78256_a(shown);
            drawTrimmed(fr, shown, right - width, titleY, width, TEXT_MUTED);
            space = Math.max(0, space - width - 8);
        }
        int color = row.mark == ItemList.Mark.ALL ? ACCENT_GREEN
            : row.mark == ItemList.Mark.SOME ? ACCENT_GOLD : row.color;
        if (bodyHover && mx >= x && color == TEXT_PRIMARY)
            color = TEXT_HOVER;
        String name = shortenFileName(fr, row.name, space - fr.func_78256_a(count));
        fr.func_78261_a(name, x, titleY, color);
        if (!count.isEmpty()) fr.func_78261_a(count, x + fr.func_78256_a(name), titleY, row.rightMetaColor);
        if (!row.inactive && !row.description.isEmpty()) {
            drawTrimmed(fr, ellipsis(fr, row.description, right - x), x, y + 15, right - x, row.descColor);
        }
        if (row.children != null) {
            ItemList.drawDisclosure((disclosure + list.right) / 2, (y + bottom) / 2, DISCLOSURE_DEPTH,
                expanded.contains(row.inspectKey), disclosureHover ? 0xff000000 | ACCENT_GOLD : 0xffb8b8b8);
        }
    }
}
