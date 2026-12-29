package gtnhclienttweaks.station;

import java.awt.Rectangle;
import net.minecraft.client.gui.Gui;
import net.minecraft.inventory.Slot;
import tconstruct.tools.gui.GuiBorderWidget;
import tconstruct.tools.gui.GuiElementScalable;

// One grid, three row-major ranges. Only the last range scrolls.
public final class Panel {
    // A full-width top spans eleven slots over the station. A separate
    // right section needs only ten slots plus a ten-pixel separator.
    public final int middle;
    private final int gap, inset, pad;
    public final int leftColumns, columns, topRows, rows, width, capacity, wing, step;
    public final int topColumns, topCount, rightRows, totalRows, divider, rightStart;
    public final boolean scroll;

    private static int opening(int middle) {
        return 18*middle + (middle==10 ? 10 : 0);
    }

    private Panel(int cols, int top, int visible, int slots, int middle, boolean adaptive) {
        this.middle = middle;
        gap = opening(middle);
        inset = adaptive ? 0 : 4;
        leftColumns = cols;
        topRows = top;
        wing = cols * 18;
        step = top * 18;
        int full = 2*cols + middle;
        int lower = slots - full*top;
        rows = Math.min(visible, (lower + 2*cols - 1)/(2*cols));
        pad = !adaptive && rows == 9 ? 4 : 0;
        scroll = lower > 2*cols*visible;
        // TConstruct's 12px slider and its clearance share one 18px column.
        columns = scroll ? cols-1 : cols;
        divider = scroll && !adaptive ? 6 : 0;
        width = wing + columns*18 + gap + 14 + (scroll ? 6 : 0);
        boolean split = scroll || middle == 10;
        topColumns = split ? full-cols : full;
        topCount = topColumns * top;
        rightStart = split ? 0 : top;
        rightRows = top + rows - rightStart;
        // Both fixed zones must end on a complete row, even without a slider.
        capacity = topCount + rows*leftColumns;
        totalRows = (slots - capacity + columns - 1)/columns;
    }

    public int centerOffset() {
        return wing + gap/2 + 7;
    }

    // Keep Minecraft field access in reobfuscated code, outside station.bin.
    public static void shiftSlot(Slot slot, int offset) {
        slot.xDisplayPosition += offset;
    }

    public void positionSlot(Slot slot, int i, int first, int x, int y) {
        slot.xDisplayPosition = x + 1 + slotX(i, first);
        slot.yDisplayPosition = y + 1 + 18*row(i, first);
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

        int minimum = Math.max(original+1,minBookmarks);
        Panel candidate = plan(w,h,count,header,minimum,comfortable);
        return candidate != null && candidate.scroll && !scrolling ? null : candidate;
    }

    // Symmetric mode keeps the original width preference and frame.
    public static Panel plan(int w, int h, int count, int header) {
        return plan(w,h,count,header,0,0);
    }

    private static Panel plan(int w, int h, int count, int header, int minimum, int target) {
        boolean adaptive = minimum > 0;
        if (count <= 60) return null;
        int centerTop = (h - 166) / 2;
        // At 270 logical pixels high, the 20px NEI header leaves exactly one row.
        int top = Math.min(8, (centerTop - 20 - header - 14) / 18);
        int visible = (h - 22 - centerTop) / 18;
        if (top < 1 || visible < 1 || w < 460) return null;
        // Prefer a continuous grid. Try the narrower opening before scrolling.
        for (int middle=11; middle>=(adaptive ? 10 : 11); middle--) {
            int half = opening(middle)/2 + 7;
            int available = (w/2-half-9)/18;
            int limit = adaptive ? Math.min(8,available-minimum)
                                 : Math.min(8,Math.max(3,(w-408)/36));
            if (limit < 3) continue;
            int preferred;
            // Four top rows and nine lower rows give 44 + 26*c slots.
            if (adaptive) preferred = Math.max(4,(count-44+25)/26);
            else {
                preferred = Math.min(4,limit);
                while (preferred < limit && count > Math.min(top,4)*(middle+2*preferred)
                        + 2*preferred*Math.min(9,visible)) preferred++;
            }
            Panel best = fit(count,top,visible,middle,limit,preferred,available,target);
            if (best != null) return best;
            if (!adaptive) return new Panel(limit,top,visible,count,middle,false);
            if (middle == 10) {
                int cols = Math.min(limit,Math.max(3,(w-400)/36));
                return new Panel(cols,top,visible,count,middle,true);
            }
        }
        return null;
    }

