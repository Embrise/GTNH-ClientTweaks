package gtnhclienttweaks.ui.shared;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Mouse;

public abstract class SingleClickScreen extends GuiScreen {
    private boolean dispatching;
    private boolean handled;
    private final boolean wheelEnabled;
    private boolean wheelHandled;

    protected SingleClickScreen() { this(false); }

    protected SingleClickScreen(boolean wheelEnabled) {
        this.wheelEnabled = wheelEnabled;
    }

    // Some input hooks consume individual events. Fall back to the accumulated
    // delta only when no wheel event was delivered during this input pass.
    @Override
    public void handleInput() {
        int accumulated = wheelEnabled ? Mouse.getDWheel() : 0;
        wheelHandled = false;
        super.handleInput();
        if (wheelEnabled && !wheelHandled) dispatchWheel(accumulated, Mouse.getX(), Mouse.getY());
    }

    @Override
    public void handleMouseInput() {
        int delta = wheelEnabled ? Mouse.getEventDWheel() : 0;
        super.handleMouseInput();
        if (delta != 0) {
            wheelHandled = true;
            dispatchWheel(delta, Mouse.getEventX(), Mouse.getEventY());
        }
    }

    private void dispatchWheel(int delta, int nativeX, int nativeY) {
        if (delta == 0) return;
        int dw = this.mc.displayWidth, dh = this.mc.displayHeight;
        if (dw <= 0 || dh <= 0 || nativeX < 0 || nativeY < 0 || nativeX >= dw || nativeY >= dh)
            onWheel(delta, -1, -1);
        else onWheel(delta, nativeX * this.width / dw, this.height - nativeY * this.height / dh - 1);
    }

    /** A nonzero wheel delta, with logical GUI coordinates (-1,-1 if not available). */
    protected void onWheel(int delta, int x, int y) {}

    @Override
    protected void mouseClicked(int x, int y, int button) {
        // Vanilla keeps scanning the live button list even if an action replaces it.
        dispatching = true;
        handled = false;
        try {
            super.mouseClicked(x, y, button);
        } finally {
            dispatching = false;
        }
    }

    @Override
    protected final void actionPerformed(GuiButton button) {
        if (dispatching && handled) return;
        handled = true;
        onButton(button);
    }

    protected abstract void onButton(GuiButton button);
}
