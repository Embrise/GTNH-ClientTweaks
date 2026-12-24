package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Keep the whole selection visible. Only disclosure keys, never old rows, survive a refresh. */
final class SelectionView implements ItemList.RowView {
    private static final int END_INSET = 6, CHECK_SIZE = 12, CONTROL_COLOR = 0x9ea5aa;
    static final int TITLE_INSET = ItemList.TREE_NODE_INSET + 6;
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
    public int treeAnchor(Row row, int y, int bottom) {
        return titleY(row, y, bottom) + 4;
    }

    @Override
    public void drawBackground(ItemList list, Row row, int y, int bottom, boolean hover, int mx) {
        if (list.useSidePanel && row == list.inspectedRow) {
            GuiScreen.func_73734_a(list.left, y, list.right, bottom, TREE_FOCUS_BG);
            GuiScreen.func_73734_a(list.left, y + 2, list.left + 1, bottom - 2, 0xff86adc1);
        } else if (hover && mx < bodyRight(list, row) && row.detailCard != null && !row.detailCard.isEmpty()) {
            GuiScreen.func_73734_a(list.left, y, list.right, bottom, CARD_HOVER);
        }
    }

    /** A thin pixel chevron matches the scale and neutral weight of the neighboring checkbox. */
    private static void drawChevron(int x, int y, boolean open, int color) {
        int argb = 0xff000000 | color;
        for (int i = 0; i <= 4; i++) {
            if (open) {
                GuiScreen.func_73734_a(x - 4 + i, y - 2 + i, x - 3 + i, y - 1 + i, argb);
                GuiScreen.func_73734_a(x + 4 - i, y - 2 + i, x + 5 - i, y - 1 + i, argb);
            } else {
                GuiScreen.func_73734_a(x - 2 + i, y - 4 + i, x - 1 + i, y - 3 + i, argb);
                GuiScreen.func_73734_a(x - 2 + i, y + 4 - i, x - 1 + i, y + 5 - i, argb);
            }
        }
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
                CHECK_SIZE, row.mark == ItemList.Mark.ALL, row.mark == ItemList.Mark.SOME, checkHover,
                CONTROL_COLOR, row.mark == ItemList.Mark.SOME ? TREE_PARTIAL : TREE_CHECKED);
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
        // Selection belongs to the check mark and counts, never the entire title.
        int color = row.mark != null ? TEXT_PRIMARY : row.color;
        if (color == ACCENT_GREEN || color == ACCENT_GOLD && row.descColor == ACCENT_GOLD) color = TEXT_PRIMARY;
        int countColor = row.descColor == ACCENT_GOLD && row.rightMetaColor == ACCENT_GOLD
            ? TREE_PARTIAL : TEXT_SECONDARY;
        String name = shortenFileName(fr, row.name, space - fr.func_78256_a(count));
        fr.func_78261_a(name, x, titleY, color);
        if (!count.isEmpty()) fr.func_78261_a(count, x + fr.func_78256_a(name), titleY, countColor);
        if (!row.inactive && !row.description.isEmpty()) {
            int descColor = row.descColor == ACCENT_GOLD ? TREE_PARTIAL : row.descColor;
            drawTrimmed(fr, ellipsis(fr, row.description, right - x), x, titleY + 11, right - x, descColor);
        }
        if (row.disclosable()) {
            drawChevron((disclosure + list.right) / 2, middle, list.isExpanded(row),
                disclosureHover ? TEXT_PRIMARY : CONTROL_COLOR);
        }
    }
}
