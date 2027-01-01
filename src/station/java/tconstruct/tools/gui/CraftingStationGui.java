package tconstruct.tools.gui;

import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import gtnhclienttweaks.station.Panel;
import gtnhclienttweaks.station.PanelRenderer;
import gtnhclienttweaks.station.StorageButtons;
import java.awt.Rectangle;
import tconstruct.tools.logic.CraftingStationLogic;
import tconstruct.util.config.PHConstruct;

// Compile-only declarations. The transformer copies the host interface and ct$ members.
public class CraftingStationGui implements StorageButtons.Host {
    private static class ChestLayout {
        // TConstruct 1.14.123 synthetic accessors used by updateChest and the border.
        static native int access$200(ChestLayout layout);
        static native int access$800(ChestLayout layout);
        static native int access$900(ChestLayout layout);
        static native int access$1000(ChestLayout layout);
        static native int access$1100(ChestLayout layout);
        static native boolean access$400(ChestLayout layout);
        static native int access$500(ChestLayout layout);
        static native int access$1200(ChestLayout layout);
        ChestLayout(boolean l,boolean scroll,int cols,int topCols,int fixed,int overhang,int sep,
                    int visible,int total,int width,int lower,int height,int combined,int y,int offset,
                    int capacity,int unused,double score,boolean fits,Object marker) {}
    }
    private static int MIN_BOOKMARK_COLUMNS;
    private int field_146294_l, field_146295_m, chestSlotCount, chestLeft, chestTop, craftingLeft, firstSlotId, lastSlotId;
    private CraftingStationLogic logic;
    private GuiBorderWidget border;
    private GuiSliderWidget slider;
    private static GuiElementScalable slotElement;
    private native int getHeaderHeight();
    private native boolean hasChest();
    private native ChestLayout selectChestLayout();
    private native void configureChestWidgets();
    private native void positionChestSlot(ChestSlot slot,int x,int y);
    private native void drawChestSlots(int x,int y);

    private native void drawLShapedBorder();
    private native boolean intersectsChest(Rectangle rect);
    private ChestLayout chestLayout;
    private native void drawSlotRows(int x,int y,int columns,int count);
    private int craftingTop;
    private Panel ct$panel;
    private StorageButtons ct$buttons;
    private boolean ct$requested;
    // Displacement of the lower rows relative to the top in a mirrored L.
    private int ct$mirror;

    private boolean ct$enhanced() {
        return !logic.tinkerTable && !PHConstruct.classicCraftingStationLayout && Layout.mode() != StorageLayout.ORIGINAL;
    }

    private String ct$fitTitle(String title) {
        return ct$enhanced() ? PanelRenderer.fitTitle(title, border.width) : title;
    }

    public StorageButtons ct$storageButtons() {
        if (chestLayout == null || !hasChest() || !ct$enhanced()) return null;
        ct$requested = true;
        if (ct$buttons == null) {
            ct$buttons = StorageButtons.place(border, ChestLayout.access$400(chestLayout) ? slider : null,
                getHeaderHeight(), logic.chest.get(), craftingLeft, craftingTop, field_146294_l, field_146295_m);
        }
        return ct$buttons;
    }

    private ChestLayout ct$selectChestLayout() {
        ct$buttons = null;
        ct$requested = false;
        ct$panel = null;
        ct$mirror = -1;
        ChestLayout original = selectChestLayout();
        if (!ct$enhanced()) return original;
        StorageLayout mode = Layout.mode();

        int width = ChestLayout.access$1200(original);
        int lower = ChestLayout.access$500(original);
        int header = getHeaderHeight();
        Panel.Grid narrow = Layout.narrowGrid(field_146294_l, field_146295_m, chestSlotCount, header, lower, slider.width);
        if (narrow != null) {
            if (mode == StorageLayout.MIRROR) ct$mirror = 0;
            return ct$rectangle(narrow, header);
        }
        if (mode == StorageLayout.MIRROR) {
            ct$mirror = width - lower;
            return original;
        }
        if (chestSlotCount <= 60) return original;

        boolean scrolling = ChestLayout.access$400(original);
        ct$panel = Layout.choose(mode, field_146294_l, field_146295_m, chestSlotCount, header,
            lower, width, scrolling, MIN_BOOKMARK_COLUMNS);
        if (ct$panel != null) return ct$create(ct$panel);

        if (mode != StorageLayout.ADAPTIVE || scrolling) return original;
        int side = Layout.compactColumns(field_146294_l, field_146295_m, chestSlotCount, header, lower, width);
        if (side == 0) return original;
        int top = (chestSlotCount - side * 11) / 2;
        int offset = 14 + header + 2 * 18;
        int height = offset + 11 * 18;
        return new ChestLayout(true, false, side, top, top * 2, 2, 0, 11, 11, 14 + top * 18, 14 + side * 18,
            height, height, 0, offset, chestSlotCount, 0, 0.0, true, null);
    }

