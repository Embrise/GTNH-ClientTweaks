package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.migration.MigrationProgress;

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

/** Shared bounded Forge metadata reader. Never execute JAR code. */
public final class JarMetadata {
    private static final String METADATA = "mcmod.info";
    private static final int MAX_METADATA = 64 * 1024;
    private static final int MAX_ENTRIES = 65_536;
    public static final long MAX_ARCHIVE_BYTES = 256L * 1024 * 1024;

    private JarMetadata() {}

    /** Optional display data from one actual mcmod.info record, never used to identify a JAR. */
    public static final class Declaration {
        public final String id, name, version, authors, credits, description, url;

        Declaration(String id, Map<String, Object> mod) {
            this.id = id;
            name = field(mod, "name");
            version = field(mod, "version");
            String listedAuthors = authors(mod.get("authorList"));
            authors = listedAuthors.isEmpty() ? authors(mod.get("authors")) : listedAuthors;
            credits = field(mod, "credits");
            description = field(mod, "description");
            url = field(mod, "url");
        }

        public boolean hasFields() {
            return !name.isEmpty() || !version.isEmpty() || !authors.isEmpty() || !credits.isEmpty()
                || !description.isEmpty() || !url.isEmpty();
        }

        private static String field(Map<String, Object> mod, String key) {
            return MiniJson.asString(mod.get(key), "");
        }

        private static String authors(Object raw) {
            if (raw instanceof String) return (String) raw;
            List<Object> values = MiniJson.asArray(raw);
            if (values == null) return "";
            StringBuilder result = new StringBuilder();
            for (Object value : values) {
                if (!(value instanceof String) || ((String) value).isEmpty()) continue;
                if (result.length() > 0) result.append(", ");
                result.append((String) value);
            }
            return result.toString();
        }
    }

    public static List<Object> read(Path file) throws IOException {
        MigrationProgress.checkCancelled();
        BasicFileAttributes attrs =
            Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther()
                || attrs.size() > MAX_ARCHIVE_BYTES) throw new IOException("Invalid JAR metadata");
        try (ZipFile jar = new ZipFile(file.toFile())) {
            if (jar.size() > MAX_ENTRIES) throw new IOException("Invalid JAR metadata");
            ZipEntry metadata = null;
            // Match the root entry exactly and refuse ambiguous duplicate metadata.
            for (Enumeration<? extends ZipEntry> entries = jar.entries(); entries.hasMoreElements();) {
                MigrationProgress.checkCancelled();
                ZipEntry entry = entries.nextElement();
                if (!METADATA.equals(entry.getName())) continue;
                if (metadata != null) throw new IOException("Invalid JAR metadata");
                metadata = entry;
            }
            if (metadata == null) return java.util.Collections.emptyList();
            if (!bounded(metadata.getSize()) || !bounded(metadata.getCompressedSize())) throw new IOException("Invalid JAR metadata");
            try (InputStream in = jar.getInputStream(metadata)) {
                if (in == null) throw new IOException("Invalid JAR metadata");
                return parse(readMetadata(in, metadata));
            }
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

    private static List<Object> parse(String data) {
        if (data.startsWith("\uFEFF")) data = data.substring(1);
        Object parsed = MiniJson.parseForgeMetadata(data);
        Map<String, Object> envelope = MiniJson.asObject(parsed);
        List<Object> mods = MiniJson.asArray(envelope == null ? parsed : envelope.get("modList"));
        return mods;
    }
}
