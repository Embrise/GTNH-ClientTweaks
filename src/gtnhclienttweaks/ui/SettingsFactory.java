package gtnhclienttweaks.ui;

import cpw.mods.fml.client.IModGuiFactory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import java.util.Set;
import java.util.Collections;

public final class SettingsFactory implements IModGuiFactory {
    public void initialize(Minecraft mc) {}
    public Class<? extends GuiScreen> mainConfigGuiClass() { return SettingsScreen.class; }
    public Set<RuntimeOptionCategoryElement> runtimeGuiCategories() { return Collections.emptySet(); }
    public RuntimeOptionGuiHandler getHandlerFor(RuntimeOptionCategoryElement e) { return null; }
}
