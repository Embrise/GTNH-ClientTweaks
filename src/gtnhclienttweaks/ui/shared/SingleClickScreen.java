package gtnhclienttweaks.ui.shared;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public abstract class SingleClickScreen extends GuiScreen {
    private boolean dispatching;
    private boolean handled;

    @Override
    protected void func_73864_a(int x, int y, int button) {
        // Vanilla keeps scanning the live button list even if an action replaces it.
        dispatching = true;
        handled = false;
        try {
            super.func_73864_a(x, y, button);
        } finally {
            dispatching = false;
        }
    }

    @Override
    protected final void func_146284_a(GuiButton button) {
        if (dispatching && handled) return;
        handled = true;
        onButton(button);
    }

    protected abstract void onButton(GuiButton button);
}
