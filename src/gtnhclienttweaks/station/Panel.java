package gtnhclienttweaks.station;

import java.awt.Rectangle;
import net.minecraft.client.gui.Gui;
import tconstruct.tools.gui.GuiBorderWidget;
import tconstruct.tools.gui.GuiElementScalable;

// One grid, three row-major ranges. Only the last range scrolls.
public final class Panel {
    public static final int GAP = 198;
    public final int leftColumns, columns, topRows, rows, width, capacity, wing, step;
    public final int topColumns, topCount, rightRows, totalRows, divider, rightStart;
    public final boolean scroll;

    private Panel(int cols, int top, int visible, int slots) {
        leftColumns = cols;
        topRows = top;
        wing = cols * 18;
        step = top * 18;
        int full = 2*cols + GAP/18;
        int lower = slots - full*top;
        rows = Math.min(visible, (lower + 2*cols - 1)/(2*cols));
        scroll = lower > 2*cols*visible;
        // TConstruct's 12px slider and the divider share one 18px column.
        columns = scroll ? cols-1 : cols;
        divider = scroll ? 6 : 0;
        width = wing + columns*18 + GAP + 14 + divider;
        topColumns = scroll ? full-cols : full;
        topCount = topColumns * top;
        rightStart = scroll ? 0 : top;
        rightRows = top + rows - rightStart;
        // Both fixed zones must end on a complete row, even without a slider.
        capacity = topCount + rows*leftColumns;
        totalRows = (slots - capacity + columns - 1)/columns;
    }

    public int centerOffset() {
        return wing + GAP/2 + 7;
    }

    // Reserve the bookmark group strip on the left. Count whole NEI columns,
    // using the narrower side so that moving the obstruction cannot count as a gain.
    private static int freeColumns(int left, int right) {
        return Math.max(0,Math.min(left-9,right)/18);
    }

    public static Panel choose(int w, int h, int count, int header, int lowerWidth,
                               int panelWidth, boolean scrolling, int minBookmarks) {
        int craftingLeft = (w-176)/2;
        int left = craftingLeft-lowerWidth;
        int right = w-Math.max(craftingLeft+176,left+panelWidth);
        int original = freeColumns(left,right);
        int comfortable = Math.max(5,freeColumns(craftingLeft,w-craftingLeft-176)/2);
        if (original >= comfortable) return null;

        Panel candidate = plan(w,h,count,header);
        if (candidate == null || (candidate.scroll && !scrolling)) return null;
        int margin = w/2-candidate.centerOffset();
        int improved = freeColumns(margin,margin+w%2);
        return improved > original && improved >= minBookmarks ? candidate : null;
    }

