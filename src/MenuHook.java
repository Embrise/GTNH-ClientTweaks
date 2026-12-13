package gtnhclienttweaks;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import java.lang.reflect.Field;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.event.GuiScreenEvent;

/**
 * Adds non-intrusive "数据迁移" and dynamic update buttons on the main menu (including GTNH CustomMainMenu).
 */
public final class MenuHook {
    static final int MIGRATION_BUTTON_ID = 79021;
    static final int UPDATE_BUTTON_ID = 79022;

    @SubscribeEvent
    @SuppressWarnings("unchecked")
    public void onInitGui(GuiScreenEvent.InitGuiEvent.Post event) {
        if (!isMainMenu(event.gui)) return;
        boolean hasMigration = false;
        boolean hasUpdate = false;
        for (Object obj : event.buttonList) {
            if (obj instanceof GuiButton) {
                int id = ((GuiButton) obj).field_146127_k;
                if (id == MIGRATION_BUTTON_ID) hasMigration = true;
                if (id == UPDATE_BUTTON_ID) hasUpdate = true;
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
        if (!hasUpdate) {
            GuiButton updateBtn = new GuiButton(
                UPDATE_BUTTON_ID,
                event.gui.field_146294_l - 166,
                8,
                88,
                20,
                "更新"
            );
            updateBtn.field_146125_m = false;
            event.buttonList.add(updateBtn);
        }
    }

    @SubscribeEvent
    public void onDrawScreen(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (!isMainMenu(event.gui)) return;
        GuiButton btn = findButton(event.gui, UPDATE_BUTTON_ID);
        if (btn == null) return;
        UpdateManager.State st = UpdateManager.getState();
        String ver = UpdateManager.getEffectiveTargetVersion();
        if (st == UpdateManager.State.READY_TO_APPLY && !ver.isEmpty()) {
            btn.field_146125_m = true;
            btn.field_146126_j = "§a应用 v" + ver;
        } else if ((st == UpdateManager.State.UPDATE_AVAILABLE || st == UpdateManager.State.INCOMPATIBLE_UPDATE) && !ver.isEmpty()) {
            btn.field_146125_m = true;
            btn.field_146126_j = "§e更新 v" + ver;
        } else {
            btn.field_146125_m = false;
        }
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Post event) {
        if (event.button == null || !isMainMenu(event.gui)) return;
        if (event.button.field_146127_k == MIGRATION_BUTTON_ID) {
            Minecraft.func_71410_x().func_147108_a(new MigrationScreen(event.gui));
        } else if (event.button.field_146127_k == UPDATE_BUTTON_ID) {
            Minecraft.func_71410_x().func_147108_a(new UpdateScreen(event.gui));
        }
    }

    private static GuiButton findButton(GuiScreen gui, int id) {
        try {
            Field listField = GuiScreen.class.getDeclaredField("field_146292_n");
            listField.setAccessible(true);
            Object list = listField.get(gui);
            if (list instanceof java.util.List<?>) {
                for (Object obj : (java.util.List<?>) list) {
                    if (obj instanceof GuiButton && ((GuiButton) obj).field_146127_k == id) {
                        return (GuiButton) obj;
                    }
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return null;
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
                    Object name = nameField.get(cfg);
                    return "mainmenu".equals(name);
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return false;
    }
}
