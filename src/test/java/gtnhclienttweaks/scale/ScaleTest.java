package gtnhclienttweaks.scale;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScaleTest {
    @Test void halfStepsRequireAnExplicitSettingAndRoomOnBothAxes() {
        assertEquals(2, Scale.maximum(2, 799, 600));
        assertEquals(2, Scale.maximum(2, 800, 599));
        assertEquals(3, Scale.maximum(2, 800, 600));
        assertEquals("2.5x", Scale.label("unused", 3));
        assertEquals("3x", Scale.label("unused", 4));
        assertEquals("Auto", Scale.label("Auto", 0));
        assertEquals(5, Scale.resolve(2, 2, 2, 800, 600));
        assertEquals(4, Scale.resolve(2, 0, 2, 800, 600));
        assertEquals(4, Scale.resolve(2, 2, 3, 800, 600));
        assertEquals(4, Scale.resolve(2, 2, 2, 799, 600));
        assertEquals(4, Scale.resolve(2, 2, 2, 800, 599));
        assertEquals(6, Scale.resolve(3, 2, 2, 1200, 960));
    }

    @Test void clippedRectanglesShareTheSameRoundedEdge() {
        assertEquals(5, GuiPixels.pixels(2, 5));
        assertEquals(-2, GuiPixels.pixels(-1, 5));
        for (int units = 4; units <= 13; units++) {
            for (int x = -5; x < 80; x++) {
                int width = GuiPixels.span(3, units, x);
                assertEquals(GuiPixels.pixels(x + 3, units) - GuiPixels.pixels(x, units), width);
                assertEquals(width, GuiPixels.spanEndingAt(3, units, x + 3));
                assertEquals(GuiPixels.span(6, units, x), width + GuiPixels.span(3, units, x + 3));
            }
        }
    }

    @Test void bottomUpScissorsUseTheActualFramebufferHeight() {
        for (int height = 600; height <= 605; height++) {
            int logical = (int) Math.ceil(height / 2.5);
            assertEquals(height, GuiPixels.bottomEdge(logical, 5, height));
            assertEquals(height - 3, GuiPixels.bottomEdge(logical - 1, 5, height));
        }
        assertEquals(50, GuiPixels.fromBottom(25, 4));
        assertEquals(40, GuiPixels.bottomSpan(20, 4, 5));
        assertEquals(32, GuiPixels.exactBottom(16.2, 4, 100));
    }
}
