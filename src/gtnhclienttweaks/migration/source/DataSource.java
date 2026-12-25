package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.L10n;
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
import java.nio.file.Path;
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
        long expected = size(path), count = 0, next = 16L << 20;
        int totalKb = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, expected >> 10));
        try (InputStream in = stream(path)) {
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                if ((count += n) > expected) throw ZipDataSource.invalid();
                out.write(buffer, 0, n);
                if (progress != null && count >= next) {
                    int currentKb = (int) Math.min(totalKb, count >> 10);
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.bytes",
                        count >> 20, expected >> 20, path.substring(path.lastIndexOf('/') + 1)),
                        currentKb, totalKb);
                    next = count + (16L << 20);
                }
            }
        }
        if (count != expected) throw ZipDataSource.invalid();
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
        root = root.toAbsolutePath().normalize();
        path = path.toAbsolutePath().normalize();
        if (!path.startsWith(root)) throw ZipDataSource.invalid();
        // Low-level imports can create a new target directory; validate its existing
        // ancestors without creating it during preview or treating absence as a link.
        Path ancestor = root;
        while (Files.notExists(ancestor, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            ancestor = ancestor.getParent();
            if (ancestor == null) throw ZipDataSource.invalid();
        }
        Path base = ancestor.toRealPath().resolve(ancestor.relativize(root)), current = root;
        if (path.equals(root)) return path;
        for (Path part : root.relativize(path)) {
            current = current.resolve(part);
            if (Files.notExists(current, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
            if (Files.isSymbolicLink(current)
                    || !current.toRealPath().equals(base.resolve(root.relativize(current))))
                throw ZipDataSource.invalid();
        }
        return path;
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
        private final String name;
        private final String sub;
        private final String modpackVersion;
        private final Map<String, long[]> statCache = new java.util.HashMap<>();

        public DirDataSource(Path mcDir, String displayName, String subtitle) {
            this.root = mcDir.toAbsolutePath().normalize();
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

        public InputStream stream(String path) throws IOException { return Files.newInputStream(checkedPath(root, resolveSafe(path))); }
        public long size(String path) {
            try { checkedPath(root, resolveSafe(path)); } catch (IOException e) { return 0; }
            long[] cached = statCache.get(normalizeRel(path));
            if (cached != null) return cached[0];
            try { return Files.size(resolveSafe(path)); } catch (IOException e) { return 0; }
        }
        public long lastModified(String path) {
            try { checkedPath(root, resolveSafe(path)); } catch (IOException e) { return 0; }
            long[] cached = statCache.get(normalizeRel(path));
            if (cached != null) return cached[1];
            try { return Files.getLastModifiedTime(resolveSafe(path)).toMillis(); } catch (IOException e) { return 0L; }
        }

        private Path resolveSafe(String relPath) {
            String clean = normalizeRel(relPath);
            Path resolved = clean.isEmpty() ? root : root.resolve(clean).normalize();
            if (!resolved.startsWith(root)) {
                throw new IllegalArgumentException("Path escapes source root: " + relPath);
            }
            return resolved;
        }

        @Override public List<Long> fileStamp(String path) throws IOException {
            Path file = checkedPath(root, resolveSafe(path));
            java.nio.file.attribute.BasicFileAttributes attrs = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class);
            if (!attrs.isRegularFile()) throw ZipDataSource.invalid();
            return java.util.Arrays.asList(attrs.size(), attrs.lastModifiedTime().toMillis());
        }

        public boolean exists(String relPath) { return exists(relPath, path -> {}); }

        @Override public boolean exists(String relPath, Consumer<String> unreadable) {
            try {
                Path file = checkedPath(root, resolveSafe(relPath));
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
            try { checkedPath(root, dir); } catch (IOException e) { unreadable.accept(relDir); return Collections.emptyList(); }
            if (Files.notExists(dir) || Files.isRegularFile(dir)) return Collections.emptyList();
            List<String> out = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    MigrationProgress.checkCancelled();
                    try {
                        checkedPath(root, p);
                        if (directoriesOnly) {
                            java.nio.file.attribute.BasicFileAttributes attrs = Files.readAttributes(p,
                                java.nio.file.attribute.BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
                            if (attrs.isRegularFile()) continue;
                            if (!attrs.isDirectory()) throw ZipDataSource.invalid();
                        }
                    } catch (IOException | SecurityException e) { unreadable.accept(root.relativize(p).toString().replace('\\', '/')); continue; }
                    out.add(p.getFileName().toString());
                }
            } catch (IOException | java.nio.file.DirectoryIteratorException | SecurityException failure) {
                unreadable.accept(relDir);
            }
            Collections.sort(out);
            return out;
        }

        public List<String> listFilesRecursive(String relDir) {
            return listFilesRecursive(relDir, path -> {});
        }

        @Override public List<String> listFilesRecursive(String relDir, Consumer<String> unreadable) {
            Path dir = resolveSafe(relDir);
            try { checkedPath(root, dir); } catch (IOException e) { unreadable.accept(relDir); return Collections.emptyList(); }
            if (Files.isSymbolicLink(dir)) {
                unreadable.accept(relDir);
                return Collections.emptyList();
            }
            if (Files.notExists(dir) || Files.isRegularFile(dir)) return Collections.emptyList();
            final List<String> out = new ArrayList<>();
            try {
                Files.walkFileTree(dir, new java.nio.file.SimpleFileVisitor<Path>() {
                    @Override
                    public java.nio.file.FileVisitResult preVisitDirectory(
                            Path d, java.nio.file.attribute.BasicFileAttributes attrs) {
                        MigrationProgress.checkCancelled();
                        try { checkedPath(root, d); } catch (IOException e) { unreadable.accept(root.relativize(d).toString().replace('\\', '/')); return java.nio.file.FileVisitResult.SKIP_SUBTREE; }
                        if (attrs.isSymbolicLink()) {
                            unreadable.accept(root.relativize(d).toString().replace('\\', '/'));
                            return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                        }
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFile(
                            Path p, java.nio.file.attribute.BasicFileAttributes attrs) {
                        MigrationProgress.checkCancelled();
                        try { checkedPath(root, p); } catch (IOException e) { unreadable.accept(root.relativize(p).toString().replace('\\', '/')); return java.nio.file.FileVisitResult.CONTINUE; }
                        if (attrs.isRegularFile() && !attrs.isSymbolicLink()) {
                            String rel = root.relativize(p).toString().replace('\\', '/');
                            out.add(rel);
                            statCache.put(rel, new long[]{attrs.size(), attrs.lastModifiedTime().toMillis()});
                        } else {
                            // Do not silently present a partially traversed unpacked pack.
                            unreadable.accept(root.relativize(p).toString().replace('\\', '/'));
                        }
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException exc) {
                        unreadable.accept(root.relativize(file).toString().replace('\\', '/'));
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult postVisitDirectory(Path d, IOException exc) {
                        if (exc != null) unreadable.accept(root.relativize(d).toString().replace('\\', '/'));
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException failure) {
                unreadable.accept(relDir);
            }
            Collections.sort(out);
            return out;
        }

        public byte[] readFile(String relPath) throws IOException {
            return gtnhclienttweaks.codec.BoundedInput.read(checkedPath(root, resolveSafe(relPath)));
        }

        @Override public List<String> completeTree(String dir) throws IOException {
            final Path base = root.toRealPath();
            final List<String> result = new ArrayList<>();
            Path start = checkedPath(root, resolveSafe(dir));
            if (!Files.isDirectory(start)) throw ZipDataSource.invalid();
            Files.walkFileTree(start, new java.nio.file.SimpleFileVisitor<Path>() {
                @Override
                public java.nio.file.FileVisitResult preVisitDirectory(
                        Path d, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                    Path rel = root.relativize(d);
                    if (attrs.isSymbolicLink() || !d.toRealPath().equals(base.resolve(rel))) {
                        throw ZipDataSource.invalid();
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFile(
                        Path p, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                    if (attrs.isSymbolicLink() || !attrs.isRegularFile()) {
                        throw ZipDataSource.invalid();
                    }
                    String name = root.relativize(p).toString().replace(java.io.File.separatorChar, '/');
                    if (!validateZipPath(name).equals(name)) {
                        throw ZipDataSource.invalid();
                    }
                    result.add(name);
                    // Refresh cached attributes so WorldSave.verify() always observes current disk metadata.
                    statCache.put(name, new long[]{attrs.size(), attrs.lastModifiedTime().toMillis()});
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                    throw exc;
                }
            });
            Collections.sort(result);
            return result;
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
            return java.util.Arrays.asList(size(path), lastModified(path), entry.getCrc());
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
