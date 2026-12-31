package gtnhclienttweaks.common;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JDK-only version identities shared by the build, client and replacement process. */
public final class VersionRules {
    private VersionRules() {}

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_MANIFEST_BYTES = 2 * 1024 * 1024;
    public static final int MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024;
    public static final String MANIFEST_BASE_URL = "https://embrise.github.io/GTNH-ClientTweaks/update/";

    private static final String JAR_PREFIX = "GTNH-ClientTweaks-";
    private static final String JAR_SUFFIX = ".jar";
    private static final String NUMBER = "(?:0|[1-9][0-9]*)";
    private static final String POSITIVE = "[1-9][0-9]*";
    private static final String TRACK = NUMBER + "\\." + NUMBER + "(?:\\." + NUMBER + ")?";
    private static final String TASK = "[a-z][a-z0-9]*(?:-[a-z0-9]+)*";
    private static final String DEV = "dev(?:\\.(?<task>" + TASK + ")\\.)?" + NUMBER
        + "\\.(?:UTC8\\.(?<time>[0-9]{12})\\.)?[0-9a-f]{7,64}(?:\\.dirty)?";
    private static final DateTimeFormatter DEV_TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern VERSION = Pattern.compile(
        "(?:(?<track>" + TRACK + ")-)?(?<major>" + NUMBER + ")\\.(?<minor>" + NUMBER + ")\\.(?<patch>" + NUMBER + ")"
        + "(?:(?:-(?<pre>pre|beta|rc)(?<preNumber>" + POSITIVE + "))|(?:\\+rev(?<revision>" + POSITIVE + ")))?"
        + "(?<stage>\\+stage(?<stageNumber>" + POSITIVE + "))?(?<dev>\\+" + DEV + ")?"
    );
    private static final Pattern TAG = Pattern.compile("(" + TRACK + ")/v(.+)");
    private static final Pattern HISTORICAL = Pattern.compile("(?:v)?(" + TRACK + ")-(?:v)?(.+)");

    public static final class Parsed {
        private final String value, track, channel, publicBase;
        private final int[] order;
        private final boolean dev, canonical;
        private final int stage;

        Parsed(String value, String track, String channel, String publicBase, int[] order,
               int stage, boolean dev, boolean canonical) {
            this.value = value;
            this.track = track;
            this.channel = channel;
            this.publicBase = publicBase;
            this.order = order;
            this.stage = stage;
            this.dev = dev;
            this.canonical = canonical;
        }

        public String value() { return value; }
        public String track() { return track; }
        public String channel() { return channel; }
        public String publicBase() { return publicBase; }
        public boolean isStable() { return "stable".equals(channel); }
        public int revisionNumber() { return order[5]; }
        public boolean isRevision() { return isStable() && revisionNumber() != 0; }
        public boolean isDevelopment() { return stage > 0 || dev; }
        public boolean isStage() { return stage > 0 && !dev; }
        public int stageNumber() { return stage; }
        public boolean isPrerelease() { return !isStable() && !isDevelopment(); }
        public boolean isTrackedRelease() { return !track.isEmpty() && !isDevelopment(); }
        public String jarFileName() { return JAR_PREFIX + value + JAR_SUFFIX; }
        public String shortDisplay() { return "v" + (track.isEmpty() ? value : value.substring(track.length() + 1)); }
        public String fullDisplay() { return track.isEmpty() ? shortDisplay() : track + "/" + shortDisplay(); }
        public String displayVersion() { return isDevelopment() ? fullDisplay() : shortDisplay(); }
        public String tag() { return canonical && !track.isEmpty() && !dev ? fullDisplay() : null; }

        /** Compares product versions for archive hints. Callers choose the compatibility-line policy. */
        public int compareProductVersion(Parsed other) {
            for (int i = 0; i < order.length; i++) {
                if (order[i] != other.order[i]) return Integer.compare(order[i], other.order[i]);
            }
            return 0;
        }

        public boolean sameReleaseBase(Parsed other) {
            return order[0] == other.order[0] && order[1] == other.order[1] && order[2] == other.order[2];
        }
    }

    /** Parses machine identities, including historical development builds and trackless archives. */
    public static Parsed parse(String raw) {
        if (raw == null || raw.length() > 200) return null;
        Matcher m = VERSION.matcher(raw);
        if (!m.matches()) return null;
        String track = m.group("track"), pre = m.group("pre"), time = m.group("time");
        boolean stage = m.group("stage") != null, dev = m.group("dev") != null;
        if (track == null && (stage || dev || m.group("revision") != null)) return null;
        int rank = "pre".equals(pre) ? 1 : "beta".equals(pre) ? 2 : "rc".equals(pre) ? 3 : 4;
        int baseEnd = stage ? m.start("stage") : dev ? m.start("dev") : raw.length();
        try {
            if (track != null) for (String part : track.split("\\.")) Integer.parseInt(part);
            if (time != null) LocalDateTime.parse(time, DEV_TIME);
            int[] order = {number(m, "major"), number(m, "minor"), number(m, "patch"), rank,
                number(m, "preNumber"), number(m, "revision"), stage || dev ? 1 : 0};
            return new Parsed(raw, track == null ? "" : track, stage || dev ? "dev" : pre == null ? "stable" : pre,
                raw.substring(0, baseEnd), order, number(m, "stageNumber"), dev, !dev || time != null);
        } catch (NumberFormatException | java.time.DateTimeException invalid) {
            return null;
        }
    }

