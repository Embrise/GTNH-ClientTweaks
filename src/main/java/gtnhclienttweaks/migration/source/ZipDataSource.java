package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.MigrationProgress;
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
    private final ZipFile zip;
    private final Map<String, ZipEntry> entries = new LinkedHashMap<>();
    private final TransferManifest manifest;

    public ZipDataSource(Path path) throws IOException {
        path = path.toAbsolutePath().normalize();
        zip = new ZipFile(path.toFile(), StandardCharsets.UTF_8);
        try {
            manifest = TransferManifest.read(zip, path);
            indexEntries();
        } catch (IOException | RuntimeException e) {
            zip.close();
            throw e;
        }
    }

    private void indexEntries() throws IOException {
        Set<String> files = new LinkedHashSet<>(), dirs = new LinkedHashSet<>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            MigrationProgress.checkCancelled();
            ZipEntry e = en.nextElement();
            String physical = validateZipPath(e.getName());
            if (!physical.equals(e.getName())) throw invalid();
            String path = manifest.logicalName(physical);
            String key = path.toLowerCase(Locale.ROOT);
            for (int slash = key.indexOf('/'); slash >= 0; slash = key.indexOf('/', slash + 1)) {
                String parent = key.substring(0, slash);
                if (files.contains(parent)) throw invalid();
                dirs.add(parent);
            }
            if (e.isDirectory() || key.isEmpty() || dirs.contains(key) || !files.add(key))
                throw invalid();
            if (!TransferManifest.ENTRY.equals(path)) {
                var info = manifest.files.get(path);
                if (info == null || info.size() != e.getSize()) throw invalid();
            }
            entries.put(path, e);
        }
    }

    @Override public boolean isArchive() { return true; }

    // Check CRC and declared digests before the first target write.
    @Override public void verifyContents(MigrationProgress.Listener progress) throws IOException {
        int count = 0;
        int total = Math.max(1, entries.size() - 1);
        byte[] buf = new byte[65536];
        java.security.MessageDigest sha = Sha256.sha256Digest();
        for (Map.Entry<String, ZipEntry> entry : entries.entrySet()) {
            if (entry.getKey().equals(TransferManifest.ENTRY)) continue;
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
                    sha.update(buf, 0, n);
                }
            }
            if (bytes != e.getSize() || crc.getValue() != e.getCrc()) throw invalid();
            if (!manifest.matches(entry.getKey(), sha.digest()))
                throw invalid();
        }
        if (progress != null && count > 0)
            progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.check", count, total), count, total);
    }

    @Override public DiscoveredSource description() { return manifest.source; }
    @Override public Object modSnapshot() { return manifest.mods; }
    @Override public String displayName() { return manifest.source.displayName; }
    @Override public String subtitle() { return manifest.source.subtitle; }
    @Override public String sourceInstance() { return manifest.source.sourceInstance; }
    @Override public String modpackVersion() { return manifest.source.modpackVersion; }

    @Override public boolean exists(String relPath, Consumer<String> unreadable) {
        String p = normalizeRel(relPath);
        if (entries.containsKey(p)) return true;
        String prefix = p + "/";
        for (String k : entries.keySet()) {
            if (k.startsWith(prefix)) return true;
        }
        return false;
    }

    @Override public List<String> listChildren(String relDir, Consumer<String> unreadable) {
        return listChildren(relDir, false);
    }

    @Override public List<String> listDirectories(String relDir, Consumer<String> unreadable) {
        return listChildren(relDir, true);
    }

    private List<String> listChildren(String relDir, boolean directoriesOnly) {
        String prefix = normalizeRel(relDir);
        if (!prefix.isEmpty()) prefix += "/";
        Set<String> children = new LinkedHashSet<>();
        for (String k : entries.keySet()) {
            MigrationProgress.checkCancelled();
            if (k.startsWith(prefix)) {
                String rest = k.substring(prefix.length());
                int slash = rest.indexOf('/');
                if (slash >= 0) children.add(rest.substring(0, slash));
                else if (!directoriesOnly) children.add(rest);
            }
        }
        List<String> out = new ArrayList<>(children);
        Collections.sort(out);
        return out;
    }

    @Override public List<String> listFilesRecursive(String relDir, Consumer<String> unreadable) {
        String prefix = normalizeRel(relDir);
        if (!prefix.isEmpty()) prefix += "/";
        List<String> out = new ArrayList<>();
        for (String k : entries.keySet()) {
            if (k.startsWith(prefix)) out.add(k);
        }
        Collections.sort(out);
        return out;
    }

    @Override public Map<String, List<Long>> completeTreeStamps(String dir) throws IOException {
        Map<String, List<Long>> result = new LinkedHashMap<>();
        for (String path : listFilesRecursive(dir, ignored -> {})) result.put(path, fileStamp(path));
        return result;
    }

    @Override public List<Long> fileStamp(String path) throws IOException {
        ZipEntry entry = entries.get(normalizeRel(path));
        if (entry == null || entry.getCrc() < 0) throw invalid();
        return java.util.Arrays.asList(Math.max(0, entry.getSize()), Math.max(0L, entry.getTime()), entry.getCrc());
    }

    @Override public OpenedFile openObserved(String path) throws IOException {
        ZipEntry entry = entries.get(normalizeRel(path));
        if (entry == null) throw new IOException("Missing zip entry: " + path);
        if (entry.getSize() < 0 || entry.getCrc() < 0) throw invalid();
        OpenedFile file = new OpenedFile(zip.getInputStream(entry), entry.getSize(), Math.max(0L, entry.getTime()), entry.getCrc());
        return manifest.payload(entry.getName(), file);
    }

    public void close() throws IOException {
        zip.close();
    }
}
