package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.codec.MiniJson;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

public final class JourneyMap {
    private JourneyMap() {}

    private static final Pattern JM_WORLD_ID_PATTERN = Pattern.compile(
        "_([0-9a-fA-F]{8}~[0-9a-fA-F]{4}~[0-9a-fA-F]{4}~[0-9a-fA-F]{4}~[0-9a-fA-F]{12})$"
    );


    public static String extractJmWorldId(String folderName) {
        if (folderName == null) return null;
        Matcher m = JM_WORLD_ID_PATTERN.matcher(folderName);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    public static String waypointDedupKey(byte[] jsonBytes, String fallbackName) {
        try {
            String text = new String(jsonBytes, StandardCharsets.UTF_8);
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(text));
            if (obj == null || !obj.containsKey("x") || !obj.containsKey("y") || !obj.containsKey("z")) {
                return "file:" + fallbackName;
            }
            String name = MiniJson.asString(obj.get("name"), fallbackName);
            int x = MiniJson.asInt(obj.get("x"), 0);
            int y = MiniJson.asInt(obj.get("y"), 0);
            int z = MiniJson.asInt(obj.get("z"), 0);
            List<Integer> dims = new ArrayList<>();
            List<Object> rawDims = MiniJson.asArray(obj.get("dimensions"));
            if (rawDims != null) {
                for (Object d : rawDims) {
                    if (d instanceof Number) dims.add(((Number) d).intValue());
                }
                Collections.sort(dims);
            }
            return "wp:" + name + "@" + x + "," + y + "," + z + ":" + dims;
        } catch (RuntimeException e) {
            return "file:" + fallbackName;
        }
    }

    /**
     * Merges source JourneyMap tile PNG into destination PNG.
     * Returns srcPng when dstPng is null, new PNG bytes when transparent pixels in dst were filled,
     * or null when dst already covers all non-transparent pixels or cannot be safely merged.
     */
    public static byte[] mergeJmTilePng(byte[] srcPng, byte[] dstPng) throws IOException {
        if (dstPng == null) return srcPng;
        BufferedImage srcImg = readTile(srcPng);
        BufferedImage dstImg = readTile(dstPng);
        if (srcImg == null || dstImg == null) return null;
        int w = dstImg.getWidth();
        int h = dstImg.getHeight();
        if (w <= 0 || h <= 0 || srcImg.getWidth() != w || srcImg.getHeight() != h) return null;

        BufferedImage srcArgb = toArgb(srcImg);
        BufferedImage dstArgb = toArgb(dstImg);
        int[] srcPixels = srcArgb.getRGB(0, 0, w, h, null, 0, w);
        int[] dstPixels = dstArgb.getRGB(0, 0, w, h, null, 0, w);

        boolean modified = false;
        for (int i = 0; i < dstPixels.length; i++) {
            int dstAlpha = (dstPixels[i] >>> 24) & 0xff;
            if (dstAlpha == 0) {
                int srcAlpha = (srcPixels[i] >>> 24) & 0xff;
                if (srcAlpha > 0) {
                    dstPixels[i] = srcPixels[i];
                    modified = true;
                }
            }
        }
        if (!modified) return null;

        dstArgb.setRGB(0, 0, w, h, dstPixels, 0, w);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (!ImageIO.write(dstArgb, "png", baos)) {
            return null;
        }
        return baos.toByteArray();
    }

    private static BufferedImage readTile(byte[] bytes) throws IOException {
        try (MemoryCacheImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            java.util.Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > 4096 || height > 4096 || (long) width * height > 4_194_304L)
                    throw new IOException("JourneyMap tile exceeds safe decode dimensions");
                return reader.read(0);
            } finally { reader.dispose(); }
        }
    }

    private static BufferedImage toArgb(BufferedImage img) {
        if (img.getType() == BufferedImage.TYPE_INT_ARGB) return img;
        BufferedImage copy = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        try {
            g.drawImage(img, 0, 0, null);
        } finally {
            g.dispose();
        }
        return copy;
    }
}
