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
            if (rule == null || rule.equals(entry.getValue())) return true;
            if (entry.getKey().contains(".S:") || entry.getKey().contains(".D:")) {
                try {
                    return Double.parseDouble(rule.toString()) == Double.parseDouble(entry.getValue());
                } catch (NumberFormatException ignored) {}
            }
            return false;
        });
    }
}