    private static int number(Matcher matcher, String group) {
        String digits = matcher.group(group);
        return digits == null ? 0 : Integer.parseInt(digits);
    }

    /** Older manifests can omit the track and schema, but declared values must match. */
    public static Parsed parseManifestVersion(Map<String, Object> entry) {
        if (entry == null || !(entry.get("version") instanceof String)) return null;
        Parsed release = parse(((String) entry.get("version")).trim());
        if (release == null || !release.isTrackedRelease()) return null;
        if (entry.containsKey("track") && !release.track().equals(entry.get("track"))) return null;
        if (entry.containsKey("schemaVersion")) {
            Object schema = entry.get("schemaVersion");
            if (!(schema instanceof Number) || !Integer.toString(SCHEMA_VERSION).equals(schema.toString())) return null;
        }
        return release;
    }

    /** Historical display and tag spellings are read only at archive and Git boundaries. */
    public static Parsed parseHistorical(String raw) {
        if (raw == null || raw.length() > 200) return null;
        Parsed version = parse(raw);
        if (version != null) return version;
        Matcher historical = HISTORICAL.matcher(raw);
        if (historical.matches()) return parse(historical.group(1) + "-" + historical.group(2));
        return raw.startsWith("v") ? parse(raw.substring(1)) : null;
    }

    public static Parsed parseTag(String tag) {
        if (tag == null || tag.length() > 200) return null;
        Matcher matcher = TAG.matcher(tag);
        if (!matcher.matches()) return null;
        Parsed version = parse(matcher.group(1) + "-" + matcher.group(2));
        return version != null && tag.equals(version.tag()) ? version : null;
    }

    public static String taskForBranch(String track, String branch) {
        if (branch == null) return "";
        String[] parts = branch.startsWith("dev/") ? branch.substring(4).split("-", 2) : new String[]{branch};
        if (!parts[0].matches(TRACK)) return "";
        if (!parts[0].equals(track))
            throw new IllegalArgumentException("Branch " + branch + " does not match compatibility track " + track);
        if (parts.length == 1) return "";
        if (!parts[1].matches(TASK)) throw new IllegalArgumentException("Invalid development task branch: " + branch);
        return parts[1];
    }

    public static Parsed developmentVersion(Parsed base, String task, long count, String committerDate,
                                            String hash, boolean dirty) {
        if (base == null || base.tag() == null || count < 0 || task == null || (!task.isEmpty() && !task.matches(TASK))
                || hash == null || !hash.matches("[0-9a-f]{7,64}"))
            throw new IllegalArgumentException("Invalid development version inputs");
        String time = DEV_TIME.format(OffsetDateTime.parse(committerDate).withOffsetSameInstant(ZoneOffset.ofHours(8)));
        Parsed version = parse(base.value() + "+dev" + (task.isEmpty() ? "" : "." + task + ".") + count
            + ".UTC8." + time + "." + hash + (dirty ? ".dirty" : ""));
        if (version == null || !version.canonical) throw new IllegalArgumentException("Invalid generated version");
        return version;
    }

    public static Parsed parseReleaseJarName(String name) {
        if (name == null || !name.startsWith(JAR_PREFIX) || !name.endsWith(JAR_SUFFIX)) return null;
        Parsed version = parse(name.substring(JAR_PREFIX.length(), name.length() - JAR_SUFFIX.length()));
        return version != null && version.isTrackedRelease() ? version : null;
    }

    public static boolean matchesReleaseJarName(String version, String name) {
        Parsed jar = parseReleaseJarName(name);
        return jar != null && jar.value().equals(version);
    }

    public static String extractTrack(String raw) {
        Parsed version = parse(raw == null ? null : raw.trim());
        return version == null ? "" : version.track();
    }

    /** Both release checks and the installed client must resolve the same update feed. */
    public static String manifestUrlForVersion(String version) {
        String track = extractTrack(version);
        return track.isEmpty() ? null : MANIFEST_BASE_URL + track + "/v" + SCHEMA_VERSION + ".json";
    }

    public static boolean isPrerelease(String raw) {
        Parsed version = parse(raw);
        return version != null && version.isPrerelease();
    }

    public static boolean isDevelopment(String raw) {
        Parsed version = parse(raw);
        return version != null && version.isDevelopment();
    }

    public static boolean sameTrack(Parsed first, Parsed second) {
        return first != null && second != null && !first.track().isEmpty() && first.track().equals(second.track());
    }

    public static boolean isNewerOnSameTrack(String candidate, String current) {
        Parsed next = parse(candidate), running = parse(current);
        return sameTrack(next, running) && next.compareProductVersion(running) > 0;
    }

    public static boolean isSameStableRelease(String first, String second) {
        Parsed a = parse(first), b = parse(second);
        return sameTrack(a, b) && a.isStable() && b.isStable() && a.compareProductVersion(b) == 0;
    }
}
