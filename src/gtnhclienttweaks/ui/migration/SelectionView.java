package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.FontRenderer;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Keep the whole selection visible. Only disclosure keys, never old rows, survive a refresh. */
final class SelectionView {
    private static final int CHECK_WIDTH = 24;
    private final Set<String> expanded = new HashSet<>();
    private final ItemList list;
    private final Runnable refresh;
    private String resumeKey;
    private int resumeOffset, resumeScroll;

    SelectionView(ItemList list, Runnable refresh) {
        this.list = list;
        this.refresh = refresh;
    }

    void reset() {
        expanded.clear();
        resumeKey = null;
    }

    boolean canCollapse() { return !expanded.isEmpty(); }

    void remember() {
        Row row = list.inspectedRow;
        resumeKey = list.inspectedKey;
        resumeOffset = list.offset;
        resumeScroll = row == null || row.detailCard == null ? 0 : row.detailCard.scrollY;
    }

    void bind() {
        list.selection = this;
        if (canCollapse()) {
            List<Row> visible = new ArrayList<>();
            append(visible, 0, 0);
            list.rows.clear();
            list.rows.addAll(visible);
        }
        if (resumeKey != null) {
            list.restoreInspection(resumeKey, resumeScroll);
            list.offset = resumeOffset;
            resumeKey = null;
        }
    }

    // Child builders append siblings to the same scratch list. Freeze each level's
    // end before descending so newly appended rows are visited exactly once.
    private void append(List<Row> visible, int start, int depth) {
        int end = list.rows.size();
        for (int i = start; i < end; i++) {
            Row row = list.rows.get(i);
            row.depth = depth;
            visible.add(row);
            if (row.children == null || !expanded.contains(row.inspectKey)) continue;
            int first = list.rows.size();
            row.children.run();
            append(visible, first, depth + 1);
        }
    }

    void collapseAll() {
        expanded.clear();
        list.clearInspected();
        list.offset = 0;
        refresh.run();
    }

    void click(int index, int x) {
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

    void drawLabel(FontRenderer fr, Row row, int y, int end, boolean hover, int mx) {
        int left = list.rowLeft(row);
        int titleY = row.description.isEmpty() ? (y + end - 8) / 2 : y + 3;
        int x = left + (row.mark == null ? 8 : CHECK_WIDTH);
        boolean partial = row.mark == ItemList.Mark.SOME;
        if (row.mark != null) drawChoiceMark(left + 7, titleY, row.mark == ItemList.Mark.ALL, partial, hover && mx < x);
        boolean branch = row.children != null;
        boolean more = branch || !list.useSidePanel && row.detailCard != null;
        int right = list.right - (more ? 22 : 8);
        String count = row.rightMeta.isEmpty() ? "" : " (" + row.rightMeta + ")";
        int space = Math.max(0, right - x - fr.func_78256_a(count));
        String title = shortenFileName(fr, row.name, space);
        drawTrimmed(fr, title, x, titleY, space, partial ? TEXT_PRIMARY : row.color);
        if (!count.isEmpty())
            fr.func_78261_a(count, x + fr.func_78256_a(title), titleY, partial ? ACCENT_GOLD : row.color);
        if (!row.description.isEmpty())
            drawTrimmed(fr, ellipsis(fr, row.description, right - x), x, y + 14, right - x, row.descColor);
        if (more) ItemList.drawDisclosure(list.right - 12, (y + end) / 2,
            branch && expanded.contains(row.inspectKey), hover ? 0xffffffff : 0xffb8b8b8);
    }

}
