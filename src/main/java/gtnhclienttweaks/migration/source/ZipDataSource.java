package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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

import static gtnhclienttweaks.migration.source.DataSource.*;

public final class ZipDataSource implements DataSource {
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

    @Override public boolean isArchive() { return true; }

    // Check CRC and declared digests before the first target write.
    @Override public void verifyContents(MigrationItem.ProgressListener progress) throws IOException {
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
