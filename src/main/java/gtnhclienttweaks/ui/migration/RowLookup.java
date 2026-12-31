package gtnhclienttweaks.ui.migration;

import java.util.function.IntUnaryOperator;

/** Finds the first row whose exclusive bottom edge lies below the given content pixel. */
final class RowLookup {
    private RowLookup() {}

    static int at(int size, IntUnaryOperator bottom, int pixel) {
        int low = 0, high = size;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (bottom.applyAsInt(mid) <= pixel) low = mid + 1;
            else high = mid;
        }
        return low;
    }
}
