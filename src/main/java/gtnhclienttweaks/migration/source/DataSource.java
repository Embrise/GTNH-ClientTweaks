package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/**
 * Unified read abstraction over a launcher .minecraft directory or exported migration .zip archive.
 */
public interface DataSource extends Closeable {
    String displayName();
    String subtitle();
    default boolean exists(String path) { return exists(path, ignored -> {}); }
    boolean exists(String path, Consumer<String> unreadable);
    List<String> listChildren(String dir, Consumer<String> unreadable);
    List<String> listFilesRecursive(String dir, Consumer<String> unreadable);
    /** Enumerate directory children only; regular files are not malformed directories. */
    List<String> listDirectories(String dir, Consumer<String> unreadable);

    default void transfer(String path, java.io.OutputStream out, byte[] buffer) throws IOException {
        try (OpenedFile file = openObserved(path)) {
            file.transfer(path, out, buffer, null);
        }
    }

    /** A newly guarded file stream and the attributes from that same opening, never preview metadata. */
    final class OpenedFile implements Closeable {
        public final InputStream input;
        public final long size, modified;
        private final long crc;

        OpenedFile(InputStream input, long size, long modified) {
            this(input, size, modified, -1);
        }

        OpenedFile(InputStream input, long size, long modified, long crc) {
            this.input = input;
            this.size = size;
            this.modified = modified;
            this.crc = crc;
        }

        /** Compare the exact fresh opening against an immutable preview stamp without another stat. */
        public boolean matchesStamp(List<Long> stamp) {
            if (stamp == null || stamp.size() != (crc >= 0 ? 3 : 2)
                    || size != stamp.get(0) || modified != stamp.get(1)) return false;
            return crc < 0 || crc == stamp.get(2);
        }

        /** Read bounded native data, preserving ZIP's per-read integrity check. */
        public byte[] read() throws IOException {
            byte[] bytes = gtnhclienttweaks.codec.BoundedInput.read(input, size);
            if (crc >= 0) {
                CRC32 actual = new CRC32();
                actual.update(bytes, 0, bytes.length);
                if (actual.getValue() != crc) throw DataSource.invalid();
            }
            return bytes;
        }

        public void transfer(String path, java.io.OutputStream out, byte[] buffer,
                MigrationProgress.Listener progress) throws IOException {
            long count = 0, next = 16L << 20;
            CRC32 actual = crc >= 0 ? new CRC32() : null;
            int totalKb = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, size >> 10));
            int n;
            while ((n = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                if ((count += n) > size) throw DataSource.invalid();
                if (actual != null) actual.update(buffer, 0, n);
                out.write(buffer, 0, n);
                if (progress != null && count >= next) {
                    int currentKb = (int) Math.min(totalKb, count >> 10);
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.bytes",
                        count >> 20, size >> 20, path.substring(path.lastIndexOf('/') + 1)), currentKb, totalKb);
                    next = count + (16L << 20);
                }
            }
            if (count != size || (actual != null && actual.getValue() != crc)) throw DataSource.invalid();
        }

        public void close() throws IOException { input.close(); }
    }

    OpenedFile openObserved(String path) throws IOException;

    /** Only for the current read-only scan. Execution uses fresh file stamps instead. */
    default List<Long> observedFileStamp(String path) throws IOException { return fileStamp(path); }

    /** Complete source metadata; a directory source must fail on unreadable subtrees. */
    Map<String, List<Long>> completeTreeStamps(String dir) throws IOException;

    /** A fresh metadata sweep, not a read/write permission or a reusable preview cache. */
    default Map<String, List<Long>> freshStamps(Iterable<String> paths) throws IOException {
        Map<String, List<Long>> result = new LinkedHashMap<>();
        for (String path : paths) {
            MigrationProgress.checkCancelled();
            result.put(path, fileStamp(path));
        }
        return result;
    }

    /** Stamp the observed file; archive entries additionally carry their CRC. */
    List<Long> fileStamp(String path) throws IOException;

    default byte[] readFile(String path) throws IOException {
        try (OpenedFile file = openObserved(path)) {
            return file.read();
        }
    }

    default boolean isSameRoot(Path target) { return false; }
    default Object modSnapshot() { return null; }
    default String sourceInstance() { return ""; }
    default String modpackVersion() { return ""; }
    default DiscoveredSource description() {
        return DiscoveredSource.directory(localRoot(), displayName(), subtitle(), modpackVersion(), 0);
    }

    default boolean isArchive() { return false; }
    default Path localRoot() { return null; }
    default void verifyContents(MigrationProgress.Listener progress) throws IOException {}

    static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.ds.invalidPack"));
    }

    /** Portable native path names, shared with export naming. */
    static boolean portablePathSegment(String part) {
        if (part == null || part.isEmpty() || ".".equals(part) || "..".equals(part)
                || part.endsWith(" ") || part.endsWith(".")) return false;
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0) return false;
        }
        int dot = part.indexOf('.');
        String device = (dot < 0 ? part : part.substring(0, dot)).trim();
        return !device.matches("(?i)CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[1-9¹²³]|LPT[1-9¹²³]");
    }

    static String validateZipPath(String rawName) throws IOException {
        if (rawName == null) throw new IOException("Null zip entry name");
        String s = rawName.replace('\\', '/');
        if (s.startsWith("/") || (s.length() >= 2 && s.charAt(1) == ':')) {
            throw new IOException("Unsafe absolute zip entry: " + rawName);
        }
        String[] parts = s.split("/");
        List<String> clean = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if (!portablePathSegment(part)) throw DataSource.invalid();
            clean.add(part);
        }
        return String.join("/", clean);
    }

    /** Open exactly the path already checked by the preview, even for nested launcher layouts. */
    static DataSource openResolved(Path resolved) throws IOException {
        if (Files.isRegularFile(resolved) && resolved.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            return new ZipDataSource(resolved);
        }
        if (Files.isDirectory(resolved)) {
            String label = SourceInfo.readGameInstanceName(resolved);
            return LegacySettingsSource.open(resolved, label);
        }
        throw new IOException(L10n.tr("gtnhclienttweaks.migration.ds.invalidSource", resolved));
    }

    static Path resolveSourcePath(Path rawInput) {
        if (rawInput == null) throw new IllegalArgumentException(L10n.tr("gtnhclienttweaks.migration.ds.emptyPath"));
        Path p = rawInput.toAbsolutePath().normalize();
        if (Files.isRegularFile(p) || !Files.isDirectory(p) || hasMigratableMarker(p)) return p;
        Path dotMc = p.resolve(".minecraft");
        if (Files.isDirectory(dotMc)) return dotMc;
        Path mc = p.resolve("minecraft");
        if (Files.isDirectory(mc)) return mc;
        return p;
    }

    static boolean hasMigratableMarker(Path dir) {
        return Files.isRegularFile(dir.resolve("options.txt"))
            || Files.isRegularFile(dir.resolve(ConfigStore.FILE))
            || Files.isDirectory(dir.resolve("visualprospecting"))
            || Files.isDirectory(dir.resolve("journeymap/data"))
            || Files.isDirectory(dir.resolve("TCNodeTracker"))
            || Files.isDirectory(dir.resolve("saves"))
            || Files.isRegularFile(dir.resolve("servers.dat"));
    }

    static String normalizeRel(String relPath) {
        String s = relPath == null ? "" : relPath.replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
