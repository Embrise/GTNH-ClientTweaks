package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.MigrationItem;
import gtnhclienttweaks.migration.MigrationProgress;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.*;

/** One entry per physical JAR. Never load classes, open config files or follow links. */
final class Inventory {
    static final int LIMIT = 1024;
    private static final int CACHE_LIMIT = 2048;
    private static final Map<Path, CachedFile> CACHE = new LinkedHashMap<Path, CachedFile>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Path, CachedFile> eldest) {
            return size() > CACHE_LIMIT;
        }
    };
    private static long cacheHits, cacheMisses;

    private static final class CachedFile {
        final long size;
        final FileTime modified;
        final String hash, displayName;
        final boolean metaLoaded;
        final Map<String,String> metaIds;

        CachedFile(long size, FileTime modified, String hash,
                   boolean metaLoaded, Map<String,String> metaIds, String displayName) {
            this.size = size;
            this.modified = modified;
            this.hash = hash;
            this.metaLoaded = metaLoaded;
            this.metaIds = metaIds;
            this.displayName = displayName == null ? "" : displayName;
        }
    }

    static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
            cacheHits = 0L;
            cacheMisses = 0L;
        }
    }

    static long cacheHits() {
        synchronized (CACHE) { return cacheHits; }
    }

    static long cacheMisses() {
        synchronized (CACHE) { return cacheMisses; }
    }

    final List<Entry> entries = new ArrayList<>();
    final Set<String> officialIds = new HashSet<>();
    final String version;
    boolean complete = true;

    static final class Entry {
        final Map<String,String> ids = new TreeMap<>();
        String hash = "", name = "", displayName = "";
        boolean enabled, bundled, replacement;
    }

    static final class Listing {
        final List<Path> files = new ArrayList<>();
        boolean complete = true;
    }

    private Inventory(String label) {
        version = PackCatalog.version(label);
        if (version.isEmpty() || PackCatalog.MODS == null) return;
        for (Object raw : PackCatalog.MODS.values()) {
            Map<String,Object> mod = MiniJson.asObject(raw);
            if (includes(mod, "versions")) {
                for (Object id : MiniJson.asArray(mod.get("ids"))) officialIds.add((String) id);
            }
        }
    }

    private boolean includes(Map<String,Object> mod, String key) {
        return mod != null && mod.containsKey(key) && MiniJson.asArray(mod.get(key)).contains(version);
    }

    static Listing listFiles(Path root) {
        Listing listing = new Listing();
        Path mods = root.resolve("mods");
        if (!Files.isDirectory(mods, LinkOption.NOFOLLOW_LINKS)) {
            listing.complete = false;
            return listing;
        }
        collect(mods, listing);
        Path nested = mods.resolve("1.7.10");
        if (!Files.notExists(nested, LinkOption.NOFOLLOW_LINKS)) collect(nested, listing);
        return listing;
    }

    private static void collect(Path dir, Listing listing) {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            listing.complete = false;
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path file : files) {
                MigrationProgress.checkCancelled();
                String name = file.getFileName().toString();
                String lower = name.toLowerCase(Locale.ROOT);
                if (!lower.endsWith(".jar") && !lower.endsWith(".jar.disabled")) continue;
                if (listing.files.size() >= LIMIT) { listing.complete = false; break; }
                listing.files.add(file);
            }
        } catch (IOException | DirectoryIteratorException | SecurityException unreadable) {
            listing.complete = false;
        }
    }

    static Inventory scan(Path root, String label) {
        return scan(root, label, listFiles(root), null, 0, 0);
    }

    static Inventory scan(Path root, String label, Listing listing,
                          MigrationItem.ProgressListener progress, int progressOffset, int progressTotal) {
        Inventory result = new Inventory(label);
        result.complete = listing.complete;
        byte[] buffer = new byte[65536];
        int total = listing.files.size();
        for (int i = 0; i < total; i++) {
            MigrationProgress.checkCancelled();
            int index = i + 1;
            if (progress != null && progressTotal > 0 && (index == 1 || index % 8 == 0 || index == total)) {
                MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.mods.scanning"),
                    progressOffset + index, progressTotal);
            }
            Path file = listing.files.get(i);
            String name = file.getFileName().toString();
            String lower = name.toLowerCase(Locale.ROOT);
            Entry entry = new Entry();
            entry.name = clean(name);
            entry.enabled = lower.endsWith(".jar");
            Path key = null;
            try {
                BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther()
                        || attrs.size() > JarMetadata.MAX_ARCHIVE_BYTES) throw new IOException();
                long size = attrs.size();
                FileTime modified = attrs.lastModifiedTime();
                key = file.toAbsolutePath().normalize();
                CachedFile cached;
                synchronized (CACHE) {
                    cached = CACHE.get(key);
                }
                boolean validCache = cached != null && cached.size == size && cached.modified.equals(modified);
                if (validCache) {
                    entry.hash = cached.hash;
                    Map<String,Object> known = PackCatalog.MODS == null ? null :
                        MiniJson.asObject(PackCatalog.MODS.get(entry.hash));
                    if (result.includes(known, "versions")) {
                        entry.bundled = entry.enabled != result.includes(known, "disabled");
                        for (Object id : MiniJson.asArray(known.get("ids"))) entry.ids.put((String) id, "");
                        synchronized (CACHE) { cacheHits++; }
                    } else if (cached.metaLoaded) {
                        entry.ids.putAll(cached.metaIds);
                        entry.displayName = cached.displayName;
                        synchronized (CACHE) { cacheHits++; }
                        if (!entry.ids.isEmpty()) {
                            if (entry.ids.size() == 1 && entry.ids.containsKey("gtnhclienttweaks")) continue;
                            entry.replacement = !Collections.disjoint(result.officialIds, entry.ids.keySet());
                        }
                    } else {
                        synchronized (CACHE) { cacheMisses++; }
                        readMeta(file, entry);
                        CachedFile updated = new CachedFile(size, modified, entry.hash, true,
                            Collections.unmodifiableMap(new TreeMap<>(entry.ids)), entry.displayName);
                        synchronized (CACHE) { CACHE.put(key, updated); }
                        if (!entry.ids.isEmpty()) {
                            if (entry.ids.size() == 1 && entry.ids.containsKey("gtnhclienttweaks")) continue;
                            entry.replacement = !Collections.disjoint(result.officialIds, entry.ids.keySet());
                        }
                    }
                } else {
                    synchronized (CACHE) { cacheMisses++; }
                    MessageDigest digest = Sha256.sha256Digest();
                    try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                        int n;
                        while ((n = in.read(buffer)) >= 0) {
                            MigrationProgress.checkCancelled();
                            digest.update(buffer, 0, n);
                        }
                    }
                    entry.hash = Sha256.toHex(digest.digest());
                    Map<String,Object> known = PackCatalog.MODS == null ? null :
                        MiniJson.asObject(PackCatalog.MODS.get(entry.hash));
                    if (result.includes(known, "versions")) {
                        entry.bundled = entry.enabled != result.includes(known, "disabled");
                        for (Object id : MiniJson.asArray(known.get("ids"))) entry.ids.put((String) id, "");
                        CachedFile stored = new CachedFile(size, modified, entry.hash, false, null, "");
                        synchronized (CACHE) { CACHE.put(key, stored); }
                    } else {
                        readMeta(file, entry);
                        CachedFile stored = new CachedFile(size, modified, entry.hash, true,
                            Collections.unmodifiableMap(new TreeMap<>(entry.ids)), entry.displayName);
                        synchronized (CACHE) { CACHE.put(key, stored); }
                        if (!entry.ids.isEmpty()) {
                            if (entry.ids.size() == 1 && entry.ids.containsKey("gtnhclienttweaks")) continue;
                            entry.replacement = !Collections.disjoint(result.officialIds, entry.ids.keySet());
                        }
                    }
                }
            } catch (IOException | IllegalArgumentException | SecurityException unreadable) {
                if (key != null) {
                    synchronized (CACHE) { CACHE.remove(key); }
                }
                result.complete = false;
                entry.ids.clear();
                entry.displayName = "";
            }
            result.entries.add(entry);
        }
        return result;
    }

    private static void readMeta(Path file, Entry entry) throws IOException {
        List<Object> meta = JarMetadata.read(file);
        if (meta == null || meta.size() > 64) throw new IOException();
        for (Object raw : meta) {
            Map<String,Object> mod = MiniJson.asObject(raw);
            if (mod == null) throw new IOException();
            String id = MiniJson.asString(mod.get("modid"), "");
            String v = clean(MiniJson.asString(mod.get("version"), ""));
            if (!validId(id) || entry.ids.put(id, v.contains("$") ? "" : v) != null)
                throw new IOException();
            if (meta.size() == 1) entry.displayName = clean(MiniJson.asString(mod.get("name"), ""));
        }
    }

    static boolean validId(String id) {
        return !id.isEmpty() && id.length() <= 128 && id.equals(clean(id)) && id.indexOf('/') < 0 && id.indexOf('\\') < 0;
    }

    static String clean(String s) {
        return s.substring(0, Math.min(128, s.length())).replaceAll("[\\p{C}\\u00a7]", "").trim();
    }

    // No local paths, JAR filenames, config values or executable payload in the manifest.
    Map<String,Object> manifest() {
        Map<String,Object> result = new LinkedHashMap<>();
        List<Object> mods = new ArrayList<>();
        boolean readable = complete;
        int remaining = 1024;
        for (Entry e : entries) {
            if (e.bundled) continue;
            if (e.ids.isEmpty() || mods.size() >= 256 || e.ids.size() > remaining) {
                readable = false;
                continue;
            }
            remaining -= e.ids.size();
            Map<String,Object> record = new LinkedHashMap<>();
            record.put("ids", e.ids);
            record.put("sha256", e.hash);
            record.put("enabled", e.enabled);
            mods.add(record);
        }
        result.put("complete", readable);
        result.put("entries", mods);
        return result;
    }

    static Inventory fromManifest(String label, Object raw) {
        Map<String,Object> section = MiniJson.asObject(raw);
        if (section == null) return null;
        List<Object> mods = MiniJson.asArray(section.get("entries"));
        if (mods == null || mods.size() > 256) return null;
        Inventory result = new Inventory(label);
        result.complete = Boolean.TRUE.equals(section.get("complete"));
        int remaining = 1024;
        for (Object item : mods) {
            MigrationProgress.checkCancelled();
            Map<String,Object> record = MiniJson.asObject(item);
            if (record == null || !(record.get("enabled") instanceof Boolean)) return null;
            Map<String,Object> ids = MiniJson.asObject(record.get("ids"));
            if (ids == null || ids.isEmpty() || ids.size() > 64) return null;
            remaining -= ids.size();
            if (remaining < 0) return null;
            Entry e = new Entry();
            e.hash = MiniJson.asString(record.get("sha256"), "");
            if (!e.hash.matches("[0-9a-f]{64}")) return null;
            e.enabled = Boolean.TRUE.equals(record.get("enabled"));
            for (Map.Entry<String,Object> field : ids.entrySet()) {
                if (!validId(field.getKey()) || !(field.getValue() instanceof String)) return null;
                e.ids.put(field.getKey(), clean((String)field.getValue()));
            }
            e.replacement = !Collections.disjoint(result.officialIds, e.ids.keySet());
            result.entries.add(e);
        }
        return result;
    }
}
