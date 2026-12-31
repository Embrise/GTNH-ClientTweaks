package gtnhclienttweaks;

import gtnhclienttweaks.common.BuildVersion;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import gtnhclienttweaks.ui.MenuHook;
import gtnhclienttweaks.update.UpdateManager;
import net.minecraftforge.common.MinecraftForge;

@Mod(modid = "gtnhclienttweaks", name = "GTNH-ClientTweaks", version = BuildVersion.VALUE,
     guiFactory = "gtnhclienttweaks.ui.SettingsFactory", acceptedMinecraftVersions = "[1.7.10]", acceptableRemoteVersions = "*")
public final class ClientTweaks {
    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (event.getSide().isClient()) {
            MenuHook menus = new MenuHook();
            MinecraftForge.EVENT_BUS.register(menus);
            ClientRegistry.registerKeyBinding(menus.openSettings);
            FMLCommonHandler.instance().bus().register(menus);
            UpdateManager.initClient(Plugin.class);
        }
    }
}
