package gtnhclienttweaks.station;

import gtnhclienttweaks.config.StorageLayout;
import java.awt.Rectangle;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.IInventory;
import net.minecraft.util.StatCollector;
import tconstruct.tools.gui.GuiBorderWidget;

/** BogoSorter calls the storage group's setter before drawing the screen. */
public final class StorageButtons {
    public interface Host {
        StorageButtons ct$storageButtons();
    }

    private static final int WIDTH = 20, HEIGHT = 10;
    // BogoSorter's default alignment is the bottom right, relative to the GUI.
    public final int x, y;
    public final boolean enabled, vertical;
    private final Rectangle bounds;

    public static StorageButtons current() {
        if (Layout.current == StorageLayout.ORIGINAL) return null;
        return Minecraft.getMinecraft().currentScreen instanceof Host host ? host.ct$storageButtons() : null;
    }

    // Keep Minecraft member references in the remapped JAR, outside station.bin.
    public static int titleWidth(IInventory chest) {
        return chest == null ? 0 : Minecraft.getMinecraft().fontRenderer.getStringWidth(
            StatCollector.translateToLocal(chest.getInventoryName()));
    }

    // Start just beyond the last slot or the slider. The outer four pixels can
    // extend beyond the chest border, so reserve them in NEI's hit test too.
    public static StorageButtons side(int edge, int firstRow, int guiLeft, int guiTop,
                                      int screenWidth, int screenHeight) {
        Rectangle buttons = new Rectangle(edge - 6, firstRow, HEIGHT, WIDTH);
        if (buttons.x < 0 || buttons.y < 0 || buttons.x + buttons.width > screenWidth
                || buttons.y + buttons.height > screenHeight
                || buttons.intersects(guiLeft,guiTop,176,166)) return null;
        return new StorageButtons(buttons, guiLeft, guiTop);
    }

    private StorageButtons(Rectangle buttons, int guiLeft, int guiTop) {
        vertical = true;
        enabled = true;
        bounds = buttons;
        x = buttons.x + buttons.width - guiLeft;
        y = buttons.y + buttons.height - guiTop;
    }

    public StorageButtons(int left, int top, int right, int header, int titleWidth,
                          int guiLeft, int guiTop, int screenWidth) {
        vertical = false;
        boolean inline = header >= HEIGHT && left + 8 + titleWidth + 4 <= right - WIDTH;
        int bottom = inline ? top + 6 + header : top;
        enabled = right <= screenWidth - 4 && right - WIDTH >= left + 4
            && bottom >= HEIGHT + 4;
        x = right - guiLeft;
        y = bottom - guiTop;
        bounds = enabled && !inline ? new Rectangle(right - WIDTH - 4, top - HEIGHT - 4,
            WIDTH + 8, HEIGHT + 7) : null;
    }

    public boolean intersects(Rectangle area) {
        return bounds != null && bounds.intersects(area);
    }

    // The chest atlas is bound when TConstruct draws its slots. Extend the
    // upper edge using the same corners and fill, without moving any slots.
    public void draw(GuiBorderWidget b) {
        if (vertical || bounds == null) return;
        Rectangle tab = bounds;
        int l = tab.x, r = l + tab.width - 7, t = tab.y;
        b.cornerTopLeft.draw(l,t);
        b.borderTop.drawScaledX(l+7,t,tab.width-14);
        b.cornerTopRight.draw(r,t);
        b.borderLeft.drawScaledY(l,t+7,tab.height-7);
        b.borderRight.drawScaledY(r,t+7,tab.height-7);
        Panel.strip(l+7,t+7,tab.width-14,tab.height-7,30,56);
    }
}
