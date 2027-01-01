package gtnhclienttweaks.station;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Options;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.StorageLayout;
import static gtnhclienttweaks.station.Panel.*;

/** Choose a layout once when TConstruct changes the attached storage or resizes the GUI. */
public final class Layout {
    public static final int CRAFT_WIDTH = 176, CRAFT_HEIGHT = 166;
    private static final int BOOKMARK_STRIP = 9;
    private static volatile Options current = ConfigStore.defaults();

    private Layout() {}

    public static void apply(Options settings) { current = settings; }
    public static StorageLayout mode() { return current.layout; }
    static boolean verticalSort() { return current.enabled(Toggle.VERTICAL_SORT); }

    // Count whole NEI columns on the more constrained side.
    private static int space(int left, int right) {
        return Math.max(0, Math.min(left - BOOKMARK_STRIP, right) / CELL);
    }

    // TConstruct assumes at least six columns for small chests and five for scrolling ones.
    // Only reflow when the chosen storage would extend past the edge of the screen.
    public static Grid narrowGrid(int width, int height, int slots, int header, int lowerWidth, int slider) {
        int side = (width - CRAFT_WIDTH) / 2;
        if (slots <= 0 || lowerWidth <= side) return null;
        // NEI's nine 20px controls wrap to two or three rows. Keep the sort tab below them.
        int top = (side < 104 ? 3 : 2) * 20 + 16;
        int rows = Math.max(1, (height - top - 22 - FRAME - header) / CELL);
        int columns = (side - FRAME) / CELL;
        if (slots > columns * rows) columns = (side - FRAME - slider) / CELL;
        if (columns < 1) return null;
        rows = Math.min(rows, (slots + columns - 1) / columns);
        int y = Math.max(top, (height - FRAME - header - rows * CELL) / 2);
        return new Grid(0, y, columns, rows, 0);
    }

    public static Panel choose(StorageLayout mode, int width, int height, int slots, int header,
                               int lowerWidth, int panelWidth, boolean scrolling, int minBookmarks) {
        if (slots <= 60 || width < 460) return null;
        int craftTop = (height - CRAFT_HEIGHT) / 2;
        int top = Math.min(8, (craftTop - 20 - header - FRAME) / CELL);
        int bottom = (height - 22 - craftTop) / CELL;
        if (top < 1 || bottom < 1) return null;

        boolean adaptive = mode == StorageLayout.ADAPTIVE;
        int craftLeft = (width - CRAFT_WIDTH) / 2;
        int left = craftLeft - lowerWidth;
        int right = width - Math.max(craftLeft + CRAFT_WIDTH, left + panelWidth);
        int original = space(left, right);
        int target = Math.max(5, space(craftLeft, width - craftLeft - CRAFT_WIDTH) / 2);
        if (adaptive && original >= target) return null;

        // Prefer a continuous top. Only adaptive mode can narrow the bridge to save a column.
        int lastBridge = adaptive ? 10 : 11;
        for (int bridge = 11; bridge >= lastBridge; bridge--) {
            int margin = width / 2 - BORDER - opening(bridge) / 2;
            int available = (margin - BOOKMARK_STRIP) / CELL;
            int limit = adaptive ? available - Math.max(original + 1, minBookmarks)
                                 : Math.max(3, (width - 408) / (2 * CELL));
            limit = Math.min(limit, 8);
            if (limit < 3) continue;
            Panel fit = fit(slots, header, bridge, limit, top, bottom, adaptive ? target - available : 0, adaptive);
            if (fit != null) return fit;
            if (bridge == lastBridge && (!adaptive || scrolling)) {
                int columns = adaptive ? Math.min(limit, Math.max(3, (width - 400) / (2 * CELL))) : limit;
                return new Panel(columns, top, bottom, bridge, slots, header, adaptive, true);
            }
        }
        return null;
    }

    private static Panel fit(int slots, int header, int bridge, int limit, int top, int bottom,
                             int columnDeficit, boolean adaptive) {
        int bestScore = Integer.MAX_VALUE;
        Panel best = null;
        for (int columns = 3; columns <= limit; columns++) {
            int pair = 2 * columns;
            int across = bridge + pair;
            // A useful side has at least three rows. Never fill the fixed grids with empty cells.
            int maxTop = Math.min(top, (slots - 3 * pair) / across);
            for (int rows = maxTop; rows > 0; rows--) {
                int remaining = slots - across * rows;
                int depth = (remaining + pair - 1) / pair;
                if (depth > bottom) break;
                int empty = depth * pair - remaining;
                // Avoid a short side or a lone final slot. Trade roughly two empty cells for one NEI column.
                int score = (empty >= columns ? 300 : 0) + (remaining % columns == 1 ? 120 : 0)
                    + 12 * empty + Math.abs(depth - 9) + 4 * Math.max(0, depth - 17)
                    + 4 * Math.abs(columns - 4);
                if (adaptive) score += 22 * Math.max(0, columnDeficit + columns);
                if (score < bestScore) {
                    bestScore = score;
                    best = new Panel(columns, rows, depth, bridge, slots, header, adaptive, false);
                }
            }
        }
        return best;
    }

    // In narrow spaces, two rows over the station and eleven alongside can make an exact L.
    // Accept it only if neither side loses space. Zero means keep TConstruct's choice.
    public static int compactColumns(int width, int height, int slots, int header, int lowerWidth, int panelWidth) {
        int offset = FRAME + header + 2 * CELL;
        int y = (height - CRAFT_HEIGHT) / 2 - offset;
        if (y < 22 || y + offset + 11 * CELL > height - 22) return 0;
        int right = width - (width - CRAFT_WIDTH) / 2;
        int oldWidth = Math.max(CRAFT_WIDTH, panelWidth - lowerWidth);
        for (int side = 3; side <= 8 && FRAME + side * CELL <= lowerWidth; side++) {
            int overhang = slots - 11 * side;
            if (overhang % 2 != 0 || overhang / 2 <= side) continue;
            int extension = (overhang / 2 - side) * CELL;
            if ((right - extension) / CELL >= (right - oldWidth) / CELL) return side;
        }
        return 0;
    }
}
