package net.minecraft.client.gui;
public class GuiButton {
    public int field_146127_k, field_146128_h, field_146129_i, field_146120_f, field_146121_g;
    public String field_146126_j;
    public String lastDrawnLabel;
    public boolean field_146125_m = true;
    public boolean field_146124_l;
    protected boolean field_146123_n;
    public void func_146112_a(net.minecraft.client.Minecraft mc, int x, int y) { lastDrawnLabel = field_146126_j; }
    public GuiButton(int id, int x, int y, int width, int height, String label) {
        field_146126_j = label;
        field_146127_k = id;
        field_146128_h = x;
        field_146129_i = y;
        field_146120_f = width;
        field_146121_g = height;
    }
}
