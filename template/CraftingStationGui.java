package tconstruct.tools.gui;

import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
import gtnhclienttweaks.station.Panel;
import gtnhclienttweaks.station.StorageButtons;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.inventory.IInventory;
import net.minecraft.util.StatCollector;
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
    private Panel ct$panel;
    private int craftingTop;
    private FontRenderer field_146289_q;
    private StorageButtons ct$buttons;
    private boolean ct$requested;

    public StorageButtons ct$storageButtons() {
        if (chestLayout == null || logic.tinkerTable || PHConstruct.classicCraftingStationLayout) return null;
        ct$requested = true;
        if (ct$buttons != null) return ct$buttons;
        int header = getHeaderHeight();
        if (Layout.verticalSort) {
            ct$buttons = StorageButtons.side(chestLeft + border.width, chestTop + 7 + header,
                craftingLeft, craftingTop, field_146294_l, field_146295_m);
            if (ct$buttons != null) return ct$buttons;
        }
        int text = 0;
        if (header > 0) {
            IInventory chest = (IInventory)logic.chest.get();
            if (chest != null)
                text = field_146289_q.func_78256_a(StatCollector.func_74838_a(chest.func_145825_b()));
        }
        int right = chestLeft + border.width - 7;
        if (ChestLayout.access$400(chestLayout)) right = Math.min(right, slider.xPos - 6);
        ct$buttons = new StorageButtons(chestLeft,chestTop,right,header,text,
            craftingLeft,craftingTop,field_146294_l);
        return ct$buttons;
    }
    // Displacement of the lower rows relative to the top in a mirrored L.
    private int ct$mirror;

    private ChestLayout ct$selectChestLayout() {
        ct$buttons = null;
        ct$requested = false;
        ct$panel = null;
        ChestLayout original = selectChestLayout();
        ct$mirror = -1;
        StorageLayout mode = Layout.current;
        if (logic.tinkerTable || PHConstruct.classicCraftingStationLayout || mode == StorageLayout.ORIGINAL)
            return original;
        if (mode == StorageLayout.MIRROR) {
            ct$mirror = ChestLayout.access$1200(original) - ChestLayout.access$500(original);
            return original;
        }
        if (chestSlotCount<=60) return original;
        int header = getHeaderHeight();
        ct$panel = mode == StorageLayout.SYMMETRIC
            ? Panel.plan(field_146294_l,field_146295_m,chestSlotCount,header)
            : Panel.choose(field_146294_l,field_146295_m,chestSlotCount,header,
            ChestLayout.access$500(original),ChestLayout.access$1200(original),
            ChestLayout.access$400(original),MIN_BOOKMARK_COLUMNS);
        if (ct$panel != null) return ct$create(ct$panel,header);
        if (mode == StorageLayout.SYMMETRIC) return original;
        // Exact L fits: 72 = 14*2 + 4*11, 81 = 13*2 + 5*11.
        if ((chestSlotCount == 72 || chestSlotCount == 81) && !ChestLayout.access$400(original)) {
            int side = chestSlotCount == 72 ? 4 : 5;
            int top = (chestSlotCount - side*11)/2;
            int width = 14 + top*18, lower = 14 + side*18;
            int offset = 14 + header + 2*18;
            int height = offset + 11*18;
            int y = (field_146295_m-166)/2 - offset;
            int oldLower = ChestLayout.access$500(original);
            int oldOverhang = Math.max(176,ChestLayout.access$1200(original)-oldLower);
            int rightEdge = field_146294_l - (field_146294_l-176)/2;
            if (oldLower >= lower && (rightEdge-width+lower)/18 >= (rightEdge-oldOverhang)/18 &&
                    y >= 22 && y+height <= field_146295_m-22)
                return new ChestLayout(true,false,side,top,top*2,2,0,11,11,width,lower,height,height,
                    0,offset,chestSlotCount,0,0.0,true,null);
        }
        return original;
    }

    private ChestLayout ct$create(Panel p,int header) {
        int width=p.width+(p.scroll?slider.width:0);
        int height=14+header+(p.rows+p.topRows)*18;
        int offset=14+header+p.step;
        int visible=p.capacity+p.rightRows*p.columns;
        return new ChestLayout(true,p.scroll,p.columns,p.leftColumns+p.columns+p.middle,p.capacity,p.topRows,0,
            p.rightRows,p.totalRows,width,p.centerOffset()-88,height,Math.max(height,offset+166),0,offset,
            visible,Math.max(0,visible-chestSlotCount),0.0,true,null);
    }

    private void ct$configureChestWidgets() {
        Panel p = ct$panel;
        if (p != null) chestLeft = craftingLeft + 88 - p.centerOffset();
        if (ct$mirror >= 0) chestLeft = craftingLeft + 176 - ct$mirror;
        configureChestWidgets();
        if (ct$mirror > 0 && ChestLayout.access$400(chestLayout))
            slider.setPosition(slider.xPos+ct$mirror,slider.yPos);
        if (p != null && p.scroll)
            slider.setPosition(chestLeft+p.width-7, chestTop+7+getHeaderHeight());
    }

    private void ct$positionChestSlot(ChestSlot slot, int x, int y) {
        Panel p=ct$panel;
        if (p==null) {
            positionChestSlot(slot,x,y);
            if (ct$mirror>0 && slot.getVisualIndex()>=ChestLayout.access$200(chestLayout))
                slot.field_75223_e+=ct$mirror;
            return;
        }
        int i=slot.getVisualIndex();
        slot.field_75223_e=x+1+p.slotX(i,firstSlotId);
        slot.field_75221_f=y+1+18*p.row(i,firstSlotId);
    }

    private void ct$drawChestSlots(int x,int y) {
        // Keep the bounds for NEI hit tests after the background has rendered.
        if (ct$requested) ct$buttons.draw(border);
        else ct$buttons = null;
        ct$requested = false;
        if (ct$mirror>0) {
            int fixed=ChestLayout.access$200(chestLayout);
            drawSlotRows(x,y,ChestLayout.access$900(chestLayout),Math.min(fixed,chestSlotCount));
            int count=ChestLayout.access$400(chestLayout)?lastSlotId-firstSlotId:Math.max(0,chestSlotCount-fixed);
            drawSlotRows(x+ct$mirror,y+18*ChestLayout.access$1000(chestLayout)+ChestLayout.access$1100(chestLayout),
                ChestLayout.access$800(chestLayout),count);
        } else if (ct$panel == null) drawChestSlots(x,y);
        else ct$panel.draw(slotElement,x,y,firstSlotId,lastSlotId);
    }

    private void ct$drawLShapedBorder() {
        if (ct$mirror>0) Panel.mirrorBorder(border,ct$mirror,getHeaderHeight()+18*ChestLayout.access$1000(chestLayout)
            +ChestLayout.access$1100(chestLayout));
        else if (ct$panel == null) drawLShapedBorder();
        else ct$panel.border(border,getHeaderHeight());
    }

    private boolean ct$intersectsChest(Rectangle area) {
        if (ct$buttons != null && ct$buttons.intersects(area)) return true;
        if (ct$mirror>0) area=new Rectangle(2*chestLeft+border.width-area.x-area.width,area.y,area.width,area.height);
        if (ct$panel == null) return intersectsChest(area);
        return hasChest() && ct$panel.hit(area,chestLeft,chestTop,getHeaderHeight(),slider.width);
    }
}