    private ChestLayout ct$rectangle(Panel.Grid grid, int header) {
        int columns = grid.columns;
        int total = (chestSlotCount + columns - 1) / columns;
        boolean scroll = total > grid.rows;
        int width = 14 + grid.width() + (scroll ? slider.width : 0);
        int height = 14 + header + grid.height();
        int top = (field_146295_m - Layout.CRAFT_HEIGHT) / 2;
        return new ChestLayout(false, scroll, columns, columns, 0, 0, 0, grid.rows, total,
            width, width, height, Math.max(height, Layout.CRAFT_HEIGHT), grid.y, top,
            grid.end(), Math.max(0, grid.end() - chestSlotCount), 0.0, true, null);
    }

    // Only this adapter needs to know TConstruct's constructor argument order.
    private ChestLayout ct$create(Panel p) {
        int width = p.width + (p.scroll ? slider.width : 0);
        int visible = p.right.end();
        return new ChestLayout(true, p.scroll, p.right.columns, p.top.columns, p.right.first, p.top.rows, 0,
            p.right.rows, p.totalRows, width, p.lowerWidth, p.height, Math.max(p.height, p.offset + Layout.CRAFT_HEIGHT),
            0, p.offset, visible, Math.max(0, visible - chestSlotCount), 0.0, true, null);
    }

    private void ct$configureChestWidgets() {
        if (ct$mirror >= 0) chestLeft = craftingLeft + Layout.CRAFT_WIDTH - ct$mirror;
        configureChestWidgets();
        if (ct$mirror > 0 && ChestLayout.access$400(chestLayout))
            slider.setPosition(slider.xPos + ct$mirror, slider.yPos);
        if (ct$panel != null && ct$panel.scroll)
            slider.setPosition(chestLeft + ct$panel.width - 7, chestTop + 7 + getHeaderHeight());
    }

    private void ct$positionChestSlot(ChestSlot slot, int x, int y) {
        if (ct$panel != null) {
            PanelRenderer.position(ct$panel, slot, slot.getVisualIndex(), firstSlotId, x, y);
            return;
        }
        positionChestSlot(slot, x, y);
        if (ct$mirror > 0 && slot.getVisualIndex() >= ChestLayout.access$200(chestLayout))
            PanelRenderer.shiftSlot(slot, ct$mirror);
    }

    private void ct$drawChestSlots(int x, int y) {
        // A disabled BogoSorter no longer requests buttons. Stop reserving their old area.
        if (ct$requested) ct$buttons.draw(border);
        else ct$buttons = null;
        ct$requested = false;

        if (ct$panel != null) {
            PanelRenderer.draw(ct$panel, slotElement, x, y, firstSlotId, lastSlotId);
        } else if (ct$mirror > 0) {
            int fixed = ChestLayout.access$200(chestLayout);
            drawSlotRows(x, y, ChestLayout.access$900(chestLayout), Math.min(fixed, chestSlotCount));
            int count = ChestLayout.access$400(chestLayout) ? lastSlotId - firstSlotId
                : Math.max(0, chestSlotCount - fixed);
            int lower = y + 18 * ChestLayout.access$1000(chestLayout) + ChestLayout.access$1100(chestLayout);
            drawSlotRows(x + ct$mirror, lower, ChestLayout.access$800(chestLayout), count);
        } else drawChestSlots(x, y);
    }

    private void ct$drawLShapedBorder() {
        if (ct$panel != null) PanelRenderer.border(ct$panel, border);
        else if (ct$mirror > 0) PanelRenderer.mirrorBorder(border, ct$mirror, getHeaderHeight()
            + 18 * ChestLayout.access$1000(chestLayout) + ChestLayout.access$1100(chestLayout));
        else drawLShapedBorder();
    }

    private boolean ct$intersectsChest(Rectangle area) {
        if (ct$buttons != null && ct$buttons.intersects(area)) return true;
        if (ct$panel != null) return hasChest() && ct$panel.hit(area, chestLeft, chestTop, slider.width);
        if (ct$mirror > 0)
            area = new Rectangle(2 * chestLeft + border.width - area.x - area.width, area.y, area.width, area.height);
        return intersectsChest(area);
    }
}
