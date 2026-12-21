package gtnhclienttweaks.ui;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.ui.migration.MigrationScreen;
import gtnhclienttweaks.update.UpdateManager;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiOptions;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.GuiScreenEvent;

/**
 * Integrates settings and migration shortcuts into vanilla Options (shared by main menu and pause menu)
 * plus an optional keybinding for opening GTNH-ClientTweaks settings directly in-game.
 */
public final class MenuHook {
    static final int SETTINGS_BUTTON_ID = 79023;
    static final int MIGRATION_BUTTON_ID = 79024;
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
        buttons.removeIf(b -> b.field_146127_k == SETTINGS_BUTTON_ID || b.field_146127_k == MIGRATION_BUTTON_ID);
        optionsButton = addShortcuts(buttons, event.gui.field_146294_l, event.gui.field_146295_m,
            Minecraft.func_71410_x().field_71441_e == null);
        hookedOptions = event.gui;
        syncOptionsLabel();
    }

    static GuiButton addShortcuts(List<GuiButton> buttons, int w, int h, boolean atTitle) {
        int left = w / 2 - 155, right = w / 2 + 5, y = h / 6 + 42;
        // Prefer a complete row before falling back to separate free slots.
        if (!free(buttons, left, y, 310) && free(buttons, left, y - 24, 310)) y -= 24;
        int[][] slots = {
            {left, y}, {right, y}, {left, h / 6 + 18}, {right, h / 6 + 18},
            {8, h - 28}, {w - 158, h - 28}, {8, 8}, {w - 158, 8}
        };
        GuiButton settings = null;
        for (int[] slot : slots) {
            int x = slot[0], top = slot[1];
            if (x < 4 || x + 150 > w - 4 || top < 4 || top + 20 > h - 4 || !free(buttons, x, top, 150)) continue;
            if (settings == null) {
                settings = new GuiButton(SETTINGS_BUTTON_ID, x, top, 150, 20,
                    L10n.tr("gtnhclienttweaks.menu.settings"));
                buttons.add(settings);
            } else {
                GuiButton migration = new GuiButton(MIGRATION_BUTTON_ID, x, top, 150, 20,
                    L10n.tr(atTitle ? "gtnhclienttweaks.menu.migration" : "gtnhclienttweaks.menu.migrationDisabled"));
                migration.field_146124_l = atTitle;
                buttons.add(migration);
                break;
            }
        }
        return settings;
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
        UpdateManager.Badge badge = UpdateManager.badge();
        if (badge == UpdateManager.Badge.READY) {
            optionsButton.field_146126_j = L10n.tr("gtnhclienttweaks.menu.settingsReady");
        } else if (badge == UpdateManager.Badge.AVAILABLE) {
            optionsButton.field_146126_j = L10n.tr("gtnhclienttweaks.menu.settingsUpdate");
        } else {
            optionsButton.field_146126_j = L10n.tr("gtnhclienttweaks.menu.settings");
        }
    }

    @SubscribeEvent
    public void onDrawScreen(GuiScreenEvent.DrawScreenEvent.Pre event) {
        UpdateManager.onFirstScreen();
        if (event.gui == hookedOptions && optionsButton != null) {
            syncOptionsLabel();
        }
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Post event) {
        if (!(event.gui instanceof GuiOptions) || event.button == null) return;
        int id = event.button.field_146127_k;
        if (id != SETTINGS_BUTTON_ID && id != MIGRATION_BUTTON_ID) return;
        Minecraft mc = Minecraft.func_71410_x();
        if (id == SETTINGS_BUTTON_ID) mc.func_147108_a(new SettingsScreen(event.gui));
        else if (mc.field_71441_e == null) mc.func_147108_a(new MigrationScreen(event.gui));
    }
}
