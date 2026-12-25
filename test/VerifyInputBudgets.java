import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.merge.JourneyMap;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.GZIPOutputStream;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

/** All fixtures are synthetic; huge declared lengths and dimensions must fail before allocation. */
public final class VerifyInputBudgets {
    private interface Checked { void run() throws Exception; }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void rejectsIo(Checked task) throws Exception {
        try { task.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected bounded native read to fail");
    }
    private static void rejectsJson(Checked task) throws Exception {
        try { task.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected bounded JSON parse to fail");
    }
    public static void run() throws Exception {
        check(java.util.Arrays.equals(new byte[]{1,2}, BoundedInput.read(new ByteArrayInputStream(new byte[]{1,2}), 2)));
        rejectsIo(() -> BoundedInput.read(new ByteArrayInputStream(new byte[0]), (long)BoundedInput.MAX_BYTES + 1));
        rejectsIo(() -> BoundedInput.read(new ByteArrayInputStream(new byte[]{1}), 2));
        rejectsIo(() -> BoundedInput.read(new ByteArrayInputStream(new byte[]{1,2}), 1));
        Path root = Files.createTempDirectory("ct-bounded-input");
        Path large = root.resolve("fixture.dat");
        try {
            try (RandomAccessFile file = new RandomAccessFile(large.toFile(), "rw")) {
                file.setLength((long)BoundedInput.MAX_BYTES + 1);
            }
            try (DataSource ds = new DataSource.DirDataSource(root, "Fixture", "")) {
                rejectsIo(() -> ds.readFile("fixture.dat"));
                try (InputStream in = ds.stream("fixture.dat")) {
                    check(in.read() == 0); // the same file remains eligible for streaming instead of array decoding
                }
            }
        } finally { Files.deleteIfExists(large); Files.deleteIfExists(root); }
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 150; i++) deep.append('[');
        deep.append('0');
        for (int i = 0; i < 150; i++) deep.append(']');
        rejectsJson(() -> MiniJson.parse(deep.toString()));
        rejectsJson(() -> MiniJson.parseMetadata(deep.toString()));
        check(MiniJson.asObject(MiniJson.parse("{\"native\":[1,2]}")) != null);
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bomb))) {
            out.writeByte(NbtIo.TAG_COMPOUND); out.writeUTF("");
            out.writeByte(NbtIo.TAG_LIST); out.writeUTF("many"); out.writeByte(NbtIo.TAG_BYTE);
            out.writeInt(Integer.MAX_VALUE); out.writeByte(NbtIo.TAG_END);
        }
        rejectsIo(() -> NbtIo.readAuto(bomb.toByteArray()));
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), "png", png);
        byte[] huge = png.toByteArray();
        ByteBuffer.wrap(huge).putInt(16, 100_000).putInt(20, 100_000);
        CRC32 crc = new CRC32(); crc.update(huge, 12, 17);
        ByteBuffer.wrap(huge).putInt(29, (int)crc.getValue());
        rejectsIo(() -> JourneyMap.mergeJmTilePng(huge, png.toByteArray()));
    }
}
