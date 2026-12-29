package gtnhclienttweaks.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordering and display of the mod's existing compatibility tracks and release stages. */
public final class VersionRules {
    private VersionRules() {}

    private static final String DEV =
        "dev(?:\\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*\\.)?(?:0|[1-9]\\d*)\\.[0-9a-f]{7,64}(?:\\.dirty)?";
    private static final Pattern VERSION_PATTERN = Pattern.compile(
        "^(?:(\\d+\\.\\d+(?:\\.\\d+)?)-)?(\\d+)\\.(\\d+)\\.(\\d+)(?:-(preview|beta|rc)([1-9]\\d*))?"
        + "(?:\\+(" + DEV + "|stage[1-9]\\d*(?:\\+" + DEV + ")?))?$"
    );

    private static Matcher validMatch(String raw) {
        if (raw == null || raw.length() > 100) return null;
        Matcher m = VERSION_PATTERN.matcher(raw);
        if (!m.matches() || (m.group(7) != null && m.group(1) == null)) return null;
        try {
            if (m.group(1) != null)
                for (String part : m.group(1).split("\\."))
                    Integer.parseInt(part);
            for (int i : new int[]{2, 3, 4, 6})
                if (m.group(i) != null) Integer.parseInt(m.group(i));
        } catch (NumberFormatException invalid) {
            return null;
        }
        return m;
    }

    /** A validated, untrimmed identity; legacy untracked public versions remain valid for the game. */
    public static final class Parsed {
        private final String track, base, channel;
        private final int[] order;
        private Parsed(String track, String base, String channel, int[] order) {
            this.track = track; this.base = base; this.channel = channel; this.order = order;
        }
        public String track() { return track; }
        public String base() { return base; }
        public String channel() { return channel; }
        public int[] order() { return order.clone(); }
    }

    public static Parsed parse(String raw) {
        Matcher m = validMatch(raw);
        if (m == null) return null;
        return new Parsed(m.group(1), m.group(2) + "." + m.group(3) + "." + m.group(4),
            channel(m), orderKey(m));
    }

    public static String extractTrack(String raw) {
        Matcher m = validMatch(raw == null ? null : raw.trim());
        if (m == null) return "";
        String track = m.group(1);
        return track != null ? track : "";
    }

    public static String displayVersion(String raw) {
        Matcher m = validMatch(raw == null ? null : raw.trim());
        if (m == null) return raw;
        String track = m.group(1);
        String version = track == null ? raw.trim() : raw.trim().substring(track.length() + 1);
        return m.group(7) == null ? "v" + version : track + "-v" + version;
    }

    public static int compareVersion(String a, String b) {
        int[] pa = orderKey(a);
        int[] pb = orderKey(b);
        if (pa != null && pb != null) {
            for (int i = 0; i < pa.length; i++) {
                if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
            }
            return 0;
        }
        return compareNumericVersion(a, b);
    }

    /** Numeric mod-version base only; callers select the compatibility track separately. */
    public static boolean sameReleaseBase(String a, String b) {
        int[] first = orderKey(a), second = orderKey(b);
        return first != null && second != null
            && first[0] == second[0] && first[1] == second[1] && first[2] == second[2];
    }

    private static int[] orderKey(String raw) {
        Matcher m = validMatch(raw == null ? null : raw.trim());
        if (m == null) return null;
        return orderKey(m);
    }

    private static int[] orderKey(Matcher m) {
        int major = Integer.parseInt(m.group(2));
        int minor = Integer.parseInt(m.group(3));
        int patch = Integer.parseInt(m.group(4));
        String stage = m.group(5);
        int rank = "preview".equals(stage) ? 1 : "beta".equals(stage) ? 2 : "rc".equals(stage) ? 3 : 4;
        int number = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
        // An internal snapshot follows its public baseline. Counts on parallel branches cannot order builds.
        return new int[]{major, minor, patch, rank, number, m.group(7) == null ? 0 : 1};
    }

    public static String channel(String version) {
        Matcher m = validMatch(version);
        return m == null ? "" : channel(m);
    }

    private static String channel(Matcher m) {
        return m.group(7) != null ? "dev" : m.group(5) != null ? m.group(5) : "stable";
    }

    public static boolean isPrerelease(String version) {
        Matcher m = validMatch(version);
        return m != null && m.group(5) != null && m.group(7) == null;
    }

    /** Both stage and dev builds are read-only in the updater. */
    public static boolean isDevelopment(String version) {
        Matcher m = validMatch(version);
        return m != null && m.group(7) != null;
    }

    public static boolean isStable(String version) {
        Matcher m = validMatch(version);
        return m != null && m.group(5) == null && m.group(7) == null;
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
