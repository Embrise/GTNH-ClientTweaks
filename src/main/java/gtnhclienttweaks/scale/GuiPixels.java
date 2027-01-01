package gtnhclienttweaks.scale;

import net.minecraft.client.Minecraft;

/** Physical coordinates for the renderer hooks. One unit is 0.5x, e.g. five units = 2.5x. */
public final class GuiPixels {
    private GuiPixels() {}

    static boolean fractional(int units) { return units % 2 != 0; }
    public static float factor(int units) { return units * 0.5f; }

    // Some mods cache Minecraft's integer instead of keeping the scaled resolution.
    public static int current(int base) {
        if (base < 2) return 2 * base;
        Minecraft mc = Minecraft.getMinecraft();
        return Scale.halves(base, mc.gameSettings.guiScale, mc.displayWidth, mc.displayHeight);
    }

    // Apply the same 1/8 physical pixel bias at both projection limits.
    public static double limit(double edge, int units) {
        return fractional(units) ? edge - 0.125 / factor(units) : edge;
    }

    public static int outputWidth(int logical, int units) {
        return fractional(units) ? Minecraft.getMinecraft().displayWidth : pixels(logical, units);
    }

    public static int outputHeight(int logical, int units) {
        return fractional(units) ? Minecraft.getMinecraft().displayHeight : pixels(logical, units);
    }

    // Round each edge once, including negative coordinates. Adjacent rectangles then have no seam.
    public static int pixels(int edge, int units) {
        return (int) Math.round(edge * (double) units / 2);
    }

    public static int span(int length, int units, int start) {
        return pixels(start + length, units) - pixels(start, units);
    }

    public static int spanEndingAt(int length, int units, int end) {
        return span(length, units, end - length);
    }

    // GL counts up from the bottom. A mod may have subtracted from the rounded-up GUI height.
    static int bottomEdge(int y, int units, int displayHeight) {
        int logicalHeight = (int) Math.ceil(displayHeight / (double) factor(units));
        return displayHeight - pixels(logicalHeight - y, units);
    }

    public static int fromBottom(int y, int units) {
        return fractional(units) ? bottomEdge(y, units, Minecraft.getMinecraft().displayHeight) : pixels(y, units);
    }

    public static int bottomSpan(int length, int units, int y) {
        return fromBottom(y + length, units) - fromBottom(y, units);
    }

    public static int exactBottom(double original, int units, int end) {
        return fractional(units) ? Minecraft.getMinecraft().displayHeight - pixels(end, units)
                : (int) (original * factor(units));
    }

    public static int bottom(int original, int units, int top, int height) {
        return fractional(units) ? Minecraft.getMinecraft().displayHeight - pixels(top + height, units)
                : pixels(original, units);
    }
}
