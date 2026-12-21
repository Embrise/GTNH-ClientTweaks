package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import static gtnhclienttweaks.ui.UiChrome.*;

/** A directory of choices, never an expanding tree. Only keys and offsets survive a rebuild. */
final class SelectionView {
    private static final int CHECK_WIDTH = 24;
    private static final class Location {
        final String key;
        final int offset, scroll;

        Location(String key, int offset, int scroll) {
            this.key = key;
            this.offset = offset;
            this.scroll = scroll;
        }
    }

    private final List<Location> path = new ArrayList<>();
    private final ItemList list;
    private final Runnable refresh;
    private Location resume;
    Row group;
    int headerRight;

    SelectionView(ItemList list, Runnable refresh) {
        this.list = list;
        this.refresh = refresh;
    }

    void reset() {
        path.clear();
        group = null;
        resume = null;
    }

    int depth() { return path.size(); }

    void remember() {
        Row row = list.inspectedRow;
        resume = new Location(list.inspectedKey, list.offset,
            row == null || row.detailCard == null ? 0 : row.detailCard.scrollY);
    }

    void bind(int right) {
        group = null;
        headerRight = right;
        list.selection = this;
        for (int i = 0; i < path.size(); i++) {
            Location location = path.get(i);
            Row next = null;
            for (Row row : list.rows) {
                if (row.children != null && location.key.equals(row.inspectKey)) {
                    next = row;
                    break;
                }
            }
            if (next == null) {
                path.subList(i, path.size()).clear();
                list.clearInspected();
                resume = null;
                list.offset = location.offset;
                break;
            }
            group = next;
            list.rows.clear();
            next.children.run();
        }
        if (resume != null) {
            list.restoreInspection(resume.key, resume.scroll);
            list.offset = resume.offset;
            resume = null;
        }
    }

    void up(boolean root) {
        if (path.isEmpty()) return;
        int index = root ? 0 : path.size() - 1;
        resume = path.get(index);
        path.subList(index, path.size()).clear();
        list.clearInspected();
        refresh.run();
    }

    boolean headerAt(int x, int y) {
        return group != null && !list.fullDetail && x >= list.left && x < headerRight
            && y >= list.listY - 24 && y < list.listY - 4;
    }

    void click(Row row, int x) {
        if (row.mark != null && x < list.left + CHECK_WIDTH) {
            if (row != group) list.inspect(row);
            row.click.run();
        } else if (row != group && row.children != null) {
            path.add(new Location(row.inspectKey, list.offset, 0));
            list.clearInspected();
            list.offset = 0;
            refresh.run();
        } else if (row.detailCard != null) {
            list.inspect(row);
            list.fullDetail = !list.useSidePanel;
        }
    }

    void drawHeader(FontRenderer fr, int mx, int my) {
        if (group == null) return;
        int y = list.listY - 24;
        boolean hover = headerAt(mx, my);
        GuiScreen.func_73734_a(list.left, y, headerRight, y + 20, hover ? 0xdf284354 : 0xcd192e3c);
        GuiScreen.func_73734_a(list.left, y + 19, headerRight, y + 20, 0xff548099);
        drawLabel(fr, group, y + 5, headerRight, hover ? mx : -1, true);
    }

    void drawRow(FontRenderer fr, Row row, int y, int end, boolean active, boolean hover, int mx) {
        int fill = active ? 0xd8274558 : hover ? 0xb3263743 : row.compact ? 0x48000000 : CARD_BG;
        GuiScreen.func_73734_a(list.left, y, list.right, end, fill);
        if (active) GuiScreen.func_73734_a(list.left, y, list.left + 2, end, 0xff91d5f8);
        if (row.compact) {
            int room = list.right - list.left - 20;
            int reason = Math.min(fr.func_78256_a(row.description), room / 2);
            drawTrimmed(fr, shortenFileName(fr, row.name, room - reason - 8), list.left + 8,
                y + 3, room - reason - 8, TEXT_MUTED);
            drawTrimmed(fr, ellipsis(fr, row.description, reason), list.right - reason - 8, y + 3, reason, TEXT_MUTED);
            return;
        }
        int titleY = row.description.isEmpty() ? (y + end - 8) / 2 : y + 3;
        drawLabel(fr, row, titleY, list.right, hover ? mx : -1, false);
        if (!row.description.isEmpty()) {
            int width = list.right - list.left - CHECK_WIDTH - 18;
            drawTrimmed(fr, ellipsis(fr, row.description, width), list.left + CHECK_WIDTH, y + 14, width, row.descColor);
        }
        if (row.children != null || row.editSettings || !list.useSidePanel && row.detailCard != null) {
            int cy = (y + end) / 2;
            for (int dy = -3; dy <= 3; dy++) {
                int x = list.right - 13 + 3 - Math.abs(dy);
                GuiScreen.func_73734_a(x, cy + dy, x + 2, cy + dy + 1,
                    hover ? 0xffffffff : active ? 0xff87d4ff : 0xff9aaeb9);
            }
        }
    }

    private void drawLabel(FontRenderer fr, Row row, int y, int right, int mx, boolean header) {
        int x = list.left + CHECK_WIDTH;
        if (row.mark != null) drawCheck(list.left + 7, y - 1, row.mark, mx >= list.left && mx < x);
        int limit = right - (header ? 8 : 20);
        if (!row.rightMeta.isEmpty()) {
            int meta = fr.func_78256_a(row.rightMeta);
            limit -= meta;
            fr.func_78261_a(row.rightMeta, limit, y, row.color);
            limit -= 8;
        }
        int color = row.color == ACCENT_GREEN ? TEXT_PRIMARY : row.color;
        drawTrimmed(fr, shortenFileName(fr, row.name, limit - x), x, y, limit - x, color);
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
