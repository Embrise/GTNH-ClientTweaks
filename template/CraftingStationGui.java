package tconstruct.tools.gui;

import gtnhclienttweaks.Panel;
import java.awt.Rectangle;
import tconstruct.tools.logic.CraftingStationLogic;
import tconstruct.util.config.PHConstruct;

// Compile-only declarations. The transformer copies only the ct$ methods and panel field.
public class CraftingStationGui {
    private static class ChestLayout {
        ChestLayout(boolean l,boolean scroll,int cols,int topCols,int fixed,int overhang,int sep,
                    int visible,int total,int width,int lower,int height,int combined,int y,int offset,
                    int capacity,int unused,double score,boolean fits,Object marker) {}
    }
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
    private Panel ct$panel;

    private ChestLayout ct$selectChestLayout() {
        ct$panel = logic.tinkerTable || PHConstruct.classicCraftingStationLayout ? null :
            Panel.plan(field_146294_l,field_146295_m,chestSlotCount,getHeaderHeight());
        Panel p = ct$panel;
        if (p == null) return selectChestLayout();
        return ct$create(p,getHeaderHeight());
    }

    private ChestLayout ct$create(Panel p,int header) {
        int width=p.width+(p.scroll?slider.width:0);
        int height=14+header+(p.rows+p.topRows)*18;
        int offset=14+header+p.step;
        int visible=p.capacity+p.rightRows*p.columns;
        return new ChestLayout(true,p.scroll,p.columns,p.leftColumns+p.columns+Panel.GAP/18,p.capacity,p.topRows,0,
            p.rightRows,p.totalRows,width,p.centerOffset()-88,height,Math.max(height,offset+166),0,offset,
            visible,Math.max(0,visible-chestSlotCount),0.0,true,null);
    }

    private void ct$configureChestWidgets() {
        Panel p = ct$panel;
        if (p != null) chestLeft = craftingLeft + 88 - p.centerOffset();
        configureChestWidgets();
        if (p != null && p.scroll)
            slider.setPosition(chestLeft+p.width-7, chestTop+7+getHeaderHeight());
    }

    private void ct$positionChestSlot(ChestSlot slot, int x, int y) {
        Panel p=ct$panel;
        if (p==null) { positionChestSlot(slot,x,y); return; }
        int i=slot.getVisualIndex();
        slot.field_75223_e=x+1+p.slotX(i,firstSlotId);
        slot.field_75221_f=y+1+18*p.row(i,firstSlotId);
    }

    private void ct$drawChestSlots(int x,int y) {
        if (ct$panel == null) drawChestSlots(x,y);
        else ct$panel.draw(slotElement,x,y,firstSlotId,lastSlotId);
    }

    private void ct$drawLShapedBorder() {
        if (ct$panel == null) drawLShapedBorder();
        else ct$panel.border(border,getHeaderHeight());
    }

    private boolean ct$intersectsChest(Rectangle area) {
        if (ct$panel == null) return intersectsChest(area);
        return hasChest() && ct$panel.hit(area,chestLeft,chestTop,getHeaderHeight(),slider.width);
    }
}
