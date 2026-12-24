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
    private static final int INSET = 7, CHECK_SIZE = 15, DISCLOSURE_DEPTH = 6, DETAIL_ICON_WIDTH = 26;
    static final int CHECK_WIDTH = 32, DISCLOSURE_GAP = 2;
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

    /** Align expanded controls along the right edge; keep a readable body even for nested rows. */
    static int disclosureStart(ItemList list, Row row) {
        if (row.children == null) return list.right;
        int desired = Math.min(100, Math.max(48, (list.right - list.left) / 4));
        int textStart = list.rowLeft(row) + (row.mark == null ? INSET : CHECK_WIDTH);
        int available = list.right - textStart - DISCLOSURE_GAP - INSET - 120;
        return list.right - Math.min(desired, Math.max(24, available));
    }

    static int bodyRight(ItemList list, Row row) {
        return row.children == null ? list.right : disclosureStart(list, row) - DISCLOSURE_GAP;
    }

    static int textRight(ItemList list, Row row) {
        boolean detailIcon = row.children == null && !list.useSidePanel && row.detailCard != null;
        return bodyRight(list, row) - (detailIcon ? DETAIL_ICON_WIDTH : INSET);
    }

    @Override
    public void click(ItemList list, int index, int x) {
        Row row = list.rows.get(index);
        if (row.mark != null && x < list.rowLeft(row) + CHECK_WIDTH) {
            // A checkbox changes the selection, never what the player is inspecting.
            row.click.run();
        } else if (row.children != null && x >= disclosureStart(list, row)) {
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
        int left = list.rowLeft(row);
        int contentX = left + INSET;
        int x = row.mark == null ? contentX : left + CHECK_WIDTH;
        int bodyEnd = bodyRight(list, row), right = textRight(list, row);
        int disclosure = disclosureStart(list, row);
        boolean bodyHover = hover && mx < bodyEnd;
        boolean disclosureHover = hover && mx >= disclosure && row.children != null;
        if (list.useSidePanel && row == list.inspectedRow) {
            int edge = row.frameBorder == WARNING_EDGE ? WARNING_EDGE : FOCUS_EDGE;
            drawFrame(left, y, bodyEnd, bottom, edge, FOCUS_BG);
        } else if (row.children != null || row.framed) {
            drawFrame(left, y, bodyEnd, bottom, row.framed ? row.frameBorder : LIST_EDGE,
                bodyHover ? 0xc0303030 : CARD_BG);
        } else {
            GuiScreen.func_73734_a(left, y, bodyEnd, bottom, bodyHover ? 0xc0303030 : CARD_BG);
        }
        int titleY = row.inactive || row.description.isEmpty() ? (y + bottom - 8) / 2 : y + 3;
        if (row.mark != null) {
            drawChoiceMark(left + (CHECK_WIDTH - CHECK_SIZE) / 2, y + (bottom - y - CHECK_SIZE) / 2 + 1,
                CHECK_SIZE, row.mark == ItemList.Mark.ALL, row.mark == ItemList.Mark.SOME, bodyHover && mx < x);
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
            drawFrame(disclosure, y, list.right, bottom,
                disclosureHover ? 0xffb8b8b8 : LIST_EDGE, disclosureHover ? 0xc0303030 : CARD_BG);
            ItemList.drawDisclosure((disclosure + list.right) / 2, (y + bottom) / 2, DISCLOSURE_DEPTH,
                expanded.contains(row.inspectKey), disclosureHover ? 0xff000000 | ACCENT_GOLD : 0xffb8b8b8);
        } else if (!list.useSidePanel && row.detailCard != null) {
            ItemList.drawDisclosure(list.right - DETAIL_ICON_WIDTH / 2, (y + bottom) / 2, DISCLOSURE_DEPTH,
                false, bodyHover && mx >= right ? 0xff000000 | ACCENT_GOLD : 0xffb8b8b8);
        }
    }
}
