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

    void drawRow(FontRenderer fr, Row row, int y, int end, boolean active, boolean hover, int mx) {
        int left = list.rowLeft(row);
        int fill = active ? 0xd8274558 : hover ? 0xb3263743 : row.compact ? 0x48000000
            : row.depth == 0 ? 0xb31c2e3b : CARD_BG;
        GuiScreen.func_73734_a(left, y, list.right, end, fill);
        if (active) GuiScreen.func_73734_a(left, y, left + 2, end, 0xff91d5f8);
        if (row.compact) {
            int room = list.right - left - 20;
            int reason = Math.min(fr.func_78256_a(row.description), room / 2);
            drawTrimmed(fr, shortenFileName(fr, row.name, room - reason - 8), left + 8,
                y + 3, room - reason - 8, TEXT_MUTED);
            drawTrimmed(fr, ellipsis(fr, row.description, reason), list.right - reason - 8, y + 3, reason, TEXT_MUTED);
            return;
        }
        int titleY = row.description.isEmpty() ? (y + end - 8) / 2 : y + 3;
        int x = left + (row.mark == null ? 8 : CHECK_WIDTH);
        if (row.mark != null) drawCheck(left + 7, titleY - 1, row.mark, hover && mx < x);
        boolean branch = row.children != null;
        boolean more = branch || !list.useSidePanel && row.detailCard != null;
        int right = list.right - (more ? 22 : 8);
        int limit = right;
        if (!row.rightMeta.isEmpty()) {
            limit -= fr.func_78256_a(row.rightMeta);
            fr.func_78261_a(row.rightMeta, limit, titleY, row.color);
            limit -= 8;
        }
        int color = row.color == ACCENT_GREEN ? TEXT_PRIMARY : row.color;
        drawTrimmed(fr, shortenFileName(fr, row.name, limit - x), x, titleY, limit - x, color);
        if (!row.description.isEmpty())
            drawTrimmed(fr, ellipsis(fr, row.description, right - x), x, y + 14, right - x, row.descColor);
        if (more) ItemList.drawDisclosure(list.right - 11, (y + end) / 2,
            branch && expanded.contains(row.inspectKey), hover ? 0xffffffff : 0xffb2ccdc);
    }

    private static void drawCheck(int x, int y, ItemList.Mark mark, boolean hover) {
        int ink = mark == ItemList.Mark.ALL ? 0xffa7ed9d : mark == ItemList.Mark.SOME ? 0xffffcf76 : 0xff8598a4;
        drawFrame(x, y, x + 11, y + 11, hover ? 0xffffffff : ink, hover ? 0xff334854 : 0xff14212b);
        if (mark == ItemList.Mark.SOME) GuiScreen.func_73734_a(x + 2, y + 5, x + 9, y + 7, ink);
        if (mark == ItemList.Mark.ALL) {
            for (int i = 0; i < 7; i++) {
                int dy = y + 7 - Math.abs(2 - i);
                GuiScreen.func_73734_a(x + 2 + i, dy, x + 3 + i, dy + 2, ink);
            }
        }
    }
}
