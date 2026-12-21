package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.FontRenderer;
import static gtnhclienttweaks.ui.UiChrome.*;

/** Keep the whole selection visible. Only disclosure keys, never old rows, survive a refresh. */
final class SelectionView implements ItemList.RowView {
    private static final int INSET = 7, CHECK_WIDTH = 24;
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
        int contentX = left + INSET;
        int x = row.mark == null ? contentX : left + CHECK_WIDTH;
        int right = list.right - 22;
        int titleY = row.inactive || row.description.isEmpty() ? (y + bottom - 8) / 2 : y + 3;
        if (row.mark != null)
            drawChoiceMark(contentX, titleY, row.mark == ItemList.Mark.ALL, row.mark == ItemList.Mark.SOME, hover && mx < x);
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
        if (hover && mx >= x && color == TEXT_PRIMARY) color = TEXT_HOVER;
        String name = shortenFileName(fr, row.name, space - fr.func_78256_a(count));
        fr.func_78261_a(name, x, titleY, color);
        if (!count.isEmpty()) fr.func_78261_a(count, x + fr.func_78256_a(name), titleY, row.rightMetaColor);
        if (!row.inactive && !row.description.isEmpty()) {
            drawTrimmed(fr, ellipsis(fr, row.description, right - contentX), contentX, y + 15, right - contentX, row.descColor);
        }
        if (row.children != null || !list.useSidePanel && row.detailCard != null)
            ItemList.drawDisclosure(list.right - 12, (y + bottom) / 2,
                row.children != null && expanded.contains(row.inspectKey), hover ? 0xff000000 | ACCENT_GOLD : 0xffb8b8b8);
    }
}
