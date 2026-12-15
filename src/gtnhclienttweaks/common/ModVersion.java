package gtnhclienttweaks.common;

import gtnhclienttweaks.L10n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordering and display of the mod's existing compatibility tracks and release stages. */
public final class ModVersion {
    private ModVersion() {}

    private static final Pattern VERSION_PATTERN = Pattern.compile(
        "^(?:(\\d+\\.\\d+(?:\\.\\d+)?)-)?(\\d+)\\.(\\d+)\\.(\\d+)(?:-(beta|rc)([1-9]\\d*))?(?:-dev([1-9]\\d*))?$"
    );

    public static String extractTrack(String raw) {
        if (raw == null) return "";
        Matcher m = VERSION_PATTERN.matcher(raw.trim());
        if (!m.matches()) return "";
        String track = m.group(1);
        return track != null ? track : "";
    }

    public static String displayVersion(String raw) {
        String track = extractTrack(raw);
        return track.isEmpty() ? raw : raw.trim().substring(track.length() + 1);
    }

    public static int compareVersion(String a, String b) {
        int[] pa = parseSemVer(a);
        int[] pb = parseSemVer(b);
        if (pa != null && pb != null) {
            for (int i = 0; i < pa.length; i++) {
                if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
            }
            return 0;
        }
        return compareNumericVersion(a, b);
    }

    private static int[] parseSemVer(String raw) {
        if (raw == null) return null;
        Matcher m = VERSION_PATTERN.matcher(raw.trim());
        if (!m.matches()) return null;
        int major = Integer.parseInt(m.group(2));
        int minor = Integer.parseInt(m.group(3));
        int patch = Integer.parseInt(m.group(4));
        String stage = m.group(5);
        int rank = "beta".equals(stage) ? 1 : "rc".equals(stage) ? 2 : m.group(7) == null ? 3 : 0;
        int number = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
        int dev = m.group(7) == null ? Integer.MAX_VALUE : Integer.parseInt(m.group(7));
        return new int[]{major, minor, patch, rank, number, dev};
    }

    public static String stageName(String version) {
        Matcher m = VERSION_PATTERN.matcher(version);
        if (!m.matches()) return "";
        if (m.group(7) != null) return L10n.tr("gtnhclienttweaks.update.stage.dev");
        if ("beta".equals(m.group(5))) return L10n.tr("gtnhclienttweaks.update.stage.beta");
        if ("rc".equals(m.group(5))) return L10n.tr("gtnhclienttweaks.update.stage.rc");
        return L10n.tr("gtnhclienttweaks.update.stage.stable");
    }

    public static boolean isPrerelease(String version) {
        Matcher m = VERSION_PATTERN.matcher(version);
        return m.matches() && m.group(5) != null && m.group(7) == null;
    }

    public static boolean isStable(String version) {
        Matcher m = VERSION_PATTERN.matcher(version);
        return m.matches() && m.group(5) == null && m.group(7) == null;
    }

    public static int compareNumericVersion(String a, String b) {
        List<Integer> va = extractNumericParts(a);
        List<Integer> vb = extractNumericParts(b);
        int len = Math.max(va.size(), vb.size());
        for (int i = 0; i < len; i++) {
            int na = i < va.size() ? va.get(i).intValue() : 0;
            int nb = i < vb.size() ? vb.get(i).intValue() : 0;
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private static List<Integer> extractNumericParts(String raw) {
        if (raw == null) return Collections.emptyList();
        List<Integer> parts = new ArrayList<>();
        String trimmed = raw.trim();
        int i = 0;
        while (i < trimmed.length()) {
            int start = i;
            while (i < trimmed.length() && Character.isDigit(trimmed.charAt(i))) i++;
            if (i == start) break;
            try {
                parts.add(Integer.parseInt(trimmed.substring(start, i)));
            } catch (NumberFormatException e) {
                break;
            }
            if (i < trimmed.length() && trimmed.charAt(i) == '.') i++;
            else break;
        }
        return parts;
    }
}
