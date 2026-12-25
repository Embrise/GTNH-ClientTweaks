package gtnhclienttweaks.scale;

import gtnhclienttweaks.config.ConfigStore;
import java.io.IOException;

public final class Scale {
    // Zero means integer scaling. Otherwise store the integer below the selected half step.
    private static volatile int halfBase = read();

    private static int read() {
        try {
            String value = ConfigStore.scale(ConfigStore.load());
            if (value.endsWith(".5")) return Integer.parseInt(value.substring(0, value.length() - 2));
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[GTNH-ClientTweaks] " + e);
        }
        return 0;
    }

    // Slider: Auto, 1, 2, 2.5, 3, 3.5, 4, ...
    public static int position(int base) {
        return base < 2 ? base : 2 * base - 2 + (halfBase == base ? 1 : 0);
    }

    private static int integerBase(int position) {
        return position <= 2 ? position : position / 2 + 1;
    }

    private static boolean halfStep(int position) {
        return position >= 3 && position % 2 == 1;
    }

    public static int select(int position, int previousBase) {
        int base = integerBase(position);
        int next = halfStep(position) ? base : 0;
        if (next != halfBase) {
            try {
                ConfigStore.saveScale(next == 0 ? "3.0" : next + ".5");
                halfBase = next;
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("[GTNH-ClientTweaks] Cannot save scale: " + e);
                // The vanilla integer field and the persisted half step form one effective scale.
                return previousBase;
            }
        }
        return base;
    }

    public static String label(String original, int position) {
        if (position <= 2) return original;
        return integerBase(position) + (halfStep(position) ? ".5x" : "x");
    }

    private static boolean fits(int base, int width, int height) {
        return width >= 320 * base + 160 && height >= 240 * base + 120;
    }

    public static int maximum(int base, int width, int height) {
        // Preserve Angelica's integer range even when the window is too small for 3x.
        if (base < 2) return base;
        return 2 * base - 2 + (fits(base, width, height) ? 1 : 0);
    }

    public static int quarters(double vanilla, int setting, int width, int height) {
        int q = (int)vanilla * 4;
        int base = halfBase;
        return base != 0 && vanilla == base && setting == base && fits(base, width, height) ? q + 2 : q;
    }

    // Keep edge samples inside each atlas tile when a texel boundary falls on a pixel centre.
    public static float inset(float uv, float direction) {
        int base = halfBase;
        if (base == 0) return uv;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.func_71410_x();
        if (mc == null || mc.field_71474_y == null || quarters(base, mc.field_71474_y.field_74335_Z,
                mc.field_71443_c, mc.field_71440_d) != base * 4 + 2) return uv;
        return uv + direction * (0.04f/256f);
    }
}
