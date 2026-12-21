package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Lazy-loaded offline catalog of official Forge .cfg defaults across supported GTNH versions.
 */
public final class PackCfgCatalog {
    private static final String RESOURCE = "/assets/gtnhclienttweaks/pack-cfgs.json.gz";

    private final List<String> versions;
    private final Map<String, FileEntry> files;

    private static final class FileEntry {
        final Object hash;
        final Map<String, Object> keys;

        FileEntry(Object hash, Map<String, Object> keys) {
            this.hash = hash;
            this.keys = keys;
        }
    }

    private static final class Holder {
        static final PackCfgCatalog INSTANCE = load();
    }

    private PackCfgCatalog(List<String> versions, Map<String, FileEntry> files) {
        this.versions = versions;
        this.files = files;
    }

    private static PackCfgCatalog load() {
        try (InputStream raw = PackCfgCatalog.class.getResourceAsStream(RESOURCE)) {
            if (raw == null) return empty();
            try (GZIPInputStream gz = new GZIPInputStream(raw)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(262144);
                byte[] buf = new byte[16384];
                int n;
                while ((n = gz.read(buf)) != -1) out.write(buf, 0, n);
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                Map<String, Object> root = MiniJson.asObject(MiniJson.parseMetadata(text));
                if (root == null) return empty();
                List<Object> verRaw = MiniJson.asArray(root.get("versions"));
                Map<String, Object> filesRaw = MiniJson.asObject(root.get("files"));
                if (verRaw == null || verRaw.isEmpty() || filesRaw == null || filesRaw.isEmpty()) return empty();
                List<String> versions = new java.util.ArrayList<>(verRaw.size());
                for (Object v : verRaw) {
                    if (v instanceof String) versions.add((String) v);
                }
                if (versions.isEmpty()) return empty();
                Map<String, FileEntry> files = new LinkedHashMap<>(filesRaw.size() * 2);
                for (Map.Entry<String, Object> e : filesRaw.entrySet()) {
                    Map<String, Object> obj = MiniJson.asObject(e.getValue());
                    if (obj == null) continue;
                    Object hash = obj.get("hash");
                    Map<String, Object> keys = MiniJson.asObject(obj.get("keys"));
                    if (hash == null || keys == null || keys.isEmpty()) continue;
                    files.put(e.getKey(), new FileEntry(hash, keys));
                }
                if (files.isEmpty()) return empty();
                return new PackCfgCatalog(Collections.unmodifiableList(versions), Collections.unmodifiableMap(files));
            }
        } catch (IOException | IllegalArgumentException ignored) {
            return empty();
        }
    }

    private static PackCfgCatalog empty() {
        return new PackCfgCatalog(Collections.<String>emptyList(), Collections.<String, FileEntry>emptyMap());
    }

    private static String normalizeVersion(PackCfgCatalog cat, String label) {
        String v = label == null ? "" : label.trim().replaceFirst("^GTNH\\s+", "");
        return !v.isEmpty() && cat.versions.contains(v) ? v : "";
    }

    private static String resolveRule(Object rule, String version, List<String> allVersions) {
        if (rule == null) return null;
        if (rule instanceof String) return (String) rule;
        Map<String, Object> map = MiniJson.asObject(rule);
        if (map == null || version.isEmpty()) return null;
        Object val = map.get(version);
        return val instanceof String ? (String) val : null;
    }

    public static boolean hasVersion(String label) {
        PackCfgCatalog cat = Holder.INSTANCE;
        return !normalizeVersion(cat, label).isEmpty();
    }

    public static Set<String> paths() {
        return Holder.INSTANCE.files.keySet();
    }

    public static boolean contains(String relPath) {
        return relPath != null && Holder.INSTANCE.files.containsKey(relPath);
    }

    public static boolean hasFileInVersion(String relPath, String label) {
        PackCfgCatalog cat = Holder.INSTANCE;
        String version = normalizeVersion(cat, label);
        if (version.isEmpty() || relPath == null) return false;
        FileEntry entry = cat.files.get(relPath);
        return entry != null && resolveRule(entry.hash, version, cat.versions) != null;
    }

    public static boolean matchesOfficialHash(String relPath, String label, String sha256) {
        if (sha256 == null || sha256.isEmpty() || relPath == null) return false;
        PackCfgCatalog cat = Holder.INSTANCE;
        String version = normalizeVersion(cat, label);
        if (version.isEmpty()) return false;
        FileEntry entry = cat.files.get(relPath);
        if (entry == null) return false;
        String expected = resolveRule(entry.hash, version, cat.versions);
        return expected != null && expected.equalsIgnoreCase(sha256);
    }

    public static String defaultValue(String relPath, String label, String key) {
        if (relPath == null || key == null) return null;
        PackCfgCatalog cat = Holder.INSTANCE;
        String version = normalizeVersion(cat, label);
        if (version.isEmpty()) return null;
        FileEntry entry = cat.files.get(relPath);
        if (entry == null) return null;
        return resolveRule(entry.keys.get(key), version, cat.versions);
    }

    public static boolean defaultChanged(String relPath, String srcLabel, String dstLabel, String key) {
        String a = defaultValue(relPath, srcLabel, key);
        String b = defaultValue(relPath, dstLabel, key);
        return a != null && b != null && !sameValue(key, a, b);
    }

    private static boolean sameValue(String key, String a, String b) {
        if (a.equals(b)) return true;
        if (key.contains(".I:")) {
            try {
                return Long.parseLong(a) == Long.parseLong(b);
            } catch (NumberFormatException ignored) {}
        } else if (key.contains(".D:")) {
            try {
                return Double.parseDouble(a) == Double.parseDouble(b);
            } catch (NumberFormatException ignored) {}
        }
        return false;
    }
}
