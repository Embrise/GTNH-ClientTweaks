package gtnhclienttweaks;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import java.lang.reflect.Field;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.event.GuiScreenEvent;

/**
 * Adds a non-intrusive "数据迁移" button on the main menu (including GTNH CustomMainMenu).
 */
public final class MenuHook {
    static final int MIGRATION_BUTTON_ID = 79021;

    @SubscribeEvent
    @SuppressWarnings("unchecked")
    public void onInitGui(GuiScreenEvent.InitGuiEvent.Post event) {
        if (!isMainMenu(event.gui)) return;
        for (Object obj : event.buttonList) {
            if (obj instanceof GuiButton && ((GuiButton) obj).field_146127_k == MIGRATION_BUTTON_ID) {
                return;
            }
        }
        event.buttonList.add(new GuiButton(
            MIGRATION_BUTTON_ID,
            event.gui.field_146294_l - 74,
            8,
            66,
            20,
            "数据迁移"
        ));
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Post event) {
        if (event.button != null && event.button.field_146127_k == MIGRATION_BUTTON_ID && isMainMenu(event.gui)) {
            Minecraft.func_71410_x().func_147108_a(new MigrationScreen(event.gui));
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
                    Object name = nameField.get(cfg);
                    return "mainmenu".equals(name);
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return false;
    }
}
