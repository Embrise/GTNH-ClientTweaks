package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.migration.MigrationProgress;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;

import static gtnhclienttweaks.migration.source.DataSource.portablePathSegment;

/** Local migration paths. Metadata observations never replace a fresh check before file access. */
public final class LocalPaths {
    private LocalPaths() {}

    /** Follow the explicitly selected root itself, never an internal link or junction. */
    public static Path checkedPath(Path root, Path path) throws IOException {
        // The native Windows provider reports ordinary entries reliably with NOFOLLOW and resolves
        // junctions in toRealPath. Keep other providers on complete per-segment real-path checks.
        return checkedPath(root, path, true, null);
    }

    public static boolean nativeWindows(Path root, Path path) {
        return java.io.File.separatorChar == '\\'
            && root.getFileSystem() == FileSystems.getDefault()
            && path.getFileSystem() == FileSystems.getDefault()
            && "sun.nio.fs.WindowsFileSystemProvider".equals(root.getFileSystem().provider().getClass().getName());
    }

    private static Path checkedPath(Path root, Path path, boolean deepest, Path expectedRoot) throws IOException {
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
    public static final class RootBoundary {
        private final Path root, expectedReal;
        private final boolean ordinaryRoot;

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
                return normalized;
            }
            return strictCheck(normalized);
        }

        public Path strictCheck(Path path) throws IOException {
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

    public static boolean sameDirectoryIdentity(BasicFileAttributes before, BasicFileAttributes after) {
        if (before == null || after == null) return before == after;
        Object key = before.fileKey(), other = after.fileKey();
        return key != null || other != null ? java.util.Objects.equals(key, other)
            : before.creationTime().equals(after.creationTime());
    }

    /** Short-lived metadata-only sweep. Its directory observations never authorize an actual read or write. */
    public static final class PathObservation {
        private final RootBoundary boundary;
        private final Path root, base;
        private final Map<Path, BasicFileAttributes> directories = new java.util.HashMap<>();
        private final boolean plainLocal;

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
}
