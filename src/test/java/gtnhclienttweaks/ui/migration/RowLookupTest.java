package gtnhclienttweaks.ui.migration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RowLookupTest {
    @Test void variableHeightRowsMatchLinearLookupAtEveryPixel() {
        int[] edges = {9, 34, 48, 48, 80, 101};
        for (int y = 0; y <= 110; y++) {
            int expected = 0;
            while (expected < edges.length && edges[expected] <= y) expected++;
            assertEquals(expected, RowLookup.at(edges.length, i -> edges[i], y));
        }
        assertEquals(0, RowLookup.at(0, i -> { throw new AssertionError(); }, 0));
    }
}
