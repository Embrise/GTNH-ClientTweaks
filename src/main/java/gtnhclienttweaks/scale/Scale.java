package gtnhclienttweaks.scale;

import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.config.ConfigStore;
import java.io.IOException;
import net.minecraft.client.Minecraft;

/** Angelica uses slider positions. Minecraft still stores an integer. Rendering uses half units. */
public final class Scale {
    private static volatile int halfBase = Plugin.initialHalfBase();

    private Scale() {}

    // Auto, 1x, 2x, 2.5x, 3x, 3.5x, ...
    private static int position(int base, boolean half) {
        return base < 2 ? base : 2 * (base - 1) + (half ? 1 : 0);
    }

    public static int position(int base) {
        return position(base, base == halfBase);
    }

    private static int baseAt(int position) {
        return position < 2 ? position : 1 + position / 2;
    }

    private static boolean fractional(int position) {
        return position > 2 && position % 2 != 0;
    }

    public static int select(int position, int previousBase) {
        int base = baseAt(position);
        int selected = fractional(position) ? base : 0;
        if (selected == halfBase) return base;
        try {
            ConfigStore.edit(options -> options.withHalfBase(selected));
            halfBase = selected;
            return base;
        } catch (IOException | IllegalArgumentException e) {
            // Do not change Minecraft's integer if the other half of this setting could not be saved.
            System.err.println("[GTNH-ClientTweaks] Cannot save scale: " + e);
            return previousBase;
        }
    }

    public static String label(String original, int position) {
        return position <= 2 ? original : baseAt(position) + (fractional(position) ? ".5x" : "x");
    }

    private static boolean fitsHalf(int base, int width, int height) {
        return base >= 2 && width >= 320L * base + 160 && height >= 240L * base + 120;
    }

    public static int maximum(int base, int width, int height) {
        return position(base, fitsHalf(base, width, height));
    }

    // The raw option distinguishes Auto from an explicitly chosen integer.
    public static int halves(double vanilla, int option, int width, int height) {
        return resolve((int) vanilla, option, halfBase, width, height);
    }

    static int resolve(int vanilla, int option, int selected, int width, int height) {
        boolean half = vanilla == option && option == selected && fitsHalf(vanilla, width, height);
        return 2 * vanilla + (half ? 1 : 0);
    }

    // Keep edge samples inside each BetterQuesting atlas tile at half-pixel boundaries.
    public static float inset(float uv, float direction) {
        int base = halfBase;
        if (base == 0) return uv;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.gameSettings == null) return uv;
        int units = resolve(base, mc.gameSettings.guiScale, base, mc.displayWidth, mc.displayHeight);
        return GuiPixels.fractional(units) ? uv + direction * (0.04f / 256f) : uv;
    }
}
