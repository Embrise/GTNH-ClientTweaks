package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.codec.MiniJson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Generated offline from the supported pack ZIPs. No configuration is enabled by this catalog. */
public final class PackCatalog {
    private static final Map<String,Object> ROOT = load();
    static final Map<String,Object> MODS = MiniJson.asObject(ROOT.get("mods"));
    private static final Map<String,Object> DEFAULTS = MiniJson.asObject(ROOT.get("defaults"));

    private PackCatalog() {}

    private static Map<String,Object> load() {
        try (InputStream in = PackCatalog.class.getResourceAsStream("/assets/gtnhclienttweaks/packs.json")) {
            if (in == null) return Collections.emptyMap();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bytes.write(buf, 0, n);
            Map<String,Object> result = MiniJson.asObject(MiniJson.parseMetadata(
                new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
            if (result != null && MiniJson.asArray(result.get("versions")) != null) return result;
        } catch (IOException | IllegalArgumentException ignored) {}
        return Collections.emptyMap();
    }

    static String version(String label) {
        String v = label == null ? "" : label.trim().replaceFirst("^GTNH\\s+", "");
        return !ROOT.isEmpty() && MiniJson.asArray(ROOT.get("versions")).contains(v) ? v : "";
    }

    public static boolean hasVersion(String label) {
        return !version(label).isEmpty();
    }

    public static String defaultValue(String path, String label, String key) {
        if (path == null || key == null) return null;
        String version = version(label);
        if (version.isEmpty()) return null;
        // These three registrations were checked in the four official 2.9.0–2.9.3 JAR sets:
        // HEE CompendiumEventsClient.<init>, GT ArmorActionManager.init, DE KeyInputHandler.<init>
        // (DE's dreamcraft branch, confirmed by the corresponding GTNewHorizonsCoreMod metadata).
        if ("options.txt".equals(path)) {
            switch (version) {
                case "2.9.0":
                    switch (key) {
                        case "key_key.openCompendium": return "25";
                        case "key_key.gt.open_radial_menu": return "24";
                        case "key_key.placeItem": return "47";
                        default: return null;
                    }
                case "2.9.1": case "2.9.2":
                    switch (key) {
                        case "key_key.openCompendium": case "key_key.placeItem": return "0";
                        case "key_key.gt.open_radial_menu": return "24";
                        default: return null;
                    }
                case "2.9.3":
                    switch (key) {
                        case "key_key.openCompendium": case "key_key.placeItem": case "key_key.gt.open_radial_menu": return "0";
                        default: return null;
                    }
                default: return null;
            }
        }
        if (DEFAULTS == null) return null;
        Map<String,Object> fields = MiniJson.asObject(DEFAULTS.get(path));
        if (fields == null) return null;
        Object rule = fields.get(key);
        if (rule == null) return null;
        if (rule instanceof String) return (String) rule;
        if (rule instanceof Map) {
            Object val = MiniJson.asObject(rule).get(version);
            return val instanceof String ? (String) val : null;
        }
        return null;
    }

    public static boolean defaultChanged(String path, String srcLabel, String dstLabel, String key) {
        String a = defaultValue(path, srcLabel, key);
        String b = defaultValue(path, dstLabel, key);
        return a != null && b != null && !sameValue(key, a, b);
    }

    public static boolean sameValue(String key, String a, String b) {
        if (a == null || b == null) return a == b;
        if (a.equals(b)) return true;
        if (key != null && key.contains(".I:")) {
            try {
                return Long.parseLong(a) == Long.parseLong(b);
            } catch (NumberFormatException ignored) {}
        } else if (key != null && (key.contains(".D:") || key.contains(".S:"))) {
            try {
                double da = Double.parseDouble(a), db = Double.parseDouble(b);
                return Double.isFinite(da) && Double.isFinite(db) && da == db;
            } catch (NumberFormatException ignored) {}
        }
        return false;
    }

    /** Filter native pack settings only. Key bindings and other explicit personal preferences are independent. */
    public static void filterDefaults(String path, String label, Map<String,String> values) {
        String version = version(label);
        if (DEFAULTS == null) {
            values.clear();
            return;
        }
        Map<String,Object> fields = MiniJson.asObject(DEFAULTS.get(path));
        if (fields == null) return;
        values.entrySet().removeIf(entry -> {
            Object rule = fields.get(entry.getKey());
            if (rule == null) return false;
            if (version.isEmpty()) return true;
            if (rule instanceof Map) rule = MiniJson.asObject(rule).get(version);
            return rule == null || sameValue(entry.getKey(), rule.toString(), entry.getValue());
        });
    }
}
