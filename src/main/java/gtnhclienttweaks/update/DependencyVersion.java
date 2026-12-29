package gtnhclienttweaks.update;

import java.util.ArrayList;
import java.util.List;

/** Version bounds for third-party mods use their dotted numeric prefix. */
final class DependencyVersion {
    private DependencyVersion() {}

    static boolean validBound(String bound) {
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
