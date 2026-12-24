package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Keep the whole selection visible. Only disclosure keys, never old rows, survive a refresh. */
final class SelectionView implements ItemList.RowView {
    private static final int END_INSET = 7, CHECK_SIZE = 11;
    static final int TITLE_INSET = ItemList.TREE_NODE_INSET;
    static final int CHECK_WIDTH = 22, DISCLOSURE_WIDTH = 20;
    private final ItemList.TreeState tree = new ItemList.TreeState();
    private final Runnable refresh;
    private String resumeKey;
    private int resumeOffset, resumeScroll;

    SelectionView(Runnable refresh) {
        this.refresh = refresh;
    }

    void reset() {
        tree.clear();
        resumeKey = null;
    }

    boolean hasExpanded() { return tree.hasExpanded(); }

    void collapseAll(ItemList list) { list.collapseAll(); }

    void remember(ItemList list) {
        Row row = list.inspectedRow;
        resumeKey = list.inspectedKey;
        resumeOffset = list.offset;
        resumeScroll = row == null || row.detailCard == null ? 0 : row.detailCard.scrollY;
    }

    void bind(ItemList list, List<Row> roots) {
        list.rowView = this;
        list.bindTree(roots, tree, true, refresh);
        if (resumeKey != null) {
            list.restoreInspection(resumeKey, resumeScroll);
            list.offset = resumeOffset;
            resumeKey = null;
        }
    }

    /** Keep both action positions aligned across nesting levels; names never share their click targets. */
    static int disclosureStart(ItemList list) { return list.right - DISCLOSURE_WIDTH; }

    static int checkboxStart(ItemList list) { return disclosureStart(list) - CHECK_WIDTH; }

    static int bodyRight(ItemList list, Row row) {
        if (row.mark != null) return checkboxStart(list);
        return row.disclosable() ? disclosureStart(list) : list.right;
    }

    static int textRight(ItemList list, Row row) { return bodyRight(list, row) - END_INSET; }

    @Override
    public void click(ItemList list, int index, int x) {
        Row row = list.rows.get(index);
        if (row.mark != null && x >= checkboxStart(list) && x < disclosureStart(list)) {
            // A checkbox changes the selection, never what the player is inspecting.
            row.click.run();
        } else if (row.disclosable() && x >= disclosureStart(list)) {
            list.toggleBranch(index);
        } else if (x < bodyRight(list, row) && row.detailCard != null && !row.detailCard.isEmpty()) {
            list.inspect(row);
            list.fullDetail = !list.useSidePanel;
        }
    }

    private static int titleY(Row row, int y, int bottom) {
        return row.inactive || row.description.isEmpty() ? (y + bottom - 8) / 2 : y + 3;
    }

    @Override
    public void draw(ItemList list, FontRenderer fr, Row row, int y, int bottom, boolean hover, int mx) {
        int x = list.rowLeft(row) + TITLE_INSET, right = textRight(list, row);
        int check = checkboxStart(list), disclosure = disclosureStart(list);
        boolean checkHover = hover && row.mark != null && mx >= check && mx < disclosure;
        boolean disclosureHover = hover && row.disclosable() && mx >= disclosure;
        int titleY = titleY(row, y, bottom), middle = (y + bottom) / 2;
        if (row.mark != null) {
            drawChoiceMark(check + (CHECK_WIDTH - CHECK_SIZE) / 2, middle - CHECK_SIZE / 2 + 1,
                row.mark == ItemList.Mark.ALL, row.mark == ItemList.Mark.SOME, checkHover);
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
        if (hover && mx >= x && mx < bodyRight(list, row) && color == TEXT_PRIMARY) color = TEXT_HOVER;
        String name = shortenFileName(fr, row.name, space - fr.func_78256_a(count));
        fr.func_78261_a(name, x, titleY, color);
        if (!count.isEmpty()) fr.func_78261_a(count, x + fr.func_78256_a(name), titleY, row.rightMetaColor);
        if (!row.inactive && !row.description.isEmpty()) {
            drawTrimmed(fr, ellipsis(fr, row.description, right - x), x, y + 15, right - x, row.descColor);
        }
        if (row.disclosable()) {
            ItemList.drawDisclosure((disclosure + list.right) / 2, middle, list.isExpanded(row),
                disclosureHover ? 0xff000000 | ACCENT_GOLD : 0xffb8b8b8);
        }
    }
}
