package gtnhclienttweaks.ui;

import gtnhclienttweaks.update.UpdateManager;
import net.minecraft.client.gui.GuiButton;

public final class VerifyPreview {
    public static void confirm(boolean accept) {
        UpdateScreen screen = new UpdateScreen(null);
        screen.field_146294_l = 320;
        screen.field_146295_m = 240;
        screen.func_73866_w_();
        screen.func_146284_a(button(screen, 5));
        screen.func_73863_a(0, 0, 0);
        if (UpdateManager.getState() != UpdateManager.State.UP_TO_DATE)
            throw new AssertionError("First click must not download");
        screen.func_146284_a(button(screen, accept ? 1 : 4));
        if (!accept) {
            button(screen, 5);
            if (UpdateManager.getState() != UpdateManager.State.UP_TO_DATE)
                throw new AssertionError("Cancel must not download");
        }
    }

    private static GuiButton button(UpdateScreen screen, int id) {
        for (GuiButton button : screen.field_146292_n)
            if (button.field_146127_k == id && button.field_146124_l) return button;
        throw new AssertionError("Missing button " + id);
    }
}
