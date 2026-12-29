package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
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
        final String hash, displayName;
        final Map<String,String> metaIds;
        final Map<String,JarMetadata.Declaration> declarations;

        CachedFile(Entry entry, boolean official) {
            hash = entry.hash;
            displayName = entry.displayName;
            metaIds = official ? null : Collections.unmodifiableMap(new TreeMap<>(entry.ids));
            declarations = Collections.unmodifiableMap(new TreeMap<>(entry.declarations));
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
    final Set<String> enabledOfficialIds = new HashSet<>();
    final Set<Set<String>> enabledOfficialIdentities = new HashSet<>();
    final String version;
    boolean complete = true;

    static final class Entry {
        final Map<String,String> ids = new TreeMap<>();
        final Map<String,JarMetadata.Declaration> declarations = new TreeMap<>();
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
                Set<String> ids = new HashSet<>();
                for (Object id : MiniJson.asArray(mod.get("ids"))) ids.add((String) id);
                officialIds.addAll(ids);
                if (!includes(mod, "disabled")) {
                    enabledOfficialIds.addAll(ids);
                    enabledOfficialIdentities.add(ids);
                }
            }
        }
    }

    private boolean includes(Map<String,Object> mod, String key) {
        return mod != null && mod.containsKey(key) && MiniJson.asArray(mod.get(key)).contains(version);
    }

    static Listing listFiles(Path root) {
        Listing listing = new Listing();
        Path mods = root.resolve("mods");
        try {
            DataSource.checkedPath(root, mods);
            if (!Files.isDirectory(mods, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            collect(root, mods, listing);
            Path nested = mods.resolve("1.7.10");
            if (!Files.notExists(nested, LinkOption.NOFOLLOW_LINKS)) collect(root, nested, listing);
        } catch (IOException | SecurityException unreadable) {
            listing.complete = false;
        }
        return listing;
    }

    private static void collect(Path root, Path dir, Listing listing) {
        try {
            DataSource.checkedPath(root, dir);
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        } catch (IOException | SecurityException unreadable) {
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
        DataSource.RootBoundary boundary = new DataSource.RootBoundary(root);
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
                boundary.check(file);
                BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther()
                        || attrs.size() > JarMetadata.MAX_ARCHIVE_BYTES) throw new IOException();
                // Size and modification time can survive a launcher replacement.
                MessageDigest digest = Sha256.sha256Digest();
                try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    int n;
                    while ((n = in.read(buffer)) >= 0) {
                        MigrationProgress.checkCancelled();
                        digest.update(buffer, 0, n);
                    }
                }
                entry.hash = Sha256.toHex(digest.digest());
                key = file.toAbsolutePath().normalize();
                Map<String,Object> known = PackCatalog.MODS == null ? null :
                    MiniJson.asObject(PackCatalog.MODS.get(entry.hash));
                boolean official = result.includes(known, "versions");
                CachedFile cached;
                synchronized (CACHE) {
                    cached = CACHE.get(key);
                    if (cached == null || !entry.hash.equals(cached.hash) || !official && cached.metaIds == null) {
                        cached = null;
                        cacheMisses++;
                    } else cacheHits++;
                }
                if (official) {
                    entry.bundled = entry.enabled != result.includes(known, "disabled");
                    for (Object id : MiniJson.asArray(known.get("ids"))) entry.ids.put((String) id, "");
                } else if (cached != null) {
                    entry.ids.putAll(cached.metaIds);
                    entry.declarations.putAll(cached.declarations);
                    entry.displayName = cached.displayName;
                } else readMeta(boundary.check(file), entry);
                if (cached == null) {
                    synchronized (CACHE) { CACHE.put(key, new CachedFile(entry, official)); }
                }
                if (!official) {
                    if (entry.ids.size() == 1 && entry.ids.containsKey("gtnhclienttweaks")) continue;
                    entry.replacement = !Collections.disjoint(result.officialIds, entry.ids.keySet());
                }
            } catch (IOException | IllegalArgumentException | SecurityException unreadable) {
                if (key != null) {
                    synchronized (CACHE) { CACHE.remove(key); }
                }
                result.complete = false;
                entry.ids.clear();
                entry.declarations.clear();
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
            entry.declarations.put(id, new JarMetadata.Declaration(id, mod));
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
