package gtnhclienttweaks.ui;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import gtnhclienttweaks.update.UpdateManager;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiOptions;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.GuiScreenEvent;

/**
 * Integrates a single native entry into vanilla Options (shared by main menu and pause menu)
 * plus an optional keybinding for opening GTNH-ClientTweaks settings directly in-game.
 */
public final class MenuHook {
    static final int SETTINGS_BUTTON_ID = 79023;
    public final KeyBinding openSettings = new KeyBinding("key.gtnhclienttweaks.settings", 0, "GTNH-ClientTweaks");

    private GuiScreen hookedOptions;
    private GuiButton optionsButton;

    @SubscribeEvent
    public void onKey(InputEvent.KeyInputEvent event) { onInput(); }

    @SubscribeEvent
    public void onMouse(InputEvent.MouseInputEvent event) { onInput(); }

    private void onInput() {
        if (!openSettings.func_151468_f()) return;
        Minecraft mc = Minecraft.func_71410_x();
        if (mc.field_71441_e != null && mc.field_71462_r == null && openSettings.func_151463_i() != 0) {
            mc.func_147108_a(new SettingsScreen(null));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    @SuppressWarnings("unchecked")
    public void onInitGui(GuiScreenEvent.InitGuiEvent.Post event) {
        hookedOptions = null;
        optionsButton = null;
        if (!(event.gui instanceof GuiOptions)) return;

        List<GuiButton> buttons = event.buttonList;
        buttons.removeIf(b -> b.field_146127_k == SETTINGS_BUTTON_ID);

        int w = event.gui.field_146294_l;
        int h = event.gui.field_146295_m;
        int[][] candidates = {
            {w / 2 - 155, h / 6 + 42, 310},
            {w / 2 - 155, h / 6 + 42, 150},
            {w / 2 + 5,   h / 6 + 42, 150},
            {w / 2 - 155, h / 6 + 18, 310},
            {w - 158, h - 28, 150},
            {8, h - 28, 150},
            {w - 158, 8, 150},
            {8, 8, 150}
        };
        int bx = -1;
        int by = 8;
        int bw = 150;
        for (int[] c : candidates) {
            if (c[0] >= 4 && c[0] + c[2] <= w - 4 && c[1] >= 4 && c[1] + 20 <= h - 4
                    && free(buttons, c[0], c[1], c[2])) {
                bx = c[0];
                by = c[1];
                bw = c[2];
                break;
            }
        }
        if (bx < 0) return;
        optionsButton = new GuiButton(SETTINGS_BUTTON_ID, bx, by, bw, 20, "GTNH 客户端设置...");
        buttons.add(optionsButton);
        hookedOptions = event.gui;
        syncOptionsLabel();
    }

    private static boolean free(List<GuiButton> buttons, int x, int y, int width) {
        for (GuiButton b : buttons) {
            if (b.field_146125_m && x < b.field_146128_h + b.field_146120_f && x + width > b.field_146128_h
                    && y < b.field_146129_i + b.field_146121_g && y + 20 > b.field_146129_i) {
                return false;
            }
        }
        return true;
    }

    private void syncOptionsLabel() {
        if (optionsButton == null) return;
        UpdateManager.State st = UpdateManager.getState();
        String label = optionsButton.field_146120_f < 200 ? "GTNH 设置" : "GTNH 客户端设置...";
        if (st == UpdateManager.State.READY_TO_APPLY) {
            optionsButton.field_146126_j = label + " §a(待应用更新)";
        } else if (st == UpdateManager.State.UPDATE_AVAILABLE) {
            optionsButton.field_146126_j = label + " §e(有新版本)";
        } else {
            optionsButton.field_146126_j = "GTNH 客户端设置...";
        }
    }

    @SubscribeEvent
    public void onDrawScreen(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (event.gui == hookedOptions && optionsButton != null) {
            syncOptionsLabel();
        }
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Pre event) {
        if (event.button == null || event.button.field_146127_k != SETTINGS_BUTTON_ID) return;
        if (event.gui instanceof GuiOptions) {
            event.setCanceled(true);
            Minecraft.func_71410_x().func_147108_a(new SettingsScreen(event.gui));
        }
    }
}
