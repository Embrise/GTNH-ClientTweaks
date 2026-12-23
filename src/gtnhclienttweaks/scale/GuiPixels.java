package gtnhclienttweaks.scale;

import net.minecraft.client.Minecraft;

/** Conversion between GUI units and physical pixels. q is four times the actual scale. */
public final class GuiPixels {
    private static boolean halfStep(int q) { return q == 10 || q == 14; }
    private static final double BIAS = 0.125;

    private GuiPixels() {}

    // Shift both limits equally. A 1/8 physical pixel bias keeps half-pixel
    // texel boundaries off fragment centres without changing the projection span.
    public static double limit(double edge, int q) {
        return halfStep(q) ? edge - BIAS / factor(q) : edge;
    }

    public static int outputWidth(int logical, int q) {
        return halfStep(q) ? Minecraft.func_71410_x().field_71443_c : pixels(logical, q);
    }

    public static int outputHeight(int logical, int q) {
        return halfStep(q) ? Minecraft.func_71410_x().field_71440_d : pixels(logical, q);
    }

    public static int pixels(int coord, int q) {
        return halfStep(q) ? Math.round(coord * factor(q)) : coord * (q / 4);
    }

    public static int span(int length, int q, int start) {
        return pixels(start + length, q) - pixels(start, q);
    }

    // Some renderers cache the vanilla integer or recompute it from GameSettings.
    public static int current(int scale) {
        if (scale != 2 && scale != 3) return scale * 4;
        Minecraft mc = Minecraft.func_71410_x();
        return Scale.quarters(scale, mc.field_71474_y.field_74335_Z, mc.field_71443_c, mc.field_71440_d);
    }

    public static int spanEndingAt(int length, int q, int end) {
        return span(length, q, end - length);
    }

    // A bottom-up logical Y was computed from ceil(displayHeight / scale).
    public static int fromBottom(int y, int q) {
        if (!halfStep(q)) return pixels(y, q);
        int h = Minecraft.func_71410_x().field_71440_d;
        return h - pixels((int)Math.ceil(h / (double)factor(q)) - y, q);
    }

    public static int bottomSpan(int length, int q, int y) {
        return fromBottom(y + length, q) - fromBottom(y, q);
    }

    public static int exactBottom(double original, int q, int end) {
        return halfStep(q) ? Minecraft.func_71410_x().field_71440_d - pixels(end, q)
                : (int)(original * factor(q));
    }

    public static int bottom(int original, int q, int top, int height) {
        return halfStep(q) ? Minecraft.func_71410_x().field_71440_d - pixels(top + height, q) : pixels(original, q);
    }

    public static float factor(int q) { return q / 4f; }
}
