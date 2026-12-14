package gtnhclienttweaks.ui;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import gtnhclienttweaks.config.ConfigStore;
import java.io.IOException;
import java.util.Properties;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.settings.KeyBinding;
import gtnhclienttweaks.update.UpdateManager;
import cpw.mods.fml.common.eventhandler.EventPriority;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.event.GuiScreenEvent;

/**
 * Shortcuts for GTNH CustomMainMenu, vanilla menus and gameplay.
 */
public final class MenuHook {
    static final int MIGRATION_BUTTON_ID = 79021;
    static final int UPDATE_BUTTON_ID = 79022;

    static final int SETTINGS_BUTTON_ID = 79023;
    public final KeyBinding openSettings = new KeyBinding("key.gtnhclienttweaks.settings", 0, "GTNH-ClientTweaks");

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

    private GuiScreen hookedMenu;
    private GuiButton updateButton;

    private static final String CUSTOM = "lumien.custommainmenu.gui.GuiCustom";
    private static final int WIKI = -8998561;
    private boolean customError;

    private static boolean enabled(String key) {
        try {
            return ConfigStore.readBoolean(ConfigStore.load(), key, true);
        } catch (IOException | IllegalArgumentException ex) {
            return true;
        }
    }

    // Run after GTNH has placed the wiki button. At small scales the left column can be offscreen.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    @SuppressWarnings("unchecked")
    public void onInitGui(GuiScreenEvent.InitGuiEvent.Post event) {
        hookedMenu = null;
        updateButton = null;
        if (event.gui instanceof GuiIngameMenu) {
            List<GuiButton> buttons = event.buttonList;
            buttons.removeIf(b -> b.field_146127_k == SETTINGS_BUTTON_ID);
            if (!enabled(ConfigStore.PAUSE_BUTTON)) return;
            int x = event.gui.field_146294_l - 88, y = 8, width = 80;
            for (GuiButton b : buttons) {
                if (b.field_146127_k != WIKI || !b.field_146125_m) continue;
                int nextY = b.field_146129_i + b.field_146121_g + 4;
                if (b.field_146128_h >= 0 && nextY + 20 <= event.gui.field_146295_m
                        && free(buttons, b.field_146128_h, nextY, b.field_146120_f)) {
                    x = b.field_146128_h;
                    y = nextY;
                    width = b.field_146120_f;
                }
                break;
            }
            buttons.add(new GuiButton(SETTINGS_BUTTON_ID, x, y, width, 20, "客户端设置"));
        } else if (event.gui.getClass() == GuiMainMenu.class) {
            install(event.gui, event.buttonList);
        }
    }

    private static boolean free(List<GuiButton> buttons, int x, int y, int width) {
        for (GuiButton b : buttons)
            if (b.field_146125_m && x < b.field_146128_h + b.field_146120_f && x + width > b.field_146128_h
                && y < b.field_146129_i + b.field_146121_g && y + 20 > b.field_146129_i) return false;
        return true;
    }

    private void install(GuiScreen screen, List<GuiButton> buttons) {
        buttons.removeIf(b -> b.field_146127_k == SETTINGS_BUTTON_ID || b.field_146127_k == MIGRATION_BUTTON_ID
            || b.field_146127_k == UPDATE_BUTTON_ID);
        int right = screen.field_146294_l - 8;
        buttons.add(new GuiButton(MIGRATION_BUTTON_ID, right-66, 8, 66, 20, "数据迁移"));
        right -= 70;
        if (enabled(ConfigStore.MAIN_BUTTON)) {
            buttons.add(new GuiButton(SETTINGS_BUTTON_ID, right-78, 8, 78, 20, "客户端设置"));
            right -= 82;
        }
        updateButton = new GuiButton(UPDATE_BUTTON_ID, right-104, 8, 104, 20, "更新");
        updateButton.field_146125_m = false;
        buttons.add(updateButton);
        hookedMenu = screen;
    }

    @SubscribeEvent
    @SuppressWarnings("unchecked")
    public void onDrawScreen(GuiScreenEvent.DrawScreenEvent.Pre event) {
        // CustomMainMenu swaps in GuiFakeMain and a throwaway button list during InitGuiEvent.
        if (event.gui != hookedMenu && !customError && CUSTOM.equals(event.gui.getClass().getName())) {
            try {
                Object cfg = event.gui.getClass().getField("guiConfig").get(event.gui);
                if (!"mainmenu".equals(cfg.getClass().getField("name").get(cfg))) return;
                install(event.gui, (List<GuiButton>)event.gui.getClass().getMethod("getButtonList").invoke(event.gui));
            } catch (ReflectiveOperationException | ClassCastException ex) {
                customError = true;
                System.err.println("[GTNH-ClientTweaks] Cannot attach main menu shortcuts: " + ex);
            }
        }
        if (event.gui != hookedMenu || updateButton == null) return;
        UpdateManager.State st = UpdateManager.getState();
        String ver = UpdateManager.getEffectiveTargetVersion();
        if (st == UpdateManager.State.READY_TO_APPLY && !ver.isEmpty()) {
            updateButton.field_146125_m = true;
            updateButton.field_146126_j = "§a应用 v" + ver;
        } else if ((st == UpdateManager.State.UPDATE_AVAILABLE || st == UpdateManager.State.INCOMPATIBLE_UPDATE) && !ver.isEmpty()) {
            updateButton.field_146125_m = true;
            updateButton.field_146126_j = "§e更新 v" + ver;
        } else {
            updateButton.field_146125_m = false;
        }
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Pre event) {
        if (event.button == null) return;
        boolean main = event.gui == hookedMenu;
        int id = event.button.field_146127_k;
        GuiScreen next;
        if (id == SETTINGS_BUTTON_ID && (main || event.gui instanceof GuiIngameMenu))
            next = new SettingsScreen(event.gui);
        else if (main && id == MIGRATION_BUTTON_ID) next = new MigrationScreen(event.gui);
        else if (main && id == UPDATE_BUTTON_ID) next = new UpdateScreen(event.gui);
        else return;
        event.setCanceled(true);
        Minecraft.func_71410_x().func_147108_a(next);
    }
}
