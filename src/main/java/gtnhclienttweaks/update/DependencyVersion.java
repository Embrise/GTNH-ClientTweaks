package gtnhclienttweaks.update;

import gtnhclienttweaks.codec.MiniJson;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Version bounds for third-party mods use their dotted numeric prefix. */
public final class DependencyVersion {
    private DependencyVersion() {}

    /** Shared by the release builder, downloaded manifests and pending update records. */
    public static Map<String, String[]> parseRequiredMods(Object value) {
        Map<String, Object> raw = MiniJson.asObject(value);
        if (raw == null) throw new IllegalArgumentException("requiredMods must be a JSON object");
        Map<String, String[]> result = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> bounds = MiniJson.asObject(entry.getValue());
            if (id.trim().isEmpty() || !id.equals(id.trim()) || !seen.add(id.toLowerCase(Locale.ROOT))
                    || bounds == null || !Set.of("min", "max").containsAll(bounds.keySet()))
                throw new IllegalArgumentException("Invalid or duplicate requiredMods entry: " + id);
            String min = bound(id, bounds, "min"), max = bound(id, bounds, "max");
            if (!min.isEmpty() && !max.isEmpty() && compare(min, max) > 0)
                throw new IllegalArgumentException("Minimum version exceeds maximum for " + id);
            result.put(id, new String[]{min, max});
        }
        return result;
    }

    private static String bound(String id, Map<String, Object> bounds, String name) {
        if (!bounds.containsKey(name)) return "";
        String raw = MiniJson.asString(bounds.get(name), null);
        if (raw == null || !validBound(raw.trim()))
            throw new IllegalArgumentException("Invalid version at requiredMods." + id + "." + name);
        return raw.trim();
    }

    private static boolean validBound(String bound) {
        if (bound.isEmpty()) return true;
        if (bound.length() > 128 || !bound.matches("[0-9]+(?:\\.[0-9]+)*")) return false;
        try {
            for (String part : bound.split("\\.")) Integer.parseInt(part);
            return true;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    static int compare(String a, String b) {
        List<Integer> first = numericPrefix(a), second = numericPrefix(b);
        for (int i = 0; i < Math.max(first.size(), second.size()); i++) {
            int left = i < first.size() ? first.get(i) : 0;
            int right = i < second.size() ? second.get(i) : 0;
            if (left != right) return Integer.compare(left, right);
        }
        return 0;
    }

    private static List<Integer> numericPrefix(String raw) {
        List<Integer> parts = new ArrayList<>();
        if (raw == null) return parts;
        String trimmed = raw.trim();
        int i = 0;
        while (i < trimmed.length()) {
            int start = i;
            while (i < trimmed.length() && Character.isDigit(trimmed.charAt(i))) i++;
            if (i == start) break;
            try {
                parts.add(Integer.parseInt(trimmed.substring(start, i)));
            } catch (NumberFormatException invalid) {
                break;
            }
            if (i < trimmed.length() && trimmed.charAt(i) == '.') i++;
            else break;
        }
        return parts;
    }
}
