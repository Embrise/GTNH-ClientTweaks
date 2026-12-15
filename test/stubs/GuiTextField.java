package net.minecraft.client.gui;

public class GuiTextField {
    public int xPos, yPos, width, height;
    private int maxLength = 32;
    private String text = "";
    private boolean focused;

    public GuiTextField() {}

    public GuiTextField(FontRenderer font, int x, int y, int width, int height) {
        this.xPos = x;
        this.yPos = y;
        this.width = width;
        this.height = height;
    }

    public void func_146203_f(int maxLength) {
        this.maxLength = Math.max(0, maxLength);
        if (text.length() > this.maxLength) {
            text = text.substring(0, this.maxLength);
        }
    }

    public void func_146180_a(String value) {
        String s = value == null ? "" : value;
        text = s.length() > maxLength ? s.substring(0, maxLength) : s;
    }

    public String func_146179_b() {
        return text;
    }

    public void func_146192_a(int x, int y, int button) {
        if (button == 0) {
            focused = x >= xPos && x < xPos + width && y >= yPos && y < yPos + height;
        }
    }

    public boolean func_146206_l() {
        return focused;
    }

    public void func_146195_b(boolean focused) {
        this.focused = focused;
    }

    public boolean func_146201_a(char key, int code) {
        if (!focused) return false;
        if (code == 14) {
            if (!text.isEmpty()) text = text.substring(0, text.length() - 1);
            return true;
        }
        if (key >= 32 && key != 127 && text.length() < maxLength) {
            text += key;
            return true;
        }
        return true;
    }

    public void func_146194_f() {}
}
