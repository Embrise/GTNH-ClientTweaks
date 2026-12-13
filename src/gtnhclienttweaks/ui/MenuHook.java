package gtnhclienttweaks.ui;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import gtnhclienttweaks.config.ConfigStore;
import java.io.IOException;
import java.util.Properties;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.settings.KeyBinding;
import gtnhclienttweaks.update.UpdateManager;
import java.lang.reflect.Field;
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

    @SubscribeEvent
    @SuppressWarnings("unchecked")
    public void onInitGui(GuiScreenEvent.InitGuiEvent.Post event) {
        boolean main = isMainMenu(event.gui);
        if (!main && !(event.gui instanceof GuiIngameMenu)) return;
        Properties config;
        try {
            config = ConfigStore.load();
        } catch (IOException | IllegalArgumentException ex) {
            config = new Properties();
        }
        boolean visible = ConfigStore.readBoolean(config, main ? ConfigStore.MAIN_BUTTON : ConfigStore.PAUSE_BUTTON, true);
        event.buttonList.removeIf(obj -> obj instanceof GuiButton && ((GuiButton)obj).field_146127_k == SETTINGS_BUTTON_ID);
        int right = event.gui.field_146294_l - (main ? 78 : 8);
        if (visible) {
            event.buttonList.add(new GuiButton(SETTINGS_BUTTON_ID, right - 78, 8, 78, 20, "客户端设置"));
            right -= 82;
        }
        if (!main) return;
        GuiButton existingUpdate = null;
        boolean hasMigration = false;
        for (Object obj : event.buttonList) {
            if (obj instanceof GuiButton) {
                GuiButton btn = (GuiButton) obj;
                if (btn.field_146127_k == MIGRATION_BUTTON_ID) hasMigration = true;
                if (btn.field_146127_k == UPDATE_BUTTON_ID) existingUpdate = btn;
            }
        }
        if (!hasMigration) {
            event.buttonList.add(new GuiButton(
                MIGRATION_BUTTON_ID,
                event.gui.field_146294_l - 74,
                8,
                66,
                20,
                "数据迁移"
            ));
        }
        if (existingUpdate == null) {
            existingUpdate = new GuiButton(
                UPDATE_BUTTON_ID,
                right - 104,
                8,
                104,
                20,
                "更新"
            );
            existingUpdate.field_146125_m = false;
            event.buttonList.add(existingUpdate);
        }
        existingUpdate.field_146128_h = right - 104;
        hookedMenu = event.gui;
        updateButton = existingUpdate;
    }

    @SubscribeEvent
    public void onDrawScreen(GuiScreenEvent.DrawScreenEvent.Pre event) {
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
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Post event) {
        if (event.button == null) return;
        if (event.button.field_146127_k == SETTINGS_BUTTON_ID && (event.gui instanceof GuiIngameMenu || isMainMenu(event.gui))) {
            Minecraft.func_71410_x().func_147108_a(new SettingsScreen(event.gui));
            return;
        }
        if (!isMainMenu(event.gui)) return;
        if (event.button.field_146127_k == MIGRATION_BUTTON_ID) {
            Minecraft.func_71410_x().func_147108_a(new MigrationScreen(event.gui));
        } else if (event.button.field_146127_k == UPDATE_BUTTON_ID) {
            Minecraft.func_71410_x().func_147108_a(new UpdateScreen(event.gui));
        }
    }

    private static boolean isMainMenu(GuiScreen gui) {
        if (gui == null) return false;
        if (gui instanceof GuiMainMenu) return true;
        if ("lumien.custommainmenu.gui.GuiCustom".equals(gui.getClass().getName())) {
            try {
                Field cfgField = gui.getClass().getField("guiConfig");
                Object cfg = cfgField.get(gui);
                if (cfg != null) {
                    Field nameField = cfg.getClass().getField("name");
                    return "mainmenu".equals(nameField.get(cfg));
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return false;
    }
}
