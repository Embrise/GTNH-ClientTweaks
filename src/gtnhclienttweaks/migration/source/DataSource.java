package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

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

        private OpenedFile(InputStream input, long size, long modified, long crc) {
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
                if (actual.getValue() != crc) throw ZipDataSource.invalid();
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
                if ((count += n) > size) throw ZipDataSource.invalid();
                if (actual != null) actual.update(buffer, 0, n);
                out.write(buffer, 0, n);
                if (progress != null && count >= next) {
                    int currentKb = (int) Math.min(totalKb, count >> 10);
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.bytes",
                        count >> 20, size >> 20, path.substring(path.lastIndexOf('/') + 1)), currentKb, totalKb);
                    next = count + (16L << 20);
                }
            }
            if (count != size || (actual != null && actual.getValue() != crc)) throw ZipDataSource.invalid();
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
        if (!path.startsWith(root)) throw ZipDataSource.invalid();
        deepest &= nativeWindows(root, path);
        // Low-level imports can create a new target directory; validate its existing
        // ancestors without creating it during preview or treating absence as a link.
        Path base = expectedRoot;
        if (base == null) {
            Path ancestor = root;
            BasicFileAttributes ancestorAttrs = pathAttributes(ancestor);
            while (ancestorAttrs == null) {
                ancestor = ancestor.getParent();
                if (ancestor == null) throw ZipDataSource.invalid();
                ancestorAttrs = pathAttributes(ancestor);
            }
            if (!ancestor.equals(root) && !ancestorAttrs.isDirectory() && !Files.isDirectory(ancestor))
                throw ZipDataSource.invalid();
            base = ancestor.toRealPath().resolve(ancestor.relativize(root));
        }
        Path current = root, present = root;
        if (path.equals(root)) {
            if (expectedRoot != null && !root.toRealPath().equals(expectedRoot)) throw ZipDataSource.invalid();
            return path;
        }
        for (Path part : root.relativize(path)) {
            current = current.resolve(part);
            BasicFileAttributes attrs = pathAttributes(current);
            if (attrs == null) continue;
            if (attrs.isSymbolicLink() || (!current.equals(path) && !attrs.isDirectory())) throw ZipDataSource.invalid();
            if (deepest && (attrs.isOther() || !(attrs.isRegularFile() || attrs.isDirectory()))) {
                // Special/reparse entries use the existing complete checks, including all ancestors.
                return checkedPath(root, path, false, expectedRoot);
            }
            if (!deepest && !current.toRealPath().equals(base.resolve(root.relativize(current))))
                throw ZipDataSource.invalid();
            present = current;
        }
        // Each existing segment was freshly observed above. Resolve the deepest one against
        // the selected root; no cached permission is carried between actual reads/writes.
        if (deepest && !present.equals(root)
                && !present.toRealPath().equals(base.resolve(root.relativize(present))))
            throw ZipDataSource.invalid();
        if (expectedRoot != null && present.equals(root) && !root.toRealPath().equals(expectedRoot))
            throw ZipDataSource.invalid();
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
            if (!normalized.startsWith(root)) throw ZipDataSource.invalid();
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
        private boolean ordinaryPath(Path path, boolean allowMissing) throws IOException {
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
            if (expectedReal != null && !actual.equals(expectedReal)) throw ZipDataSource.invalid();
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
            throw ZipDataSource.invalid();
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
        long checks, leafRealChecks;

        public PathObservation(Path root) throws IOException { this(root, false); }

        public PathObservation(Path root, boolean localNames) throws IOException {
            this(new RootBoundary(root), localNames);
        }

        private PathObservation(RootBoundary boundary, boolean localNames) throws IOException {
            this.boundary = boundary;
            this.root = boundary.root;
            Path ancestor = this.root;
            while (Files.notExists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
                ancestor = ancestor.getParent();
                if (ancestor == null) throw ZipDataSource.invalid();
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
            checks++;
            try {
                // The explicitly selected root itself may be an alias. All inner entries are NOFOLLOW.
                attrs = entry.equals(root) ? Files.readAttributes(entry, BasicFileAttributes.class)
                    : Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException absent) { return null; }
            if (plainLocal && !attrs.isOther() && !attrs.isSymbolicLink()) {
                if (leaf && attrs.isRegularFile() && RootBoundary.plainNames(root.relativize(entry))) return attrs;
                if (attrs.isDirectory() && boundary.ordinaryPath(entry, false)) return attrs;
            }
            if (leaf) leafRealChecks++;
            checkWalkEntry(root, base, entry, attrs);
            return attrs;
        }

        private boolean directory(Path path) throws IOException {
            if (directories.containsKey(path)) return directories.get(path) != null;
            BasicFileAttributes attrs = null;
            if (path.equals(root) || directory(path.getParent())) {
                attrs = inspect(path, false);
                if (attrs != null && (!attrs.isDirectory() || attrs.isOther())) throw ZipDataSource.invalid();
            }
            directories.put(path, attrs);
            return attrs != null;
        }

        public BasicFileAttributes attributes(Path path) throws IOException {
            Path entry = path.toAbsolutePath().normalize();
            if (!entry.startsWith(root)) throw ZipDataSource.invalid();
            if (!entry.equals(root) && !directory(entry.getParent())) return null;
            return inspect(entry, !entry.equals(root));
        }

        /** Verify the directory observations before publishing a fresh metadata sweep. */
        public void finish() throws IOException {
            for (Map.Entry<Path, BasicFileAttributes> entry : directories.entrySet()) {
                BasicFileAttributes actual = inspect(entry.getKey(), false);
                if ((actual != null && (!actual.isDirectory() || actual.isOther()))
                        || !sameDirectoryIdentity(entry.getValue(), actual)) throw ZipDataSource.invalid();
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

    static DiscoveredSource peekZipMeta(Path zipPath) {
        return ArchiveDiscovery.peek(zipPath);
    }

    final class DirDataSource implements DataSource {
        public final Path root;
        private final RootBoundary boundary;
        private final String name;
        private final String sub;
        private final String modpackVersion;
        private final Map<String, List<Long>> observed = new java.util.HashMap<>();
        // Count actual path-observation boundaries in package-local deterministic regressions.
        long metadataChecks, previewLeafChecks, freshLeafChecks;

        public DirDataSource(Path mcDir, String displayName, String subtitle) {
            this.root = mcDir.toAbsolutePath().normalize();
            this.boundary = new RootBoundary(this.root);
            this.name = displayName;
            this.sub = subtitle;
            this.modpackVersion = SourceInfo.detectModpackVersion(this.root, null);
        }

        public String displayName() { return name; }

        @Override
        public boolean isSameRoot(Path target) {
            return target != null && root.equals(target.toAbsolutePath().normalize());
        }
        public String subtitle() { return sub; }
        @Override public String sourceInstance() { return name == null ? "" : name; }
        @Override public String modpackVersion() { return modpackVersion; }

        public InputStream stream(String path) throws IOException { return Files.newInputStream(boundary.check(resolveSafe(path))); }

        @Override public OpenedFile openObserved(String path) throws IOException {
            Path file = boundary.check(resolveSafe(path));
            BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.isSymbolicLink()) throw ZipDataSource.invalid();
            return new OpenedFile(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), attrs.size(), attrs.lastModifiedTime().toMillis());
        }

        public long size(String path) {
            try { return fileStamp(path).get(0); } catch (IOException e) { return 0L; }
        }
        public long lastModified(String path) {
            try { return fileStamp(path).get(1); } catch (IOException e) { return 0L; }
        }

        private Path resolveSafe(String relPath) {
            String clean = normalizeRel(relPath);
            Path resolved = clean.isEmpty() ? root : root.resolve(clean).normalize();
            if (!resolved.startsWith(root)) {
                throw new IllegalArgumentException("Path escapes source root: " + relPath);
            }
            return resolved;
        }

        private static List<Long> stamp(BasicFileAttributes attrs) throws IOException {
            if (attrs == null || !attrs.isRegularFile() || attrs.isSymbolicLink()) throw ZipDataSource.invalid();
            return Collections.unmodifiableList(java.util.Arrays.asList(attrs.size(), attrs.lastModifiedTime().toMillis()));
        }

        @Override public List<Long> fileStamp(String path) throws IOException {
            metadataChecks++;
            Path file = boundary.check(resolveSafe(path));
            return stamp(Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
        }

        @Override public List<Long> observedFileStamp(String path) throws IOException {
            String key = normalizeRel(path);
            List<Long> cached = observed.get(key);
            if (cached == null) {
                cached = fileStamp(key);
                observed.put(key, cached);
            }
            return cached;
        }

        @Override public String currentStamp(String path) throws IOException { return "true:" + fileStamp(path); }
        @Override public String observedCurrentStamp(String path) throws IOException { return "true:" + observedFileStamp(path); }

        @Override public Map<String, String> freshStamps(Iterable<String> paths) throws IOException {
            boundary.verifyPinnedRoot();
            PathObservation scan = new PathObservation(boundary, true);
            Map<String, String> result = new LinkedHashMap<>();
            try {
                for (String path : paths) {
                    MigrationProgress.checkCancelled();
                    result.put(path, "true:" + stamp(scan.attributes(resolveSafe(path))));
                }
                scan.finish();
                boundary.verifyPinnedRoot();
            } finally { metadataChecks += scan.checks; freshLeafChecks += scan.leafRealChecks; }
            return result;
        }

        public boolean exists(String relPath) { return exists(relPath, path -> {}); }

        @Override public boolean exists(String relPath, Consumer<String> unreadable) {
            try {
                Path file = boundary.check(resolveSafe(relPath));
                if (Files.notExists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
                if (Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return true;
                unreadable.accept(relPath);
                return false;
            } catch (IOException | SecurityException e) {
                unreadable.accept(relPath);
                return false;
            }
        }

        public List<String> listChildren(String relDir) {
            return listChildren(relDir, path -> {});
        }

        @Override public List<String> listChildren(String relDir, Consumer<String> unreadable) {
            return listChildren(relDir, unreadable, false);
        }

        @Override public List<String> listDirectories(String relDir, Consumer<String> unreadable) {
            return listChildren(relDir, unreadable, true);
        }

        private List<String> listChildren(String relDir, Consumer<String> unreadable, boolean directoriesOnly) {
            Path dir = resolveSafe(relDir);
            List<String> out = new ArrayList<>();
            try {
                boundary.check(dir);
                if (Files.notExists(dir) || Files.isRegularFile(dir)) return out;
                Path base = boundary.realRoot();
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                    for (Path p : ds) {
                        MigrationProgress.checkCancelled();
                        try {
                            BasicFileAttributes attrs = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                            metadataChecks++;
                            checkWalkEntry(root, base, p, attrs);
                            if (attrs.isRegularFile()) {
                                observed.put(root.relativize(p).toString().replace('\\', '/'), stamp(attrs));
                                if (directoriesOnly) continue;
                            }
                        } catch (IOException | SecurityException e) {
                            unreadable.accept(root.relativize(p).toString().replace('\\', '/'));
                            continue;
                        }
                        out.add(p.getFileName().toString());
                    }
                }
            } catch (IOException | java.nio.file.DirectoryIteratorException | SecurityException failure) {
                unreadable.accept(relDir);
            }
            Collections.sort(out);
            return out;
        }

        public List<String> listFilesRecursive(String relDir) { return listFilesRecursive(relDir, path -> {}); }

        @Override public List<String> listFilesRecursive(String relDir, Consumer<String> unreadable) {
            Map<String,List<Long>> files = new LinkedHashMap<>();
            try { previewWalk(relDir, false, unreadable, files); }
            catch (IOException | SecurityException failure) { unreadable.accept(relDir); }
            observed.putAll(files);
            List<String> out = new ArrayList<>(files.keySet());
            Collections.sort(out);
            return out;
        }

        public byte[] readFile(String relPath) throws IOException {
            return gtnhclienttweaks.codec.BoundedInput.read(boundary.check(resolveSafe(relPath)));
        }

        @Override public List<String> completeTree(String dir) throws IOException {
            return new ArrayList<>(completeTreeStamps(dir).keySet());
        }

        @Override public Map<String,List<Long>> completeTreeStamps(String dir) throws IOException {
            Map<String,List<Long>> walked = new java.util.TreeMap<>();
            // This is a new complete metadata walk, never the earlier preview observations.
            previewWalk(dir, true, path -> {}, walked);
            observed.putAll(walked);
            return walked;
        }

        /**
         * The standard Windows NOFOLLOW file attributes distinguish regular leaves from
         * symbolic links, devices and other reparse points. Unverified providers keep
         * the strict leaf real-path check. No private provider API is called.
         */
        boolean trustedPlainFiles() {
            return root.getFileSystem() == FileSystems.getDefault()
                && root.getFileSystem().provider().getClass().getName().equals("sun.nio.fs.WindowsFileSystemProvider");
        }

        private void previewWalk(String relDir, boolean strict, Consumer<String> unreadable,
                                 Map<String,List<Long>> result) throws IOException {
            Path dir = boundary.check(resolveSafe(relDir));
            if (Files.notExists(dir) || Files.isRegularFile(dir)) {
                if (strict) throw ZipDataSource.invalid();
                return;
            }
            Path base = boundary.realRoot();
            Path walkRoot = dir.equals(root) ? base : root;
            Path start = dir.equals(root) ? base : dir;
            if (!Files.isDirectory(start)) throw ZipDataSource.invalid();
            PreviewWalk walk = new PreviewWalk(walkRoot, base, strict, trustedPlainFiles());
            Files.walkFileTree(start, walk);
            // The selected root itself may be an alias, but it must not change during this observation.
            if (!boundary.realRoot().equals(base)) throw ZipDataSource.invalid();
            walk.finish(unreadable, result);
        }

        /** A pending directory keeps its observations private until its exit guard passes. */
        private static final class PreviewDirectory {
            final Path path;
            final BasicFileAttributes attrs;
            final int entryStart, errorStart;

            PreviewDirectory(Path path, BasicFileAttributes attrs, int entryStart, int errorStart) {
                this.path = path;
                this.attrs = attrs;
                this.entryStart = entryStart;
                this.errorStart = errorStart;
            }
        }

        /**
         * Buffer only metadata, not contents. Each trusted directory is checked on entry and exit;
         * if a persistent replacement or traversal failure is detected, discard its entire pending
         * subtree including nested errors. This is not an open-directory security capability or a
         * proof against same-account transient replacement. All real content IO and execution
         * still use independent fresh strict checks.
         */
        final class PreviewWalk extends SimpleFileVisitor<Path> {
            private final Path walkRoot, base;
            private final boolean strict, trusted;
            private final java.util.Deque<PreviewDirectory> parents = new java.util.ArrayDeque<>();
            private final List<Map.Entry<String,List<Long>>> entries = new ArrayList<>();
            private final List<String> errors = new ArrayList<>();

            PreviewWalk(Path walkRoot, Path base, boolean strict, boolean trusted) {
                this.walkRoot = walkRoot;
                this.base = base;
                this.strict = strict;
                this.trusted = trusted;
            }

            private String relative(Path path) { return walkRoot.relativize(path).toString().replace('\\', '/'); }

            private BasicFileAttributes directory(Path path) throws IOException {
                metadataChecks++;
                BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isDirectory() || attrs.isOther() || attrs.isSymbolicLink()) throw ZipDataSource.invalid();
                if (!trusted || !boundary.ordinaryPath(path, false)) checkWalkEntry(walkRoot, base, path, attrs);
                return attrs;
            }

            private void failed(Path path, IOException failure) throws IOException {
                if (strict) throw failure;
                errors.add(relative(path));
            }

            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
                MigrationProgress.checkCancelled();
                try {
                    if (!attrs.isDirectory() || attrs.isOther() || attrs.isSymbolicLink()
                            || (!parents.isEmpty() && !parents.peek().path.equals(path.getParent()))) throw ZipDataSource.invalid();
                    BasicFileAttributes before = directory(path);
                    if (!sameDirectoryIdentity(attrs, before)) throw ZipDataSource.invalid();
                    parents.push(new PreviewDirectory(path, before, entries.size(), errors.size()));
                } catch (IOException failure) {
                    failed(path, failure);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                MigrationProgress.checkCancelled();
                try {
                    if (parents.isEmpty() || !parents.peek().path.equals(path.getParent())) throw ZipDataSource.invalid();
                    if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther() || attrs.isDirectory())
                        throw ZipDataSource.invalid();
                    if (!trusted) {
                        metadataChecks++;
                        previewLeafChecks++;
                        checkWalkEntry(walkRoot, base, path, attrs);
                    }
                    String rel = relative(path);
                    if (strict && !validateZipPath(rel).equals(rel)) throw ZipDataSource.invalid();
                    entries.add(new java.util.AbstractMap.SimpleImmutableEntry<>(rel, stamp(attrs)));
                } catch (IOException failure) { failed(path, failure); }
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFileFailed(Path path, IOException failure) throws IOException {
                MigrationProgress.checkCancelled();
                failed(path, failure);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                MigrationProgress.checkCancelled();
                if (parents.isEmpty() || !parents.peek().path.equals(path)) throw ZipDataSource.invalid();
                PreviewDirectory pending = parents.pop();
                try {
                    if (failure != null) throw failure;
                    if (!sameDirectoryIdentity(pending.attrs, directory(path))) throw ZipDataSource.invalid();
                } catch (IOException invalid) {
                    entries.subList(pending.entryStart, entries.size()).clear();
                    errors.subList(pending.errorStart, errors.size()).clear();
                    failed(path, invalid);
                }
                return FileVisitResult.CONTINUE;
            }

            void finish(Consumer<String> unreadable, Map<String,List<Long>> result) throws IOException {
                if (!parents.isEmpty()) throw ZipDataSource.invalid();
                MigrationProgress.checkCancelled();
                for (String error : errors) unreadable.accept(error);
                for (Map.Entry<String,List<Long>> entry : entries) result.put(entry.getKey(), entry.getValue());
            }
        }

        public void close() {}
    }

    final class ZipDataSource implements DataSource {
        public final Path zipPath;
        private final ZipFile zip;
        private final Map<String, ZipEntry> entries = new LinkedHashMap<>();
        private String name;
        private String sub;
        private String sourceInstance = "";
        private String modpackVersion = "";
        private String exportedAt = "";
        private String note = "";
        private String modVersion = "";

        private Object modSnapshot;
        @Override public Object modSnapshot() { return modSnapshot; }

        public ZipDataSource(Path zipPath) throws IOException {
            this.zipPath = zipPath.toAbsolutePath().normalize();
            this.zip = new ZipFile(this.zipPath.toFile(), StandardCharsets.UTF_8);
            this.name = this.zipPath.getFileName().toString();
            this.sub = this.zipPath.toString();

            try {
                indexEntries();
            } catch (IOException | RuntimeException e) {
                zip.close();
                throw e;
            }
        }

        public static final int MAX_MANIFEST = 16 * 1024 * 1024;
        private Map<String, Object> hashes;

        public static IOException invalid() {
            return new IOException(L10n.tr("gtnhclienttweaks.migration.ds.invalidPack"));
        }

        private void indexEntries() throws IOException {
            Set<String> files = new LinkedHashSet<>(), dirs = new LinkedHashSet<>();
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                MigrationProgress.checkCancelled();
                ZipEntry e = en.nextElement();
                String path = validateZipPath(e.getName());
                String key = path.toLowerCase(Locale.ROOT);
                for (int slash = key.indexOf('/'); slash >= 0; slash = key.indexOf('/', slash + 1)) {
                    String parent = key.substring(0, slash);
                    if (files.contains(parent)) throw invalid();
                    dirs.add(parent);
                }
                if (e.isDirectory()) {
                    if (files.contains(key)) throw invalid();
                    dirs.add(key);
                } else {
                    if (key.isEmpty() || dirs.contains(key) || !files.add(key)) throw invalid();
                    entries.put(path, e);
                }
            }
            ZipEntry manifest = entries.get(SourceInfo.MANIFEST_ENTRY);
            if (manifest == null || manifest.getSize() > MAX_MANIFEST) throw invalid();
            byte[] raw = readEntry(manifest);
            try {
                String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
                Map<String, Object> obj = MiniJson.asObject(MiniJson.parseMetadata(text));
                if (obj == null || !(obj.get("formatVersion") instanceof Number)) throw invalid();
                if (!"1".equals(obj.get("formatVersion").toString()))
                    throw new IOException(L10n.tr("gtnhclienttweaks.migration.ds.version"));
                List<Object> items = MiniJson.asArray(obj.get("items"));
                if (items == null) throw invalid();
                for (Object item : items) {
                    Map<String,Object> row = MiniJson.asObject(item);
                    if (row == null || !(row.get("category") instanceof String)) throw invalid();
                }
                if (obj.containsKey("sha256")) {
                    hashes = MiniJson.asObject(obj.get("sha256"));
                    if (hashes == null || hashes.size() != entries.size() - 1) throw invalid();
                    for (String path : entries.keySet()) {
                        if (!path.equals(SourceInfo.MANIFEST_ENTRY)
                            && !Sha256.isValidSha256(MiniJson.asString(hashes.get(path), null))) throw invalid();
                    }
                }
                String src = MiniJson.asString(obj.get("sourceInstance"), "").trim();
                String packVer = MiniJson.asString(obj.get("modpackVersion"), "").trim();
                String at = MiniJson.asString(obj.get("exportedAt"), "").trim();
                String packNote = SourceInfo.normalizeNote(MiniJson.asString(obj.get("note"), ""));
                String modVer = MiniJson.asString(obj.get("modVersion"), "").trim();
                this.sourceInstance = src;
                this.modSnapshot = obj.get("extraMods");
                this.modpackVersion = packVer;
                this.exportedAt = at;
                this.note = packNote;
                this.modVersion = modVer;
                String origin = SourceInfo.formatPackOrigin(packVer, src);
                if (!origin.isEmpty()) {
                    name = origin.contains("(")
                        ? origin + " | " + zipPath.getFileName()
                        : origin + " (" + zipPath.getFileName() + ")";
                }
                if (!at.isEmpty()) sub = L10n.tr("gtnhclienttweaks.migration.ds.exportedAt", at);
            } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException ex) {
                throw invalid();
            }
        }

        // ZipFile does not guarantee CRC checks. Finish verification before the first target write.
        public void verifyContents(MigrationItem.ProgressListener progress) throws IOException {
            int count = 0;
            int total = Math.max(1, entries.size() - 1);
            byte[] buf = new byte[65536];
            java.security.MessageDigest sha = Sha256.sha256Digest();
            for (Map.Entry<String, ZipEntry> entry : entries.entrySet()) {
                if (entry.getKey().equals(SourceInfo.MANIFEST_ENTRY)) continue;
                if (progress != null && count % 64 == 0)
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.check", count + 1, total),
                        count, total);
                count++;
                ZipEntry e = entry.getValue();
                CRC32 crc = new CRC32();
                long bytes = 0;
                try (InputStream in = zip.getInputStream(e)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if ((bytes += n) > e.getSize()) throw invalid();
                        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                        crc.update(buf, 0, n);
                        if (hashes != null) sha.update(buf, 0, n);
                    }
                }
                if (bytes != e.getSize() || crc.getValue() != e.getCrc()) throw invalid();
                if (hashes != null && !Sha256.toHex(sha.digest()).equalsIgnoreCase((String) hashes.get(entry.getKey())))
                    throw invalid();
            }
            if (progress != null && count > 0)
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.check", count, total), count, total);
        }

        public String displayName() { return name; }
        public String subtitle() { return sub; }
        @Override public String sourceInstance() { return sourceInstance; }
        @Override public String modpackVersion() { return modpackVersion; }
        @Override public String exportedAt() { return exportedAt; }
        @Override public String sourceNote() { return note; }
        @Override public String sourceModVersion() { return modVersion; }

        public boolean exists(String relPath) {
            String p = normalizeRel(relPath);
            if (entries.containsKey(p)) return true;
            String prefix = p + "/";
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix)) return true;
            }
            return false;
        }

        public List<String> listChildren(String relDir) {
            String prefix = normalizeRel(relDir);
            if (!prefix.isEmpty()) prefix += "/";
            Set<String> children = new LinkedHashSet<>();
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix)) {
                    String rest = k.substring(prefix.length());
                    int slash = rest.indexOf('/');
                    children.add(slash >= 0 ? rest.substring(0, slash) : rest);
                }
            }
            List<String> out = new ArrayList<>(children);
            Collections.sort(out);
            return out;
        }

        @Override public List<String> listDirectories(String relDir, Consumer<String> unreadable) {
            String prefix = normalizeRel(relDir);
            if (!prefix.isEmpty()) prefix += "/";
            Set<String> children = new LinkedHashSet<>();
            for (String k : entries.keySet()) {
                MigrationProgress.checkCancelled();
                if (k.startsWith(prefix)) {
                    String rest = k.substring(prefix.length());
                    int slash = rest.indexOf('/');
                    if (slash >= 0) children.add(rest.substring(0, slash));
                }
            }
            List<String> out = new ArrayList<>(children);
            Collections.sort(out);
            return out;
        }

        public List<String> listFilesRecursive(String relDir) {
            String prefix = normalizeRel(relDir);
            if (!prefix.isEmpty()) prefix += "/";
            List<String> out = new ArrayList<>();
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix)) out.add(k);
            }
            Collections.sort(out);
            return out;
        }

        public byte[] readFile(String relPath) throws IOException {
            ZipEntry e = entries.get(normalizeRel(relPath));
            if (e == null) throw new IOException("Missing zip entry: " + relPath);
            return readEntry(e);
        }

        public InputStream stream(String path) throws IOException {
            ZipEntry entry = entries.get(normalizeRel(path));
            if (entry == null) throw new IOException(L10n.tr("gtnhclienttweaks.migration.ds.missingZipEntry", path));
            return zip.getInputStream(entry);
        }

        public long size(String path) {
            ZipEntry entry = entries.get(normalizeRel(path));
            return entry == null ? 0 : Math.max(0, entry.getSize());
        }
        public long lastModified(String path) {
            ZipEntry entry = entries.get(normalizeRel(path));
            return entry == null ? 0L : Math.max(0L, entry.getTime());
        }

        @Override public List<Long> fileStamp(String path) throws IOException {
            ZipEntry entry = entries.get(normalizeRel(path));
            if (entry == null || entry.getCrc() < 0) throw invalid();
            return java.util.Arrays.asList(Math.max(0, entry.getSize()), Math.max(0L, entry.getTime()), entry.getCrc());
        }

        @Override public String currentStamp(String path) throws IOException { return "true:" + fileStamp(path); }

        @Override public OpenedFile openObserved(String path) throws IOException {
            ZipEntry entry = entries.get(normalizeRel(path));
            if (entry == null || entry.getSize() < 0 || entry.getCrc() < 0) throw invalid();
            return new OpenedFile(zip.getInputStream(entry), entry.getSize(), Math.max(0L, entry.getTime()), entry.getCrc());
        }

        private byte[] readEntry(ZipEntry e) throws IOException {
            return readEntry(zip, e);
        }

        static byte[] readEntry(ZipFile zipFile, ZipEntry e) throws IOException {
            try (InputStream in = zipFile.getInputStream(e)) {
                byte[] bytes = gtnhclienttweaks.codec.BoundedInput.read(in, e.getSize());
                CRC32 crc = new CRC32();
                crc.update(bytes);
                if (crc.getValue() != e.getCrc()) throw invalid();
                return bytes;
            }
        }

        public void close() throws IOException {
            zip.close();
        }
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
            if (!portablePathSegment(part)) throw ZipDataSource.invalid();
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