    private static Panel fit(int count,int top,int visible,int middle,int limit,
                             int preferred,int available,int target) {
        Panel best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int c=3; c<=limit; c++) {
            int full = middle + 2*c;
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
                // A missing NEI column costs roughly two empty tail slots.
                if (target > 0) score += 22*Math.max(0,target-(available-c));
                if (score < bestScore) {
                    best = new Panel(c,t,visible,count,middle,target>0);
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private int localColumn(int i, int first) {
        if (i < topCount) return i % topColumns;
        if (i < capacity) return (i-topCount) % leftColumns;
        return (i-Math.max(first,capacity)) % columns;
    }

    public int row(int i, int first) {
        if (i < topCount) return i / topColumns;
        if (i < capacity) return topRows + (i-topCount) / leftColumns;
        return rightStart + (i-Math.max(first,capacity)) / columns;
    }

    public boolean hit(Rectangle area, int x, int y, int header, int bar) {
        int sideY = y + header + step + 7;
        int extra = scroll ? bar : 0;
        int right=x+wing+gap-inset;
        return area.intersects(x,y,width+extra,sideY-y+7)
            || area.intersects(x,sideY,wing+14+inset,rows*18+7+pad)
            || area.intersects(right,sideY,x+width+extra-right,rows*18+7+pad);
    }

    private int rightX() {
        return wing + gap + divider;
    }

    public int slotX(int i, int first) {
        return 18*localColumn(i,first) + (i>=capacity ? rightX() : 0);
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
        int rx=x+rightX();
        if (middle == 10) {
            strip(rx-10,y,10,step,30,56);
            strip(rx-7,y,2,step,62,30);
            strip(rx-5,y,1,step,63,30);
            strip(rx-4,y,2,step,1,30);
            if (scroll) strip(rx+18*columns,y,6,18*rightRows,30,56);
        } else if (scroll) {
            strip(rx-divider,y,divider,step,30,56);
            strip(rx-4,y,1,step,62,30);
            strip(rx-3,y,1,step,1,30);
        }
        for (int r=0;r<rightRows;r++)
            side(slot,rx,y+18*(r+rightStart),last-Math.max(first,capacity)-r*columns,columns);
    }

    public static void mirrorBorder(GuiBorderWidget b,int shift,int top) {
        int x=b.xPos, y=b.yPos, end=x+b.width, bottom=y+b.height;
        int elbow=y+7+top, lower=x+shift;
        b.cornerTopLeft.draw(x,y);
        b.borderTop.drawScaledX(x+7,y,b.width-14);
        b.cornerTopRight.draw(end-7,y);
        b.borderRight.drawScaledY(end-7,y+7,b.height-14);
        b.borderLeft.drawScaledY(x,y+7,top);
        b.cornerBottomLeft.draw(x,elbow);
        b.borderBottom.drawScaledX(x+7,elbow,shift-7);
        strip(lower,elbow,7,7,30,56);
        strip(lower,elbow+6,1,1,30,63);
        b.borderLeft.drawScaledY(lower,elbow+7,bottom-elbow-14);
        b.cornerBottomLeft.draw(lower,bottom-7);
        b.borderBottom.drawScaledX(lower+7,bottom-7,end-lower-14);
        b.cornerBottomRight.draw(end-7,bottom-7);
    }

    public void border(GuiBorderWidget b, int header) {
        int x=b.xPos, y=b.yPos, end=x+b.width, bottom=y+b.height+pad;
        int elbow=y+7+header+step, left=x+wing+14+inset, right=x+wing+gap-inset;
        strip(left-7-inset,elbow,inset,rows*18,30,56);
        // The divider belongs to the outer scroll area. It already shifts the
        // right slot columns, so including it here would make this inner gap
        // six pixels wider whenever the panel scrolls.
        strip(right+7,elbow,inset,rows*18,30,56);
        b.cornerTopLeft.draw(x,y);
        b.borderTop.drawScaledX(x+7,y,b.width-14);
        b.cornerTopRight.draw(end-7,y);
        b.borderLeft.drawScaledY(x,y+7,bottom-y-14);
        b.borderRight.drawScaledY(end-7,y+7,bottom-y-14);
        b.borderBottom.drawScaledX(left,elbow,right-left);
        b.drawConcaveBottomRight(left-7,elbow);
        strip(right,elbow,7,7,30,56);
        strip(right,elbow+6,1,1,30,63);
        b.borderRight.drawScaledY(left-7,elbow+7,bottom-elbow-14);
        b.borderLeft.drawScaledY(right,elbow+7,bottom-elbow-14);
        for (int edge : new int[]{x,right}) {
            int span = (edge==x ? left-x : end-right)-14;
            strip(edge+7,bottom-7-pad,span,pad,30,56);
            b.cornerBottomLeft.draw(edge,bottom-7);
            b.borderBottom.drawScaledX(edge+7,bottom-7,span);
            b.cornerBottomRight.draw(edge+span+7,bottom-7);
        }
    }
}
