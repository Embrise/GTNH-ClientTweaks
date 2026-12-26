package net.minecraft.client;
import net.minecraft.client.settings.GameSettings;
public class Minecraft {
    public java.io.File field_71412_D = new java.io.File(".");
    public net.minecraft.client.multiplayer.WorldClient field_71441_e;
    private static final Minecraft INSTANCE = new Minecraft();
    public static Minecraft func_71410_x() { return INSTANCE; }
    public int field_71443_c = 2560, field_71440_d = 1440;
    public GameSettings field_71474_y = new GameSettings();
    public net.minecraft.client.gui.GuiScreen field_71462_r;
    public int screenChanges;
    public int shutdowns;
    public void func_71400_g() {
        if (field_71441_e != null && field_71441_e.disconnects != 1)
            throw new AssertionError("Disconnect once before shutdown");
        shutdowns++;
    }
    public void func_147108_a(net.minecraft.client.gui.GuiScreen screen) { field_71462_r = screen; screenChanges++; }
    public boolean func_152349_b() { return false; }
    public net.minecraft.util.Session func_110432_I() { return new net.minecraft.util.Session(); }
}
