package gtnhclienttweaks;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;

public final class Scale {
    private static final int MIN_WIDTH = 1120, MIN_HEIGHT = 840;
    private static volatile int extra = read();

    private static int read() {
        try {
            String value = Plugin.readSettings().getProperty("scale","3.0").trim();
            for (int i = 0; i <= 1; i++)
                if (Double.toString(3 + i / 2.0).equals(value)) return i;
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[GTNH-ClientTweaks] " + e);
        }
        return 0;
    }

    private static void save(int next) throws IOException {
        Properties settings = Plugin.readSettings();
        settings.setProperty("scale", Double.toString(3 + next / 2.0));
        write(settings);
    }

    static void write(Properties settings) throws IOException {
        Path tmp = Files.createTempFile(Plugin.CONFIG.getParent(), "clienttweaks", ".tmp");
        try {
            try (java.io.Writer writer = Files.newBufferedWriter(tmp)) {
                settings.store(writer, "GTNH-ClientTweaks");
            }
            Files.move(tmp, Plugin.CONFIG, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // Slider position 4 is the only extra stop. Vanilla only sees integers.
    public static int position(int base) {
        return base < 3 ? base : base == 3 ? 3 + extra : base + 1;
    }

    public static int select(int position) {
        int next = position == 4 ? 1 : 0;
        if (next != extra) {
            extra = next;
            try {
                save(next);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("[GTNH-ClientTweaks] Cannot save scale: " + e);
            }
        }
        return position < 4 ? position : position - 1;
    }

    public static String label(String original, int position) {
        if (position <= 3) return original;
        if (position == 4) return "3.5x";
        return (position - 1) + "x";
    }

    private static boolean fits(int width, int height) {
        return width >= MIN_WIDTH && height >= MIN_HEIGHT;
    }

    public static int maximum(int base, int width, int height) {
        if (base >= 4) return base + 1;
        return fits(width, height) ? 4 : 3;
    }

    // Store the actual divisor per ScaledResolution in quarter units.
    public static int quarters(double vanilla, int setting, int width, int height) {
        int q = (int)vanilla * 4;
        if (vanilla != 3 || setting != 3) return q;
        return extra == 1 && fits(width, height) ? GuiPixels.HALF_STEP : q;
    }

    // Keep edge samples inside each atlas tile when a texel boundary falls on a pixel centre.
    public static float inset(float uv, float direction) {
        if (extra == 0) return uv;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.func_71410_x();
        if (mc == null || mc.field_71474_y == null || quarters(3, mc.field_71474_y.field_74335_Z,
                mc.field_71443_c, mc.field_71440_d) != GuiPixels.HALF_STEP) return uv;
        return uv + direction * (0.04f/256f);
    }
}
