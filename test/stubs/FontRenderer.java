package net.minecraft.client.gui;

public class FontRenderer {
    public final java.util.Map<String, Integer> colors = new java.util.HashMap<>();
    public final java.util.Map<String, int[]> positions = new java.util.HashMap<>();
    public final java.util.List<String> drawn = new java.util.ArrayList<>();
    public final java.util.Map<Integer, Integer> lineX = new java.util.HashMap<>();
    public final java.util.Map<Integer, String> lines = new java.util.LinkedHashMap<Integer, String>() {
        @Override
        public void clear() {
            super.clear();
            drawn.clear();
            colors.clear();
            positions.clear();
            lineX.clear();
        }
    };

    public String func_78269_a(String text, int width) {
        return text.substring(0, Math.min(text.length(), width / 9));
    }

    public int func_78261_a(String text, int x, int y, int color) {
        drawn.add(text);
        colors.put(text, color);
        positions.put(text, new int[]{x, y});
        lines.put(y, text);
        lineX.put(y, x);
        return x + func_78256_a(text);
    }

    public int func_78256_a(String text) {
        return text.length() * 9;
    }

    public java.util.List<String> func_78271_c(String text, int width) {
        return java.util.Collections.singletonList(text);
    }
}
