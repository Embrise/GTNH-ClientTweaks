package gtnhclienttweaks.scale;

import gtnhclienttweaks.config.ConfigStore;
import java.io.IOException;
import java.nio.file.*;

public final class Scale {
    // Zero means integer scaling. Otherwise store the integer below the selected half step.
    private static volatile int halfBase = read();

    private static int read() {
        try {
            String value = ConfigStore.scale(ConfigStore.load());
            if ("2.5".equals(value)) return 2;
            if ("3.5".equals(value)) return 3;
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[GTNH-ClientTweaks] " + e);
        }
        return 0;
    }

    // Slider: Auto, 1, 2, 2.5, 3, 3.5, 4, ...
    public static int position(int base) {
        if (base == 2 || base == 3) return 2 * base - 2 + (halfBase == base ? 1 : 0);
        return base < 2 ? base : base + 2;
    }

    private static int integerBase(int position) {
        if (position <= 2) return position;
        return position <= 5 ? (position + 2) / 2 : position - 2;
    }

    public static int select(int position) {
        int base = integerBase(position);
        int next = position == 3 || position == 5 ? base : 0;
        if (next != halfBase) {
            try {
                ConfigStore.saveScale(next == 0 ? "3.0" : next + ".5");
                halfBase = next;
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("[GTNH-ClientTweaks] Cannot save scale: " + e);
            }
        }
        return base;
    }

    public static String label(String original, int position) {
        if (position <= 2) return original;
        return integerBase(position) + (position == 3 || position == 5 ? ".5x" : "x");
    }

    private static boolean fits(int base, int width, int height) {
        return width >= 320 * base + 160 && height >= 240 * base + 120;
    }

    public static int maximum(int base, int width, int height) {
        if (base >= 4) return base + 2;
        if (fits(3, width, height)) return 5;
        if (base >= 3) return 4;
        return fits(2, width, height) ? 3 : base;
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
