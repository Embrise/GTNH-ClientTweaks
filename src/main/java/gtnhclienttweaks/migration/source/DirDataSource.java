package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.migration.MigrationProgress;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static gtnhclienttweaks.migration.source.DataSource.*;

public final class DirDataSource implements DataSource {
    private final Path root;
    private final RootBoundary boundary;
    private final String name;
    private final String sub;
    private final String modpackVersion;
    private final Map<String, List<Long>> observed = new java.util.HashMap<>();

    @Override public Path localRoot() { return root; }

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
        if (!attrs.isRegularFile() || attrs.isSymbolicLink()) throw DataSource.invalid();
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
        if (attrs == null || !attrs.isRegularFile() || attrs.isSymbolicLink()) throw DataSource.invalid();
        return Collections.unmodifiableList(java.util.Arrays.asList(attrs.size(), attrs.lastModifiedTime().toMillis()));
    }

    @Override public List<Long> fileStamp(String path) throws IOException {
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
        for (String path : paths) {
            MigrationProgress.checkCancelled();
            result.put(path, "true:" + stamp(scan.attributes(resolveSafe(path))));
        }
        scan.finish();
        boundary.verifyPinnedRoot();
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
            if (strict) throw DataSource.invalid();
            return;
        }
        Path base = boundary.realRoot();
        Path walkRoot = dir.equals(root) ? base : root;
        Path start = dir.equals(root) ? base : dir;
        if (!Files.isDirectory(start)) throw DataSource.invalid();
        PreviewWalk walk = new PreviewWalk(walkRoot, base, strict, trustedPlainFiles());
        Files.walkFileTree(start, walk);
        // The selected root itself may be an alias, but it must not change during this observation.
        if (!boundary.realRoot().equals(base)) throw DataSource.invalid();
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
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isDirectory() || attrs.isOther() || attrs.isSymbolicLink()) throw DataSource.invalid();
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
                        || (!parents.isEmpty() && !parents.peek().path.equals(path.getParent()))) throw DataSource.invalid();
                BasicFileAttributes before = directory(path);
                if (!sameDirectoryIdentity(attrs, before)) throw DataSource.invalid();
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
                if (parents.isEmpty() || !parents.peek().path.equals(path.getParent())) throw DataSource.invalid();
                if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther() || attrs.isDirectory())
                    throw DataSource.invalid();
                if (!trusted) {
                    checkWalkEntry(walkRoot, base, path, attrs);
                }
                String rel = relative(path);
                if (strict && !validateZipPath(rel).equals(rel)) throw DataSource.invalid();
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
            if (parents.isEmpty() || !parents.peek().path.equals(path)) throw DataSource.invalid();
            PreviewDirectory pending = parents.pop();
            try {
                if (failure != null) throw failure;
                if (!sameDirectoryIdentity(pending.attrs, directory(path))) throw DataSource.invalid();
            } catch (IOException invalid) {
                entries.subList(pending.entryStart, entries.size()).clear();
                errors.subList(pending.errorStart, errors.size()).clear();
                failed(path, invalid);
            }
            return FileVisitResult.CONTINUE;
        }

        void finish(Consumer<String> unreadable, Map<String,List<Long>> result) throws IOException {
            if (!parents.isEmpty()) throw DataSource.invalid();
            MigrationProgress.checkCancelled();
            for (String error : errors) unreadable.accept(error);
            for (Map.Entry<String,List<Long>> entry : entries) result.put(entry.getKey(), entry.getValue());
        }
    }

    public void close() {}
}
