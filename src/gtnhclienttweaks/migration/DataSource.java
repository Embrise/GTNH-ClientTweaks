package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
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
    List<String> listChildren(String relDir);
    List<String> listFilesRecursive(String relDir);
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

    final class ZipMeta {
        public final String sourceInstance;
        public final String modpackVersion;
        public final String exportedAt;
        public final String note;
        public final String modVersion;
        public final int personalCount;
        public final int multiplayerCount;
        public final int worldCount;
        public final int extraCount;
        public final int customCfgCount;
        public final int fileCount;
        public final List<String> worldNames;

        public ZipMeta(String sourceInstance, String modpackVersion, String exportedAt, String note) {
            this(sourceInstance, modpackVersion, exportedAt, note, "");
        }

        public ZipMeta(String sourceInstance, String modpackVersion, String exportedAt, String note, String modVersion) {
            this(sourceInstance, modpackVersion, exportedAt, note, modVersion,
                0, 0, 0, 0, 0, Collections.<String>emptyList());
        }

        public ZipMeta(
            String sourceInstance,
            String modpackVersion,
            String exportedAt,
            String note,
            String modVersion,
            int personalCount,
            int multiplayerCount,
            int worldCount,
            int extraCount,
            int fileCount,
            List<String> worldNames
        ) {
            this(sourceInstance, modpackVersion, exportedAt, note, modVersion,
                personalCount, multiplayerCount, worldCount, extraCount, 0, fileCount, worldNames);
        }

        public ZipMeta(
            String sourceInstance,
            String modpackVersion,
            String exportedAt,
            String note,
            String modVersion,
            int personalCount,
            int multiplayerCount,
            int worldCount,
            int extraCount,
            int customCfgCount,
            int fileCount,
            List<String> worldNames
        ) {
            this.sourceInstance = sourceInstance == null ? "" : sourceInstance;
            this.modpackVersion = modpackVersion == null ? "" : modpackVersion;
            this.exportedAt = exportedAt == null ? "" : exportedAt;
            this.note = note == null ? "" : note;
            this.modVersion = modVersion == null ? "" : modVersion;
            this.personalCount = personalCount;
            this.multiplayerCount = multiplayerCount;
            this.worldCount = worldCount;
            this.extraCount = extraCount;
            this.customCfgCount = customCfgCount;
            this.fileCount = fileCount;
            this.worldNames = worldNames == null || worldNames.isEmpty()
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(worldNames));
        }
    }

    static ZipMeta peekZipMeta(Path zipPath) {
        if (zipPath == null || !Files.isRegularFile(zipPath)) return null;
        try (ZipFile zip = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry manifest = zip.getEntry(SourceInfo.MANIFEST_ENTRY);
            if (manifest == null || manifest.isDirectory() || manifest.getSize() < 0
                    || manifest.getSize() > ZipDataSource.MAX_MANIFEST) {
                return null;
            }
            byte[] raw = ZipDataSource.readEntry(zip, manifest);
            CRC32 crc = new CRC32();
            crc.update(raw);
            if (crc.getValue() != manifest.getCrc()) return null;
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parseMetadata(text));
            List<Object> items = obj == null ? null : MiniJson.asArray(obj.get("items"));
            if (obj == null || !(obj.get("formatVersion") instanceof Number)
                    || !"1".equals(obj.get("formatVersion").toString())
                    || items == null) {
                return null;
            }
            String src = MiniJson.asString(obj.get("sourceInstance"), "").trim();
            String packVer = MiniJson.asString(obj.get("modpackVersion"), "").trim();
            String at = MiniJson.asString(obj.get("exportedAt"), "").trim();
            String note = SourceInfo.normalizeNote(MiniJson.asString(obj.get("note"), ""));
            String modVer = MiniJson.asString(obj.get("modVersion"), "").trim();
            int personalCount = 0, multiplayerCount = 0, worldCount = 0, extraCount = 0, customCfgCount = 0;
            Set<String> worldSet = new LinkedHashSet<>();
            for (Object entry : items) {
                Map<String, Object> row = MiniJson.asObject(entry);
                if (row == null) continue;
                String catName = MiniJson.asString(row.get("category"), "").trim();
                if (catName.isEmpty()) continue;
                try {
                    MigrationItem.Category cat = MigrationItem.Category.valueOf(catName);
                    if (cat == MigrationItem.Category.WORLD) {
                        worldCount++;
                        String worldTitle = MiniJson.asString(row.get("summary"), "").trim();
                        if (worldTitle.isEmpty()) worldTitle = MiniJson.asString(row.get("key"), "").trim();
                        if (!worldTitle.isEmpty()) worldSet.add(worldTitle);
                    } else if (cat.personal() || cat == MigrationItem.Category.NEI_GLOBAL) {
                        personalCount++;
                    } else if (cat == MigrationItem.Category.SERVERS_DAT
                            || cat == MigrationItem.Category.JM_MP
                            || cat == MigrationItem.Category.VP_CLIENT
                            || cat == MigrationItem.Category.TC_NODES) {
                        multiplayerCount++;
                    } else if (cat == MigrationItem.Category.CUSTOM_CFG) {
                        customCfgCount++;
                    } else {
                        extraCount++;
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
            int fileCount = 0;
            Map<String, Object> sha = MiniJson.asObject(obj.get("sha256"));
            if (sha != null) {
                fileCount = sha.size();
            } else {
                Enumeration<? extends ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    MigrationProgress.checkCancelled();
                    ZipEntry ze = en.nextElement();
                    if (!ze.isDirectory() && !SourceInfo.MANIFEST_ENTRY.equals(ze.getName())) {
                        fileCount++;
                    }
                }
            }
            return new ZipMeta(src, packVer, at, note, modVer,
                personalCount, multiplayerCount, worldCount, extraCount, customCfgCount, fileCount,
                new ArrayList<>(worldSet));
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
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

        public InputStream stream(String path) throws IOException { return Files.newInputStream(resolveSafe(path)); }
        public long size(String path) {
            long[] cached = statCache.get(normalizeRel(path));
            if (cached != null) return cached[0];
            try { return Files.size(resolveSafe(path)); } catch (IOException e) { return 0; }
        }
        public long lastModified(String path) {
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

        public boolean exists(String relPath) {
            return Files.exists(resolveSafe(relPath));
        }

        public List<String> listChildren(String relDir) {
            Path dir = resolveSafe(relDir);
            if (!Files.isDirectory(dir)) return Collections.emptyList();
            List<String> out = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    MigrationProgress.checkCancelled();
                    out.add(p.getFileName().toString());
                }
            } catch (IOException ignored) {
            }
            Collections.sort(out);
            return out;
        }

        public List<String> listFilesRecursive(String relDir) {
            Path dir = resolveSafe(relDir);
            if (!Files.isDirectory(dir)) return Collections.emptyList();
            final List<String> out = new ArrayList<>();
            try {
                Files.walkFileTree(dir, new java.nio.file.SimpleFileVisitor<Path>() {
                    @Override
                    public java.nio.file.FileVisitResult preVisitDirectory(
                            Path d, java.nio.file.attribute.BasicFileAttributes attrs) {
                        MigrationProgress.checkCancelled();
                        if (attrs.isSymbolicLink()) return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFile(
                            Path p, java.nio.file.attribute.BasicFileAttributes attrs) {
                        MigrationProgress.checkCancelled();
                        if (attrs.isRegularFile() && !attrs.isSymbolicLink()) {
                            String rel = root.relativize(p).toString().replace('\\', '/');
                            out.add(rel);
                            statCache.put(rel, new long[]{attrs.size(), attrs.lastModifiedTime().toMillis()});
                        }
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException exc) {
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException ignored) {
            }
            Collections.sort(out);
            return out;
        }

        public byte[] readFile(String relPath) throws IOException {
            return Files.readAllBytes(resolveSafe(relPath));
        }

        @Override public List<String> completeTree(String dir) throws IOException {
            final Path base = root.toRealPath();
            final List<String> result = new ArrayList<>();
            Path start = resolveSafe(dir);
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

        static final int MAX_MANIFEST = 16 * 1024 * 1024;
        private Map<String, Object> hashes;

        static IOException invalid() {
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
            CRC32 crc = new CRC32();
            crc.update(raw);
            if (crc.getValue() != manifest.getCrc()) throw invalid();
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
        void verifyContents(MigrationItem.ProgressListener progress) throws IOException {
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

        private byte[] readEntry(ZipEntry e) throws IOException {
            return readEntry(zip, e);
        }

        static byte[] readEntry(ZipFile zipFile, ZipEntry e) throws IOException {
            try (InputStream in = zipFile.getInputStream(e)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if ((long) out.size() + n > e.getSize()) throw invalid();
                    out.write(buf, 0, n);
                }
                if (out.size() != e.getSize()) throw invalid();
                return out.toByteArray();
            }
        }

        public void close() throws IOException {
            zip.close();
        }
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
            if (part.indexOf(':') >= 0 || part.endsWith(" ") || part.endsWith(".")
                    || part.chars().anyMatch(c -> c < 32)) throw ZipDataSource.invalid();
            if ("..".equals(part)) throw new IOException("Unsafe zip path traversal: " + rawName);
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
