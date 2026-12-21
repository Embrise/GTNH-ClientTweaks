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
    private static final int CHECK_WIDTH = 24;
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

    boolean canCollapse() { return !expanded.isEmpty(); }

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
        for (Row row : siblings) {
            row.depth = depth;
            visible.add(row);
            if (row.children == null || !expanded.contains(row.inspectKey)) continue;
            List<Row> children = new ArrayList<>();
            row.children.accept(children);
            append(visible, children, depth + 1);
        }
    }

    void collapseAll(ItemList list) {
        expanded.clear();
        list.clearInspected();
        list.offset = 0;
        refresh.run();
    }

    @Override
    public void click(ItemList list, int index, int x) {
        Row row = list.rows.get(index);
        list.inspect(row);
        if (row.mark != null && x < list.rowLeft(row) + CHECK_WIDTH) {
            row.click.run();
        } else if (row.children != null) {
            if (expanded.remove(row.inspectKey)) {
                for (int i = index + 1; i < list.rows.size(); i++) {
                    Row child = list.rows.get(i);
                    if (child.depth <= row.depth) break;
                    expanded.remove(child.inspectKey);
                }
            } else {
                expanded.add(row.inspectKey);
                list.reveal(index);
            }
            refresh.run();
        } else if (row.detailCard != null) {
            list.fullDetail = !list.useSidePanel;
        }
    }

    @Override
    public void draw(ItemList list, FontRenderer fr, Row row, int y, int bottom, boolean hover, int mx) {
        int left = list.rowLeft(row);
        boolean active = list.useSidePanel && row == list.inspectedRow;
        int fill = active ? 0xd0364148 : hover ? CARD_HOVER : row.compact ? 0x50000000
            : row.depth == 0 ? 0xb0252525 : CARD_BG;
        GuiScreen.func_73734_a(left, y, list.right, bottom, fill);
        if (active) GuiScreen.func_73734_a(left, y, left + 2, bottom, 0xffabc5d4);

        // Reserve the same marker and disclosure columns even for read-only rows.
        int x = left + CHECK_WIDTH;
        int right = list.right - 22;
        int titleY = row.compact || row.description.isEmpty() ? (y + bottom - 8) / 2 : y + 3;
        if (row.mark != null)
            drawChoiceMark(left + 7, titleY, row.mark == ItemList.Mark.ALL, row.mark == ItemList.Mark.SOME, hover && mx < x);
        int space = Math.max(0, right - x);
        String meta = row.compact ? row.description : row.rightMeta;
        if (!meta.isEmpty()) {
            int limit = row.compact ? space - Math.min(fr.func_78256_a(row.name), space / 2) - 8 : space - 32;
            String shown = ellipsis(fr, meta, Math.max(0, limit));
            int width = fr.func_78256_a(shown);
            drawTrimmed(fr, shown, right - width, titleY, width, row.compact ? TEXT_MUTED : TEXT_SUB);
            space = Math.max(0, space - width - 8);
        }
        int color = row.mark != null ? TEXT_PRIMARY : row.color;
        drawTrimmed(fr, shortenFileName(fr, row.name, space), x, titleY, space, color);
        if (!row.compact && !row.description.isEmpty()) {
            int descColor = row.descColor == TEXT_SUB ? 0xaaaaaa : row.descColor;
            drawTrimmed(fr, ellipsis(fr, row.description, right - x), x, y + 14, right - x, descColor);
        }
        if (row.children != null || !list.useSidePanel && row.detailCard != null)
            ItemList.drawDisclosure(list.right - 12, (y + bottom) / 2,
                row.children != null && expanded.contains(row.inspectKey), hover ? 0xffffffff : 0xffb8b8b8);
    }
}
