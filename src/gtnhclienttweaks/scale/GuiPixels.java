package gtnhclienttweaks.scale;

import net.minecraft.client.Minecraft;

/** Conversion between GUI units and physical pixels. q is four times the actual scale. */
public final class GuiPixels {
    static final int HALF_STEP = 14;
    private static final double BIAS = 0.125;

    private GuiPixels() {}

    // Shift both limits equally. A 1/8 physical pixel bias keeps half-pixel
    // texel boundaries off fragment centres without changing the projection span.
    public static double limit(double edge, int q) {
        return q == HALF_STEP ? edge - BIAS / factor(q) : edge;
    }

    public static int outputWidth(int logical, int q) {
        return q == HALF_STEP ? Minecraft.func_71410_x().field_71443_c : pixels(logical, q);
    }

    public static int outputHeight(int logical, int q) {
        return q == HALF_STEP ? Minecraft.func_71410_x().field_71440_d : pixels(logical, q);
    }

    public static int pixels(int coord, int q) {
        return q == HALF_STEP ? Math.round(coord * factor(q)) : coord * (q / 4);
    }

    public static int span(int length, int q, int start) {
        return pixels(start + length, q) - pixels(start, q);
    }

    public static int bottom(int original, int q, int top, int height) {
        return q == HALF_STEP ? Minecraft.func_71410_x().field_71440_d - pixels(top + height, q) : pixels(original, q);
    }

    public static float factor(int q) { return q / 4f; }
}
