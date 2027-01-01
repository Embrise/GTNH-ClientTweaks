package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.UpdateScreen.Layout;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpdateScreenTest {
    @Test void pageUpFitsPreviousRowsEvenWhenTheCurrentPageHasMoreRows() {
        // Five short rows fit at the bottom. Moving five rows up would skip the last body line.
        int[] heights = {12, 12, 15, 12, 12, 12, 4, 12, 4, 12};
        int last = Layout.firstVisible(heights.length, 48, i -> heights[i]);
        assertEquals(5, last);
        int previous = Layout.firstVisible(last, 48, i -> heights[i]);
        assertEquals(2, previous);
        assertEquals(0, Layout.firstVisible(previous, 48, i -> heights[i]));
        assertEquals(2, Layout.firstVisible(3, 12, i -> heights[i]));
        assertEquals(0, Layout.firstVisible(0, 12, i -> heights[i]));
    }

    @Test void pairedActionsAndFooterOnlyAcceptClicksWithinTheirDrawnHalves() {
        for (int width = 320; width <= 400; width++) {
            int notesWidth = width - 20;
            for (int count : new int[] {2, 3}) {
                int button = Layout.rowButtonWidth(notesWidth, count);
                assertEquals(2 * (button / 2), button);
                assertTrue(count * button + 10 <= notesWidth);
                assertTrue(button >= (count == 2 ? 144 : 96));
            }
        }
    }
}
