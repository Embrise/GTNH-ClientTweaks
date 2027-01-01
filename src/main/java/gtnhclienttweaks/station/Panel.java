package gtnhclienttweaks.station;

import java.awt.Rectangle;

/**
 * Geometry of a U-shaped inventory. Grid coordinates are relative to the first slot.
 * The top and left grids never move. Only the right grid sees the slider.
 */
public final class Panel {
    static final int CELL = 18;
    static final int BORDER = 7;
    static final int FRAME = 2 * BORDER;

    public static final class Grid {
        public final int columns, rows, first;
        public final int x, y;

        Grid(int x, int y, int columns, int rows, int first) {
            this.x = x;
            this.y = y;
            this.columns = columns;
            this.rows = rows;
            this.first = first;
        }

        public int end() { return first + rows * columns; }
        public int width() { return CELL * columns; }
        public int height() { return CELL * rows; }
        int x(int index) { return x + index % columns * CELL; }
        int y(int index) { return y + index / columns * CELL; }
    }

    public final Grid top, left, right;
    public final boolean scroll;
    public final int width, height, offset, lowerWidth, totalRows;
    final int leftEdge, rightEdge, padding;

    // A ten-column bridge also needs a ten-pixel divider.
    static int opening(int bridge) { return CELL * bridge + (bridge == 10 ? 10 : 0); }

    Panel(int columns, int overhang, int lowerRows, int bridge, int slots, int header, boolean adaptive,
          boolean scroll) {
        this.scroll = scroll;
        int gap = opening(bridge);
        int wing = columns * CELL;
        int inset = adaptive ? 0 : 4;
        int divider = scroll && !adaptive ? 6 : 0;
        boolean split = scroll || bridge == 10;

        top = new Grid(0, 0, columns + bridge + (split ? 0 : columns), overhang, 0);
        left = new Grid(0, top.height(), columns, lowerRows, top.end());
        right = new Grid(wing + gap + divider, split ? 0 : top.height(), scroll ? columns - 1 : columns,
            lowerRows + (split ? overhang : 0), left.end());
        totalRows = (slots - right.first + right.columns - 1) / right.columns;

        // The 12px slider shares a column with 6px of clearance. Its width is added by TConstruct.
        width = FRAME + wing + gap + right.width() + (scroll ? 6 : 0);
        lowerWidth = BORDER + wing + gap / 2 - Layout.CRAFT_WIDTH / 2;
        offset = FRAME + header + top.height();
        height = offset + left.height();
        leftEdge = FRAME + wing + inset;
        rightEdge = wing + gap - inset;
        padding = !adaptive && lowerRows == 9 ? 4 : 0;
    }

    Grid grid(int index) {
        if (index < left.first) return top;
        return index < right.first ? left : right;
    }

    private int local(Grid grid, int index, int first) {
        return index - (grid == right ? Math.max(first, right.first) : grid.first);
    }

    int slotX(int index, int first) {
        Grid grid = grid(index);
        return grid.x(local(grid, index, first));
    }

    int slotY(int index, int first) {
        Grid grid = grid(index);
        return grid.y(local(grid, index, first));
    }

    public boolean hit(Rectangle area, int x, int y, int sliderWidth) {
        int end = width + (scroll ? sliderWidth : 0);
        int side = y + offset - BORDER;
        int depth = left.height() + BORDER + padding;
        return area.intersects(x, y, end, offset)
            || area.intersects(x, side, leftEdge, depth)
            || area.intersects(x + rightEdge, side, end - rightEdge, depth);
    }
}
