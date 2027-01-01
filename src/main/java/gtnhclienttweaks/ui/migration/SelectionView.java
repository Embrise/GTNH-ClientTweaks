package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import net.minecraft.client.gui.FontRenderer;
import static gtnhclienttweaks.ui.shared.UiChrome.*;

/** Keep the whole selection visible. Only disclosure keys, never old rows, survive a refresh. */
final class SelectionView {
    private static final int END_INSET = 7, CHECK_SIZE = 11;
    static final int TITLE_INSET = ItemList.TREE_NODE_INSET;
    static final int CHECK_WIDTH = 22, DISCLOSURE_WIDTH = 20;
    private final Map<String, Boolean> expandedOverrides = new HashMap<>();
    private final Runnable refresh;
    static final long DOUBLE_CLICK_NANOS = 300_000_000L;
    private final LongSupplier clock;
    private final boolean readOnly;
    private String clickKey;
    private long clickAt;
    private boolean pendingDetail;
    private String resumeKey;
    private int resumeOffset, resumeScroll;

    SelectionView(Runnable refresh, LongSupplier clock) {
        this(refresh, clock, false);
    }

    SelectionView(Runnable refresh, LongSupplier clock, boolean readOnly) {
        this.refresh = refresh;
        this.clock = clock;
        this.readOnly = readOnly;
    }

    void cancelClick() {
        clickKey = null;
        pendingDetail = false;
    }

    /** A narrow view waits on row clicks so the second click cannot hit a newly opened editor. */
    void tick(ItemList list) {
        if (clickKey == null || clock.getAsLong() - clickAt < DOUBLE_CLICK_NANOS) return;
        String key = clickKey;
        boolean open = pendingDetail;
        cancelClick();
        if (!open || list.selectionView != this || list.useSidePanel || list.fullDetail) return;
        for (Row row : list.rows) {
            if (key.equals(row.inspectKey) && list.openDetail(row)) {
                refresh.run();
                return;
            }
        }
    }

    void reset() {
        expandedOverrides.clear();
        resumeKey = null;
        cancelClick();
    }

    boolean isExpanded(Row row) {
        if (row.children == null) return false;
        if (row.disclosure == ItemList.Disclosure.FIXED) return true;
        return expandedOverrides.getOrDefault(row.inspectKey, row.disclosure == ItemList.Disclosure.OPEN);
    }

    // Selection's branches default closed; this includes nested opens hidden by a closed ancestor.
    boolean hasExpanded() { return expandedOverrides.containsValue(Boolean.TRUE); }

    private void toggleBranch(ItemList list, Row row) {
        boolean closing = isExpanded(row);
        expandedOverrides.put(row.inspectKey, !closing);
        list.branchChanged(row, closing);
        refresh.run();
    }

    void collapseAll(ItemList list) {
        cancelClick();
        if (!hasExpanded()) return;
        list.collapseTree();
        expandedOverrides.clear();
        refresh.run();
    }

    void remember(ItemList list) {
        Row row = list.inspectedRow;
        resumeKey = list.inspectedKey;
        resumeOffset = list.offset;
        resumeScroll = row == null || row.detailCard == null ? 0 : row.detailCard.scrollY;
    }

    void bind(ItemList list, List<Row> roots) {
        list.bindTree(roots, this, !readOnly);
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

    void click(ItemList list, int index, int x, int button) {
        Row row = list.rows.get(index);
        if (button == 1 || row.mark != null && x >= checkboxStart(list) && x < disclosureStart(list)) {
            // Right-click anywhere or directly click the checkbox. Neither changes the inspected detail.
            cancelClick();
            if (!readOnly && row.mark != null && row.click != null) row.click.run();
            return;
        }
        // A command without a checkbox or detail acts immediately in both layouts.
        if (!readOnly && row.mark == null && row.detailCard == null && row.children == null && row.click != null) {
            cancelClick();
            row.click.run();
            return;
        }
        if (row.disclosable() && x >= disclosureStart(list)) {
            cancelClick();
            toggleBranch(list, row);
            return;
        }
        // Only actual controls reserve click targets. Empty arrow/checkbox columns are ordinary row body.
        long now = clock.getAsLong();
        if ((row.disclosable() || !list.useSidePanel) && !row.inspectKey.isEmpty()) {
            boolean twice = row.inspectKey.equals(clickKey) && now - clickAt < DOUBLE_CLICK_NANOS;
            cancelClick();
            if (twice) {
                if (row.disclosable()) toggleBranch(list, row);
                else list.openDetail(row);
                return;
            }
            clickKey = row.inspectKey;
            clickAt = now;
            if (!list.useSidePanel) {
                pendingDetail = true;
                return;
            }
        } else cancelClick();
        list.openDetail(row);
    }

    private static boolean hasSecondary(Row row) { return !row.description.isEmpty() || !row.extra.isEmpty(); }

    private static boolean wrapExtra(ItemList list, FontRenderer font, Row row) {
        return !row.extra.isEmpty() && !row.description.isEmpty()
            && font.getStringWidth(row.description + " | " + row.extra) > textRight(list, row) - list.rowLeft(row) - TITLE_INSET;
    }

    int height(ItemList list, FontRenderer font, Row row) {
        if (!hasSecondary(row)) return CHOICE_HEIGHT;
        return list.rowH + (wrapExtra(list, font, row) ? 12 : 0);
    }

    private static int titleY(Row row, int y, int bottom) {
        return row.inactive || !hasSecondary(row) ? (y + bottom - 8) / 2 : y + 3;
    }

    void draw(ItemList list, FontRenderer fr, Row row, int y, int bottom, boolean hover, int mx) {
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
            int limit = space - Math.min(fr.getStringWidth(row.name), space / 2) - 8;
            String shown = ellipsis(fr, row.description, Math.max(0, limit));
            int width = fr.getStringWidth(shown);
            drawTrimmed(fr, shown, right - width, titleY, width, TEXT_MUTED);
            space = Math.max(0, space - width - 8);
        }
        int color = row.mark == ItemList.Mark.ALL ? ACCENT_GREEN
            : row.mark == ItemList.Mark.SOME ? ACCENT_GOLD : row.color;
        if (hover && !checkHover && !disclosureHover && color == TEXT_PRIMARY) color = TEXT_HOVER;
        String name = shortenFileName(fr, row.name, space - fr.getStringWidth(count));
        fr.drawStringWithShadow(name, x, titleY, color);
        if (!count.isEmpty()) fr.drawStringWithShadow(count, x + fr.getStringWidth(name), titleY, row.rightMetaColor);
        if (!row.inactive && hasSecondary(row)) {
            boolean wrap = wrapExtra(list, fr, row);
            if (!row.description.isEmpty()) {
                String desc = !wrap && !row.extra.isEmpty() ? row.description + " | " : row.description;
                drawTrimmed(fr, ellipsis(fr, desc, right - x), x, y + 15, right - x, row.descColor);
            }
            if (!row.extra.isEmpty()) {
                int extraX = wrap || row.description.isEmpty() ? x : x + fr.getStringWidth(row.description + " | ");
                drawTrimmed(fr, ellipsis(fr, row.extra, right - extraX), extraX, y + (wrap ? 27 : 15),
                    right - extraX, row.extraColor);
            }
        }
        if (row.disclosable()) {
            ItemList.drawDisclosure((disclosure + list.right) / 2, middle, isExpanded(row),
                disclosureHover ? 0xff000000 | ACCENT_GOLD : 0xffb8b8b8);
        }
    }
}
