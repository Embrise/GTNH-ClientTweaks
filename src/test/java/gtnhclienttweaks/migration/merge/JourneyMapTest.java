package gtnhclienttweaks.migration.merge;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class JourneyMapTest {
    @Test void onlyUnexploredPixelsAreFilledOnce() throws IOException {
        byte[] local = tile(0xff112233, 0x80112233, 0, 0);
        byte[] source = tile(0xff445566, 0xff445566, 0x80445566, 0);
        byte[] merged = JourneyMap.mergeJmTilePng(source, local);
        BufferedImage result = ImageIO.read(new ByteArrayInputStream(merged));
        assertArrayEquals(new int[]{0xff112233, 0x80112233, 0x80445566, 0},
            result.getRGB(0, 0, 4, 1, null, 0, 4));
        assertNull(JourneyMap.mergeJmTilePng(source, merged));
        assertNull(JourneyMap.mergeJmTilePng(tile(0xff112233), local));
        assertNull(JourneyMap.mergeJmTilePng(source, new byte[]{1, 2, 3}));
        assertArrayEquals(source, JourneyMap.mergeJmTilePng(source, null));
    }

    @Test void waypointIdentityIgnoresFileAndDimensionOrderButKeepsDistinctPlaces() {
        String json = "{\"name\":\"Home\",\"x\":-4,\"y\":64,\"z\":7,\"dimensions\":[2,-1]}";
        String key = JourneyMap.waypointDedupKey(json.getBytes(UTF_8), "a.json");
        assertEquals(key, JourneyMap.waypointDedupKey(json.replace("2,-1", "-1,2").getBytes(UTF_8), "b.json"));
        for (String other : new String[]{json.replace("Home", "Base"), json.replace("-4", "4"), json.replace("2,-1", "2")})
            assertNotEquals(key, JourneyMap.waypointDedupKey(other.getBytes(UTF_8), "a.json"));
        byte[] incomplete = "{\"x\":-4}".getBytes(UTF_8);
        assertNotEquals(JourneyMap.waypointDedupKey(incomplete, "a.json"),
            JourneyMap.waypointDedupKey(incomplete, "b.json"));
    }

    private static byte[] tile(int... pixels) throws IOException {
        BufferedImage tile = new BufferedImage(pixels.length, 1, BufferedImage.TYPE_INT_ARGB);
        tile.setRGB(0, 0, pixels.length, 1, pixels, 0, pixels.length);
        var bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(tile, "png", bytes));
        return bytes.toByteArray();
    }
}
