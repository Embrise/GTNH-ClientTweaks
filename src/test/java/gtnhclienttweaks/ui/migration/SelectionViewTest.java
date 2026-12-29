package gtnhclienttweaks.ui.migration;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SelectionViewTest {
    @Test void reviewExpandsAndInspectsWithoutChangingChoices() {
        AtomicInteger actions = new AtomicInteger();
        SelectionView view = new SelectionView(() -> {}, () -> 0L, true);
        ItemList list = list(true);
        ItemList.Row branch = row("group", actions), leaf = row("leaf", actions);
        leaf.mark(true, false);
        branch.children = rows -> rows.add(leaf);
        view.bind(list, Collections.singletonList(branch));
        list.finishInit(200, null);
        list.handleRowClick(299, list.rowY(0) + 1, 0);
        view.bind(list, Collections.singletonList(branch));
        list.finishInit(200, null);
        list.handleRowClick(70, list.rowY(1) + 1, 0);
        list.handleRowClick(70, list.rowY(1) + 1, 1);
        assertSame(leaf, list.inspectedRow);
        assertEquals(0, actions.get());
        list.handleRowClick(299, list.rowY(0) + 1, 0);
        assertSame(branch, list.inspectedRow);
        assertFalse(view.isExpanded(branch));
    }

    @Test void rowGapsAndEntryButtonUseTheirRealBoundaries() {
        AtomicInteger actions = new AtomicInteger();
        ItemList list = list(false);
        list.interaction = ItemList.Interaction.ENTRY;
        ItemList.Row first = row("first", actions);
        first.framed = true;
        list.rows.add(first);
        list.rows.add(row("second", actions));
        list.finishInit(100, null);
        assertTrue(list.handleRowClick(50, 32, 0));
        assertFalse(list.handleRowClick(50, 33, 0));
        assertFalse(list.handleRowClick(50, 64, 0));
        assertTrue(list.handleRowClick(241, 14, 0));
        assertTrue(list.handleRowClick(242, 14, 0));
        assertEquals(2, actions.get());
        assertTrue(list.fullDetail);
    }

    @Test void instanceScrollUsesPixelsIncludingPartialRows() {
        AtomicInteger actions = new AtomicInteger();
        ItemList list = list(false);
        list.interaction = ItemList.Interaction.INSTANCE;
        for (String key : new String[]{"first", "second"}) {
            ItemList.Row row = row(key, actions);
            row.framed = true;
            row.instanceLines.add(new ItemList.SourceLine(key, row.color, "", 0));
            row.instanceLines.add(new ItemList.SourceLine("path", row.color, "", 0));
            list.rows.add(row);
        }
        list.finishInit(55, null);
        list.scroll(10);
        assertEquals(0, list.rowY(0));
        assertTrue(list.handleRowClick(50, 32, 0));
        assertFalse(list.handleRowClick(50, 33, 0));
        assertTrue(list.handleRowClick(50, 38, 0));
        assertEquals(2, actions.get());
    }

    @Test void compactCardsExcludeTheirGapAndOuterEdge() {
        PageLayout frame = new PageLayout(MigrationPage.DONE, 320, 240, false, false);
        for (int i = 0; i < 2; i++) frame.pageCards.add(new DetailRenderer.DetailCard("", 0xffffff));
        frame.compact(null, new ItemList()); // Empty cards use the existing fixed minimum height.
        int top = frame.panelTop + 48;
        assertTrue(frame.wheel(1, frame.left, top + 27));
        assertFalse(frame.wheel(1, frame.left, top + 28));
        assertTrue(frame.wheel(1, frame.left, top + 36));
        assertFalse(frame.wheel(1, frame.right, top + 36));
    }

    private static ItemList list(boolean wide) {
        ItemList list = new ItemList();
        list.setBounds(0, 300, 10, 28, wide, 310, 600, 10, 200);
        return list;
    }

    private static ItemList.Row row(String key, AtomicInteger actions) {
        ItemList.Row row = new ItemList.Row(key, "", 0xffffff, actions::incrementAndGet);
        row.inspectKey = key;
        row.detailCard = new DetailRenderer.DetailCard(key, 0xffffff);
        return row;
    }
}
