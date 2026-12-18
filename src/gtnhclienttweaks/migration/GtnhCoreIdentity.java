package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.MiniJson;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Read just the selected candidate JAR's Forge metadata, not its classes or other entries. */
final class GtnhCoreIdentity {
    enum State { MATCH, NO_MATCH, UNVERIFIED }

    private static final String METADATA = "mcmod.info";
    private static final int MAX_METADATA = 64 * 1024;
    private static final int MAX_ENTRIES = 65_536;
    static final long MAX_ARCHIVE_BYTES = 256L * 1024 * 1024;

    private GtnhCoreIdentity() {}

    static State probe(Path file) {
        MigrationProgress.checkCancelled();
        try {
            BasicFileAttributes attrs =
                Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther()
                    || attrs.size() > MAX_ARCHIVE_BYTES) return State.UNVERIFIED;
            try (ZipFile jar = new ZipFile(file.toFile())) {
                if (jar.size() > MAX_ENTRIES) return State.UNVERIFIED;
                ZipEntry metadata = null;
                // Match the root entry exactly and refuse ambiguous duplicate metadata.
                for (Enumeration<? extends ZipEntry> entries = jar.entries(); entries.hasMoreElements();) {
                    MigrationProgress.checkCancelled();
                    ZipEntry entry = entries.nextElement();
                    if (!METADATA.equals(entry.getName())) continue;
                    if (metadata != null) return State.UNVERIFIED;
                    metadata = entry;
                }
                if (metadata == null) return State.NO_MATCH;
                if (!bounded(metadata.getSize()) || !bounded(metadata.getCompressedSize())) return State.UNVERIFIED;
                try (InputStream in = jar.getInputStream(metadata)) {
                    if (in == null) return State.UNVERIFIED;
                    return identify(readMetadata(in, metadata));
                }
            }
        } catch (IOException | IllegalArgumentException | SecurityException failure) {
            // Broken, ambiguous or inaccessible evidence must not be mistaken for a negative.
            return State.UNVERIFIED;
        }
    }

    private static boolean bounded(long size) {
        return size >= 0 && size <= MAX_METADATA;
    }

    private static String readMetadata(InputStream in, ZipEntry metadata) throws IOException {
        int expected = (int) metadata.getSize();
        byte[] chunk = new byte[4096];
        ByteArrayOutputStream data = new ByteArrayOutputStream(expected);
        CRC32 crc = new CRC32();
        while (true) {
            MigrationProgress.checkCancelled();
            int count = in.read(chunk, 0, Math.min(chunk.length, expected - data.size() + 1));
            if (count < 0) break;
            if (count > expected - data.size()) throw new IOException("Forge metadata exceeds its declared size");
            data.write(chunk, 0, count);
            crc.update(chunk, 0, count);
        }
        if (data.size() != expected || crc.getValue() != metadata.getCrc()) {
            throw new IOException("Forge metadata integrity check failed");
        }
        MigrationProgress.checkCancelled();
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data.toByteArray())).toString();
    }

    private static State identify(String data) {
        Object parsed = MiniJson.parseMetadata(data);
        Map<String, Object> envelope = MiniJson.asObject(parsed);
        List<Object> mods = MiniJson.asArray(envelope == null ? parsed : envelope.get("modList"));
        if (mods == null) return State.UNVERIFIED;
        State identity = State.NO_MATCH;
        boolean seenCore = false;
        for (Object mod : mods) {
            MigrationProgress.checkCancelled();
            Map<String, Object> fields = MiniJson.asObject(mod);
            if (fields == null || !(fields.get("modid") instanceof String)) return State.UNVERIFIED;
            if (!"dreamcraft".equals(fields.get("modid"))) continue;
            if (seenCore || !(fields.get("name") instanceof String)) return State.UNVERIFIED;
            seenCore = true;
            if ("GT: New Horizons".equals(fields.get("name"))) identity = State.MATCH;
        }
        return identity;
    }
}
