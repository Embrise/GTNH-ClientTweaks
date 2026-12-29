package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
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
    boolean exists(String relPath);
    default boolean exists(String path, Consumer<String> unreadable) { return exists(path); }
    List<String> listChildren(String relDir);
    List<String> listFilesRecursive(String relDir);
    default List<String> listChildren(String dir, Consumer<String> unreadable) {
        return listChildren(dir);
    }
    default List<String> listFilesRecursive(String dir, Consumer<String> unreadable) {
        return listFilesRecursive(dir);
    }
    /** Enumerate directory children only; regular files are not malformed directories. */
    default List<String> listDirectories(String dir, Consumer<String> unreadable) {
        return listChildren(dir, unreadable);
    }
    // Whole-world copies must fail on unreadable subtrees instead of silently losing chunks.
    default List<String> completeTree(String dir) throws IOException {
        return listFilesRecursive(dir);
    }

    default void transfer(String path, java.io.OutputStream out, byte[] buffer) throws IOException {
        transfer(path, out, buffer, null);
    }

    default void transfer(String path, java.io.OutputStream out, byte[] buffer,
            MigrationItem.ProgressListener progress) throws IOException {
        try (OpenedFile file = openObserved(path)) {
            file.transfer(path, out, buffer, progress);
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
                actual.update(bytes);
                if (actual.getValue() != crc) throw DataSource.invalid();
            }
            return bytes;
        }

        public void transfer(String path, java.io.OutputStream out, byte[] buffer,
                MigrationItem.ProgressListener progress) throws IOException {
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

    default OpenedFile openObserved(String path) throws IOException {
        List<Long> stamp = fileStamp(path);
        return new OpenedFile(stream(path), stamp.get(0), stamp.get(1));
    }

    /** Only for the current read-only scan. Execution uses fresh file stamps instead. */
    default List<Long> observedFileStamp(String path) throws IOException { return fileStamp(path); }

    default String observedCurrentStamp(String path) throws IOException { return currentStamp(path); }

    default Map<String, List<Long>> completeTreeStamps(String dir) throws IOException {
        Map<String, List<Long>> result = new LinkedHashMap<>();
        for (String file : completeTree(dir)) result.put(file, fileStamp(file));
        return result;
    }

    /** Read-only world preview. Directory sources may use trusted enumeration attributes. */
    default Map<String, List<Long>> previewTreeStamps(String dir) throws IOException {
        return completeTreeStamps(dir);
    }

    /** A fresh metadata sweep, not a read/write permission or a reusable preview cache. */
    default Map<String, String> freshStamps(Iterable<String> paths) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        for (String path : paths) {
            MigrationProgress.checkCancelled();
            result.put(path, currentStamp(path));
        }
        return result;
    }

    /** Stamp the observed file; archive entries additionally carry their CRC. */
    default List<Long> fileStamp(String path) throws IOException {
        return java.util.Arrays.asList(size(path), lastModified(path));
    }

    default String currentStamp(String path) throws IOException {
        return exists(path) + ":" + fileStamp(path);
    }

    /** Follow the explicitly selected root itself, never an internal link or junction. */
    static Path checkedPath(Path root, Path path) throws IOException {
        // The native Windows provider reports ordinary entries reliably with NOFOLLOW and resolves
        // junctions in toRealPath. Keep other providers on complete per-segment real-path checks.
        return checkedPath(root, path, true);
    }

    static boolean nativeWindows(Path root, Path path) {
        return java.io.File.separatorChar == '\\'
            && root.getFileSystem() == FileSystems.getDefault()
            && path.getFileSystem() == FileSystems.getDefault()
            && "sun.nio.fs.WindowsFileSystemProvider".equals(root.getFileSystem().provider().getClass().getName());
    }

    static Path checkedPath(Path root, Path path, boolean deepest) throws IOException {
        return checkedPath(root, path, deepest, null);
    }

    static Path checkedPath(Path root, Path path, boolean deepest, Path expectedRoot) throws IOException {
        root = root.toAbsolutePath().normalize();
        path = path.toAbsolutePath().normalize();
        if (!path.startsWith(root)) throw DataSource.invalid();
        deepest &= nativeWindows(root, path);
        // Low-level imports can create a new target directory; validate its existing
        // ancestors without creating it during preview or treating absence as a link.
        Path base = expectedRoot;
        if (base == null) {
            Path ancestor = root;
            BasicFileAttributes ancestorAttrs = pathAttributes(ancestor);
            while (ancestorAttrs == null) {
                ancestor = ancestor.getParent();
                if (ancestor == null) throw DataSource.invalid();
                ancestorAttrs = pathAttributes(ancestor);
            }
            if (!ancestor.equals(root) && !ancestorAttrs.isDirectory() && !Files.isDirectory(ancestor))
                throw DataSource.invalid();
            base = ancestor.toRealPath().resolve(ancestor.relativize(root));
        }
        Path current = root, present = root;
        if (path.equals(root)) {
            if (expectedRoot != null && !root.toRealPath().equals(expectedRoot)) throw DataSource.invalid();
            return path;
        }
        for (Path part : root.relativize(path)) {
            current = current.resolve(part);
            BasicFileAttributes attrs = pathAttributes(current);
            if (attrs == null) continue;
            if (attrs.isSymbolicLink() || (!current.equals(path) && !attrs.isDirectory())) throw DataSource.invalid();
            if (deepest && (attrs.isOther() || !(attrs.isRegularFile() || attrs.isDirectory()))) {
                // Special/reparse entries use the existing complete checks, including all ancestors.
                return checkedPath(root, path, false, expectedRoot);
            }
            if (!deepest && !current.toRealPath().equals(base.resolve(root.relativize(current))))
                throw DataSource.invalid();
            present = current;
        }
        // Each existing segment was freshly observed above. Resolve the deepest one against
        // the selected root; no cached permission is carried between actual reads/writes.
        if (deepest && !present.equals(root)
                && !present.toRealPath().equals(base.resolve(root.relativize(present))))
            throw DataSource.invalid();
        if (expectedRoot != null && present.equals(root) && !root.toRealPath().equals(expectedRoot))
            throw DataSource.invalid();
        return path;
    }

    /**
     * An execution/scan session's expected selected root, not a cache of successful path checks.
     * Every operation still checks its actual entries. A persistent retarget of a selected alias
     * must fail rather than refreshing the expected root to the new physical directory.
     */
    final class RootBoundary {
        private final Path root, expectedReal;
        private final boolean ordinaryRoot;
        long plainChecks, strictChecks;

        public RootBoundary(Path root) {
            this.root = root.toAbsolutePath().normalize();
            Path expected = null;
            if (nativeWindows(this.root, this.root)) {
                try {
                    if (Files.isDirectory(this.root)) expected = this.root.toRealPath();
                } catch (IOException | SecurityException unavailable) {
                    // No usable fixed identity; each operation keeps the complete strict checks.
                }
            }
            expectedReal = expected;
            // Only the exact native Windows provider's normal local drive path is eligible.
            // A selected alias, UNC path or unusual spelling retains the real-path guard.
            ordinaryRoot = expected != null && this.root.equals(expected) && this.root.getRoot() != null
                && this.root.getRoot().toString().matches("[A-Za-z]:\\\\") && plainNames(this.root);
        }

        public Path check(Path path) throws IOException {
            Path normalized = path.toAbsolutePath().normalize();
            if (!normalized.startsWith(root)) throw DataSource.invalid();
            if (ordinaryPath(normalized, true)) {
                plainChecks++;
                return normalized;
            }
            return strictCheck(normalized);
        }

        public Path strictCheck(Path path) throws IOException {
            strictChecks++;
            return checkedPath(root, path, expectedReal != null, expectedReal);
        }

        private static boolean plainNames(Path path) {
            for (Path part : path) {
                String name = part.toString();
                // JourneyMap uses '~' in long directory names. An 8.3 alias has at most
                // eight characters before its first dot, even with a numeric tail.
                if (!portablePathSegment(name)) return false;
                if (name.indexOf('~') >= 0) {
                    int dot = name.indexOf('.');
                    if ((dot < 0 ? name.length() : dot) <= 8) return false;
                }
            }
            return true;
        }

        /** Fresh NOFOLLOW attributes for the full absolute chain, not saved path permission.
         * The verified native provider flags reparse/device entries as other or symlink. On
         * this ordinary local path no segment redirects traversal. Forward and reverse passes
         * also reject an observed inconsistent existing/missing boundary. Actual IO is still
         * separately guarded, and any special entry falls back to full real-path protection. */
        boolean ordinaryPath(Path path, boolean allowMissing) throws IOException {
            if (!ordinaryRoot || !nativeWindows(root, path) || !path.startsWith(root)
                    || !plainNames(root.relativize(path))) return false;
            Path current = path.getRoot(), present = null;
            boolean absent = false;
            for (int i = -1; i < path.getNameCount(); i++) {
                if (i >= 0) current = current.resolve(path.getName(i));
                BasicFileAttributes attrs = pathAttributes(current);
                if (attrs == null) {
                    if (!allowMissing || !current.startsWith(root) || current.equals(root)) return false;
                    absent = true;
                } else {
                    if (absent || !ordinaryEntry(current, path, attrs)) return false;
                    present = current;
                }
            }
            for (Path p = path; p != null; p = p.getParent()) {
                BasicFileAttributes attrs = pathAttributes(p);
                if ((attrs != null) != (present != null && present.startsWith(p))) return false;
                if (attrs != null && !ordinaryEntry(p, path, attrs)) return false;
            }
            return true;
        }

        private static boolean ordinaryEntry(Path entry, Path leaf, BasicFileAttributes attrs) {
            return !attrs.isSymbolicLink() && !attrs.isOther()
                && (attrs.isDirectory() || (entry.equals(leaf) && attrs.isRegularFile()));
        }

        public Path realRoot() throws IOException {
            Path actual = root.toRealPath();
            if (expectedReal != null && !actual.equals(expectedReal)) throw DataSource.invalid();
            return actual;
        }

        public void verifyPinnedRoot() throws IOException {
            if (expectedReal != null) realRoot();
        }
    }

    /** One NOFOLLOW observation; an unreadable path is not the same as a missing path. */
    static BasicFileAttributes pathAttributes(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    /** One real-path comparison for an enumerated entry, after its parent was checked. */
    static void checkWalkEntry(Path lexicalRoot, Path realRoot, Path entry, BasicFileAttributes attrs) throws IOException {
        if (attrs.isSymbolicLink() || !(attrs.isRegularFile() || attrs.isDirectory())
                || !entry.startsWith(lexicalRoot)
                || !entry.toRealPath().equals(realRoot.resolve(lexicalRoot.relativize(entry))))
            throw DataSource.invalid();
    }

    static boolean sameDirectoryIdentity(BasicFileAttributes before, BasicFileAttributes after) {
        if (before == null || after == null) return before == after;
        Object key = before.fileKey(), other = after.fileKey();
        return key != null || other != null ? java.util.Objects.equals(key, other)
            : before.creationTime().equals(after.creationTime());
    }

    /** Short-lived metadata-only sweep. Its directory observations never authorize an actual read or write. */
    final class PathObservation {
        private final RootBoundary boundary;
        private final Path root, base;
        private final Map<Path, BasicFileAttributes> directories = new java.util.HashMap<>();
        private final boolean plainLocal;

        public PathObservation(Path root) throws IOException { this(root, false); }

        public PathObservation(Path root, boolean localNames) throws IOException {
            this(new RootBoundary(root), localNames);
        }

        PathObservation(RootBoundary boundary, boolean localNames) throws IOException {
            this.boundary = boundary;
            this.root = boundary.root;
            Path ancestor = this.root;
            while (Files.notExists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
                ancestor = ancestor.getParent();
                if (ancestor == null) throw DataSource.invalid();
            }
            base = ancestor.toRealPath().resolve(ancestor.relativize(this.root));
            plainLocal = localNames && boundary.ordinaryRoot && root.equals(base);
        }

        /** Always check the full path afresh before reading content. */
        public Path checkForRead(Path file) throws IOException {
            return plainLocal ? boundary.check(file) : boundary.strictCheck(file);
        }

        private BasicFileAttributes inspect(Path entry, boolean leaf) throws IOException {
            MigrationProgress.checkCancelled();
            BasicFileAttributes attrs;
            try {
                // The explicitly selected root itself may be an alias. All inner entries are NOFOLLOW.
                attrs = entry.equals(root) ? Files.readAttributes(entry, BasicFileAttributes.class)
                    : Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException absent) { return null; }
            if (plainLocal && !attrs.isOther() && !attrs.isSymbolicLink()) {
                if (leaf && attrs.isRegularFile() && RootBoundary.plainNames(root.relativize(entry))) return attrs;
                if (attrs.isDirectory() && boundary.ordinaryPath(entry, false)) return attrs;
            }
            checkWalkEntry(root, base, entry, attrs);
            return attrs;
        }

        private boolean directory(Path path) throws IOException {
            if (directories.containsKey(path)) return directories.get(path) != null;
            BasicFileAttributes attrs = null;
            if (path.equals(root) || directory(path.getParent())) {
                attrs = inspect(path, false);
                if (attrs != null && (!attrs.isDirectory() || attrs.isOther())) throw DataSource.invalid();
            }
            directories.put(path, attrs);
            return attrs != null;
        }

        public BasicFileAttributes attributes(Path path) throws IOException {
            Path entry = path.toAbsolutePath().normalize();
            if (!entry.startsWith(root)) throw DataSource.invalid();
            if (!entry.equals(root) && !directory(entry.getParent())) return null;
            return inspect(entry, !entry.equals(root));
        }

        /** Verify the directory observations before publishing a fresh metadata sweep. */
        public void finish() throws IOException {
            for (Map.Entry<Path, BasicFileAttributes> entry : directories.entrySet()) {
                BasicFileAttributes actual = inspect(entry.getKey(), false);
                if ((actual != null && (!actual.isDirectory() || actual.isOther()))
                        || !sameDirectoryIdentity(entry.getValue(), actual)) throw DataSource.invalid();
            }
        }
    }

    byte[] readFile(String relPath) throws IOException;
    InputStream stream(String path) throws IOException;
    long size(String path);
    long lastModified(String path);

    default boolean isSameRoot(Path target) { return false; }
    default Object modSnapshot() { return null; }
    default String sourceInstance() { return ""; }
    default String modpackVersion() { return ""; }
    default String exportedAt() { return ""; }
    default String sourceNote() { return ""; }
    default String sourceModVersion() { return ""; }

    default boolean isArchive() { return false; }
    default Path localRoot() { return null; }
    default void verifyContents(MigrationItem.ProgressListener progress) throws IOException {}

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

    static DataSource open(Path rawInput) throws IOException {
        return openResolved(resolveSourcePath(rawInput));
    }

    /** Open exactly the path already checked by the preview, even for nested launcher layouts. */
    static DataSource openResolved(Path resolved) throws IOException {
        if (Files.isRegularFile(resolved) && resolved.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            return new ZipDataSource(resolved);
        }
        if (Files.isDirectory(resolved)) {
            String label = SourceInfo.readGameInstanceName(resolved);
            return new DirDataSource(resolved, label, resolved.toString());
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
            || Files.isRegularFile(dir.resolve("config/GTNH-ClientTweaks.properties"))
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
