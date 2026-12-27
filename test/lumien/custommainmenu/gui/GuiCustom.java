package lumien.custommainmenu.gui;

/** Exact-name stand-in only for menu recognition tests. */
public final class GuiCustom extends net.minecraft.client.gui.GuiScreen {
    public final Config guiConfig;
    public GuiCustom(String name) { guiConfig = new Config(name); }
    public static final class Config {
        public final String name;
        public Config(String name) { this.name = name; }
    }
}
