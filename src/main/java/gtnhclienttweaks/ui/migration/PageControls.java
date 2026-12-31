package gtnhclienttweaks.ui.migration;

import java.util.List;
import net.minecraft.client.gui.GuiButton;

/** A layout binds each visible button to its own command. Old layout controls are no longer active. */
final class PageControls {
    private final List<GuiButton> buttons;
    private final TaskActivity activity;
    private final Runnable backAction;
    GuiButton back, next, regularAll;

    PageControls(List<GuiButton> buttons, TaskActivity activity, Runnable backAction) {
        this.buttons = buttons;
        this.activity = activity;
        this.backAction = backAction;
    }

    boolean busy() { return activity.busy(); }

    GuiButton back(int x, int y, int width, String label, boolean enabled) {
        back = add(x, y, width, label, enabled, backAction);
        if (activity.cancellable()) activity.cancelBusyBtn = back;
        return back;
    }

    GuiButton next(int x, int y, int width, String label, boolean enabled, Runnable action) {
        return next = add(x, y, width, label, enabled, action);
    }

    GuiButton add(int x, int y, int width, String label, boolean enabled, Runnable command) {
        GuiButton button = new Command(buttons.size(), x, y, width, label, enabled, command);
        buttons.add(button);
        return button;
    }

    boolean activate(GuiButton button) {
        if (!button.enabled || !button.visible || !buttons.contains(button) || !(button instanceof Command command))
            return false;
        command.run.run();
        return true;
    }

    private static final class Command extends GuiButton {
        final Runnable run;

        Command(int id, int x, int y, int width, String label, boolean enabled, Runnable run) {
            super(id, x, y, width, 20, label);
            this.enabled = enabled;
            this.run = run;
        }
    }
}