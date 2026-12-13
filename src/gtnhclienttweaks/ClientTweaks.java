package gtnhclienttweaks;

import cpw.mods.fml.common.Mod;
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
            MinecraftForge.EVENT_BUS.register(new MenuHook());
            UpdateManager.initClient();
        }
    }
}
