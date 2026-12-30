package gtnhclienttweaks.station;

import gtnhclienttweaks.config.StorageLayout;
import java.awt.Rectangle;
import net.minecraft.client.Minecraft;
import tconstruct.tools.gui.GuiBorderWidget;

/** BogoSorter calls the storage group's setter before drawing the screen. */
public final class StorageButtons {
    public interface Host {
        StorageButtons ct$storageButtons();
    }

    private static final int WIDTH = 20, HEIGHT = 10;
    // BogoSorter's default alignment is the bottom right, relative to the GUI.
    public final int x, y;
    public final boolean enabled;
    private final Rectangle tab;

    public static StorageButtons current() {
        if (Layout.current == StorageLayout.ORIGINAL) return null;
        Object gui = Minecraft.func_71410_x().field_71462_r;
        return gui instanceof Host ? ((Host)gui).ct$storageButtons() : null;
    }

    public StorageButtons(int left, int top, int right, int header, int titleWidth,
                          int guiLeft, int guiTop, int screenWidth) {
        boolean inline = header >= HEIGHT && left + 8 + titleWidth + 4 <= right - WIDTH;
        int bottom = inline ? top + 6 + header : top;
        enabled = right <= screenWidth - 4 && right - WIDTH >= left + 4
            && bottom >= HEIGHT + 4;
        x = right - guiLeft;
        y = bottom - guiTop;
        tab = enabled && !inline ? new Rectangle(right - WIDTH - 4, top - HEIGHT - 4,
            WIDTH + 8, HEIGHT + 7) : null;
    }

    public boolean intersects(Rectangle area) {
        return tab != null && tab.intersects(area);
    }

    // The chest atlas is bound when TConstruct draws its slots. Extend the
    // upper edge using the same corners and fill, without moving any slots.
    public void draw(GuiBorderWidget b) {
        if (tab == null) return;
        int l = tab.x, r = l + tab.width - 7, t = tab.y;
        b.cornerTopLeft.draw(l,t);
        b.borderTop.drawScaledX(l+7,t,tab.width-14);
        b.cornerTopRight.draw(r,t);
        b.borderLeft.drawScaledY(l,t+7,tab.height-7);
        b.borderRight.drawScaledY(r,t+7,tab.height-7);
        Panel.strip(l+7,t+7,tab.width-14,tab.height-7,30,56);
    }
}
