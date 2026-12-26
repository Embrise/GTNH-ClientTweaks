package net.minecraft.client.gui;
public class GuiScreen extends Gui {
    public int field_146294_l, field_146295_m;
    public final net.minecraft.client.Minecraft field_146297_k = net.minecraft.client.Minecraft.func_71410_x();
    // Vanilla assigns its font on resolution setup; tests may supply realistic proportional metrics.
    public FontRenderer field_146289_q = new FontRenderer();
    public final java.util.List<GuiButton> field_146292_n = new java.util.ArrayList<>();
    protected void func_146284_a(GuiButton b) {}

    // 1.7.10 iterates the live list, including buttons added by an earlier callback.
    protected void func_73864_a(int x, int y, int button) {
        if (button != 0) return;
        for (int i = 0; i < field_146292_n.size(); i++) {
            GuiButton b = field_146292_n.get(i);
            if (b.field_146124_l && b.field_146125_m
                    && x >= b.field_146128_h && x < b.field_146128_h + b.field_146120_f
                    && y >= b.field_146129_i && y < b.field_146129_i + b.field_146121_g) {
                func_146284_a(b);
            }
        }
    }

    public void clickCenter(GuiButton b) {
        func_73864_a(b.field_146128_h + b.field_146120_f / 2, b.field_146129_i + b.field_146121_g / 2, 0);
    }

    public java.util.List<String> tooltip;
    protected void func_146283_a(java.util.List<String> text, int x, int y) { tooltip = text; }
    public void func_146276_q_() {}
    public void func_146281_b() {}
    public void func_73876_c() {}
    public void func_73863_a(int x, int y, float dt) {
        for (GuiButton b : field_146292_n) b.func_146112_a(field_146297_k, x, y);
    }
    public static java.util.List<int[]> rectangles;
    public static void func_73734_a(int x, int y, int right, int bottom, int color) {
        if (rectangles != null) rectangles.add(new int[]{x, y, right, bottom, color});
    }
    public void func_146269_k() {
        if (org.lwjgl.input.Mouse.event != 0) func_146274_d();
    }
    public void func_146274_d() {}
    protected void func_73869_a(char ch, int key) {}
    protected void func_146286_b(int x, int y, int button) {}
    protected void func_146273_a(int x, int y, int button, long held) {}
}
