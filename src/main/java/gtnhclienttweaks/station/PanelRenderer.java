package gtnhclienttweaks.station;

import gtnhclienttweaks.ui.shared.UiChrome;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.inventory.Slot;
import tconstruct.tools.gui.GuiBorderWidget;
import tconstruct.tools.gui.GuiElementScalable;
import static gtnhclienttweaks.station.Panel.*;

/** TConstruct's chest atlas and Minecraft slot fields belong in remapped code, outside station.bin. */
public final class PanelRenderer {
    private PanelRenderer() {}

    public static String fitTitle(String text, int width) {
        return UiChrome.ellipsis(Minecraft.getMinecraft().fontRenderer, text, width - FRAME - 2);
    }

    public static void shiftSlot(Slot slot, int offset) {
        slot.xDisplayPosition += offset;
    }

    public static void position(Panel panel, Slot slot, int index, int first, int x, int y) {
        slot.xDisplayPosition = x + 1 + panel.slotX(index, first);
        slot.yDisplayPosition = y + 1 + panel.slotY(index, first);
    }

    // Stretch one interior texel instead of repeating tiles at half-pixel boundaries.
    static void strip(int x, int y, int width, int height, int u, int v) {
        if (width > 0 && height > 0) Gui.func_152125_a(x, y, u, v, 1, 1, width, height, 64, 64);
    }

    private static void drawGrid(GuiElementScalable slot, Grid grid, int x, int y, int count) {
        x += grid.x;
        y += grid.y;
        for (int row = 0; row < grid.rows; row++, y += CELL) {
            int width = CELL * Math.max(0, Math.min(count, grid.columns));
            if (width > 0) slot.drawScaledX(x, y, width);
            strip(x + width, y, grid.width() - width, CELL, 30, 56);
            count -= grid.columns;
        }
    }

    public static void draw(Panel p, GuiElementScalable slot, int x, int y, int first, int last) {
        drawGrid(slot, p.top, x, y, p.top.end());
        drawGrid(slot, p.left, x, y, p.left.end() - p.left.first);
        drawGrid(slot, p.right, x, y, last - Math.max(first, p.right.first));

        if (p.right.y != 0) return;
        int edge = x + p.right.x;
        int gap = p.right.x - p.top.width();
        int height = p.top.height();
        strip(edge - gap, y, gap, height, 30, 56);
        if (gap == 10) {
            strip(edge - 7, y, 2, height, 62, 30);
            strip(edge - 5, y, 1, height, 63, 30);
            strip(edge - 4, y, 2, height, 1, 30);
            if (p.scroll) strip(edge + p.right.width(), y, 6, p.right.height(), 30, 56);
        } else {
            strip(edge - 4, y, 1, height, 62, 30);
            strip(edge - 3, y, 1, height, 1, 30);
        }
    }

    public static void mirrorBorder(GuiBorderWidget b, int shift, int top) {
        int x = b.xPos, y = b.yPos, end = x + b.width, bottom = y + b.height;
        int elbow = y + BORDER + top, lower = x + shift;
        b.cornerTopLeft.draw(x, y);
        b.borderTop.drawScaledX(x + BORDER, y, b.width - FRAME);
        b.cornerTopRight.draw(end - BORDER, y);
        b.borderRight.drawScaledY(end - BORDER, y + BORDER, b.height - FRAME);
        b.borderLeft.drawScaledY(x, y + BORDER, top);
        b.cornerBottomLeft.draw(x, elbow);
        b.borderBottom.drawScaledX(x + BORDER, elbow, shift - BORDER);
        strip(lower, elbow, BORDER, BORDER, 30, 56);
        strip(lower, elbow + 6, 1, 1, 30, 63);
        b.borderLeft.drawScaledY(lower, elbow + BORDER, bottom - elbow - FRAME);
        foot(b, lower, end, bottom, 0);
    }

    public static void border(Panel p, GuiBorderWidget b) {
        int x = b.xPos, y = b.yPos, end = x + b.width, bottom = y + p.height + p.padding;
        int elbow = y + p.offset - BORDER;
        int left = x + p.leftEdge, right = x + p.rightEdge;
        int inset = p.leftEdge - FRAME - p.left.width();
        strip(left - BORDER - inset, elbow, inset, p.left.height(), 30, 56);
        strip(right + BORDER, elbow, inset, p.left.height(), 30, 56);
        b.cornerTopLeft.draw(x, y);
        b.borderTop.drawScaledX(x + BORDER, y, b.width - FRAME);
        b.cornerTopRight.draw(end - BORDER, y);
        b.borderLeft.drawScaledY(x, y + BORDER, bottom - y - FRAME);
        b.borderRight.drawScaledY(end - BORDER, y + BORDER, bottom - y - FRAME);
        b.borderBottom.drawScaledX(left, elbow, right - left);
        b.drawConcaveBottomRight(left - BORDER, elbow);
        strip(right, elbow, BORDER, BORDER, 30, 56);
        strip(right, elbow + 6, 1, 1, 30, 63);
        b.borderRight.drawScaledY(left - BORDER, elbow + BORDER, bottom - elbow - FRAME);
        b.borderLeft.drawScaledY(right, elbow + BORDER, bottom - elbow - FRAME);
        foot(b, x, left, bottom, p.padding);
        foot(b, right, end, bottom, p.padding);
    }

    private static void foot(GuiBorderWidget b, int left, int right, int bottom, int pad) {
        int width = right - left - FRAME;
        strip(left + BORDER, bottom - BORDER - pad, width, pad, 30, 56);
        b.cornerBottomLeft.draw(left, bottom - BORDER);
        b.borderBottom.drawScaledX(left + BORDER, bottom - BORDER, width);
        b.cornerBottomRight.draw(right - BORDER, bottom - BORDER);
    }
}