    // GUI dimensions are already scaled, including fractional and automatic scales.
    public static Panel plan(int w, int h, int count, int header) {
        if (count <= 60) return null;
        int centerTop = (h - 166) / 2;
        // At 270 logical pixels high, the 20px NEI header leaves exactly one row.
        int top = Math.min(8, (centerTop - 20 - header - 14) / 18);
        int visible = (h - 22 - centerTop) / 18;
        if (top < 1 || visible < 1 || w < 460) return null;
        // Preserve the NEI margins where possible, with three columns on narrow screens.
        int limit = Math.min(8,Math.max(3,(w-GAP-14-196)/36));
        // Use the familiar four-row top and inventory height as a width preference.
        int preferred = Math.min(4,limit);
        while (preferred < limit && count > Math.min(top,4)*(GAP/18+2*preferred)
                + 2*preferred*Math.min(9,visible)) preferred++;

        Panel best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int c=3; c<=limit; c++) {
            int full = GAP/18 + 2*c;
            // Keep at least three rows per side when the inventory allows it.
            int maxTop = Math.min(top, (count-6*c)/full);
            for (int t=maxTop; t>=1; t--) {
                int remaining = count-full*t;
                if (remaining > 2*c*visible) break;
                int rows = (remaining+2*c-1)/(2*c);
                int missing = 2*c*rows-remaining;
                // Prefer equal heights and full last rows. Break close ties by
                // staying near the usual width and the crafting panel's height.
                int score = (missing>=c ? 300 : 0) + (remaining%c==1 ? 120 : 0)
                        + missing*12 + Math.abs(c-preferred)*4 + Math.abs(rows-9)
                        + Math.max(0,rows-17)*4;
                if (score < bestScore) {
                    best = new Panel(c,t,visible,count);
                    bestScore = score;
                }
            }
        }
        // Only scroll if even the largest U cannot show all slots.
        return best != null ? best : new Panel(limit,top,visible,count);
    }

    public int col(int i, int first) {
        if (i < topCount) return i % topColumns;
        if (i < capacity) return (i-topCount) % leftColumns;
        return leftColumns + GAP/18 + (i-Math.max(first,capacity)) % columns;
    }

    public int row(int i, int first) {
        if (i < topCount) return i / topColumns;
        if (i < capacity) return topRows + (i-topCount) / leftColumns;
        return rightStart + (i-Math.max(first,capacity)) / columns;
    }

    public boolean hit(Rectangle area, int x, int y, int header, int bar) {
        int sideY = y + header + step + 7;
        int extra = scroll ? bar : 0;
        return area.intersects(x,y,width+extra,sideY-y+7)
            || area.intersects(x,sideY,wing+14,rows*18+7)
            || area.intersects(x+width-columns*18-14,sideY,columns*18+14+extra,rows*18+7);
    }

    public int slotX(int i, int first) {
        return 18*col(i,first) + (i>=capacity ? divider : 0);
    }

    // Stretch one interior texel instead of repeating tiles at half-pixel boundaries.
    private static void strip(int x,int y,int w,int h,int u,int v) {
        if (w>0 && h>0) Gui.func_152125_a(x,y,u,v,1,1,w,h,64,64);
    }

    private void side(GuiElementScalable slot,int x,int y,int remaining,int columns) {
        int n=Math.max(0,Math.min(columns,remaining));
        if (n>0) slot.drawScaledX(x,y,18*n);
        if (n<columns) strip(x+18*n,y,18*(columns-n),18,30,56);
    }

    public void draw(GuiElementScalable slot,int x,int y,int first,int last) {
        for (int r=0;r<topRows;r++)
            slot.drawScaledX(x,y+18*r,18*topColumns);
        for (int r=0;r<rows;r++)
            slot.drawScaledX(x,y+step+18*r,wing);
        int rx=x+wing+GAP+divider;
        if (scroll) {
            strip(rx-divider,y,divider,step,30,56);
            strip(rx-4,y,1,step,62,30);
            strip(rx-3,y,1,step,1,30);
        }
        for (int r=0;r<rightRows;r++)
            side(slot,rx,y+18*(r+rightStart),last-Math.max(first,capacity)-r*columns,columns);
    }

    private static void vertical(int x,int y,int h,boolean left) {
        strip(x,y,7,h,30,56);
        strip(x+(left?1:4),y,2,h,left?1:62,30);
        strip(x+(left?0:6),y,1,h,0,30);
    }

    private static void horizontal(int x,int y,int w,boolean top) {
        strip(x,y,w,7,30,56);
        strip(x,y+(top?1:4),w,2,30,top?1:62);
        strip(x,y+(top?0:6),w,1,30,0);
    }

    public static void mirrorBorder(GuiBorderWidget b,int shift,int top) {
        int x=b.xPos, y=b.yPos, end=x+b.width, bottom=y+b.height;
        int elbow=y+7+top, lower=x+shift;
        b.cornerTopLeft.draw(x,y);
        horizontal(x+7,y,b.width-14,true);
        b.cornerTopRight.draw(end-7,y);
        vertical(end-7,y+7,b.height-14,false);
        vertical(x,y+7,top,true);
        b.cornerBottomLeft.draw(x,elbow);
        horizontal(x+7,elbow,shift-7,false);
        strip(lower,elbow,7,7,30,56);
        strip(lower,elbow+6,1,1,0,30);
        vertical(lower,elbow+7,bottom-elbow-14,true);
        b.cornerBottomLeft.draw(lower,bottom-7);
        horizontal(lower+7,bottom-7,end-lower-14,false);
        b.cornerBottomRight.draw(end-7,bottom-7);
    }

    public void border(GuiBorderWidget b, int header) {
        int x=b.xPos, y=b.yPos, end=x+b.width, bottom=y+b.height;
        int elbow=y+7+header+step, left=x+wing+14, right=x+width-columns*18-14;
        b.cornerTopLeft.draw(x,y);
        horizontal(x+7,y,b.width-14,true);
        b.cornerTopRight.draw(end-7,y);
        vertical(x,y+7,b.height-14,true);
        vertical(end-7,y+7,b.height-14,false);
        horizontal(left,elbow,right-left,false);
        b.drawConcaveBottomRight(left-7,elbow);
        strip(right,elbow,7,7,30,56);
        strip(right,elbow+6,1,1,0,30);
        vertical(left-7,elbow+7,bottom-elbow-14,false);
        vertical(right,elbow+7,bottom-elbow-14,true);
        for (int edge : new int[]{x,right}) {
            int span = edge==x ? wing : end-right-14;
            b.cornerBottomLeft.draw(edge,bottom-7);
            horizontal(edge+7,bottom-7,span,false);
            b.cornerBottomRight.draw(edge+span+7,bottom-7);
        }
    }
}
