package gtnhclienttweaks.common;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JDK-only version identities shared by the build, client and replacement process. */
public final class VersionRules {
    private VersionRules() {}

    public static final String MANIFEST_NAME = "manifest.json";
    public static final int MAX_MANIFEST_BYTES = 2 * 1024 * 1024;
    public static final int MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024;
    public static final String MANIFEST_BASE_URL = "https://embrise.github.io/GTNH-ClientTweaks/update/";

    private static final String JAR_PREFIX = "GTNH-ClientTweaks-";
    private static final String JAR_SUFFIX = ".jar";
    private static final String NUMBER = "(?:0|[1-9][0-9]*)";
    private static final String POSITIVE = "[1-9][0-9]*";
    private static final String TRACK = NUMBER + "\\." + NUMBER + "(?:\\." + NUMBER + ")?";
    private static final String TASK = "[a-z][a-z0-9]*(?:-[a-z0-9]+)*";
    private static final String HASH = "[0-9a-f]{7,64}";
    private static final String DEV = "\\+dev(?<count>" + NUMBER + ")(?:_(?<task>" + TASK
        + "))?_UTC8_(?<time>[0-9]{8}_[0-9]{4})_(?<hash>" + HASH + ")(?<dirty>_dirty)?";
    private static final DateTimeFormatter DEV_TIME = DateTimeFormatter.ofPattern("uuuuMMdd_HHmm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter SNAPSHOT_TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm '(UTC+8)'", Locale.ROOT);
    private static final Pattern VERSION = Pattern.compile(
        "(?<track>" + TRACK + ")-(?<major>" + NUMBER + ")\\.(?<minor>" + NUMBER + ")\\.(?<patch>" + NUMBER + ")"
        + "(?:(?:-(?<pre>pre|beta|rc)(?<preNumber>" + POSITIVE + "))|(?:\\+rev(?<revision>" + POSITIVE + ")))?"
        + "(?:(?<stage>\\+stage(?<stageNumber>" + POSITIVE + "))|(?<dev>" + DEV + "))?"
    );
    private static final Pattern SNAPSHOT = Pattern.compile("(" + TRACK + ")-snapshot-UTC8-([1-9][0-9]{11})");
    private static final Pattern TAG = Pattern.compile("(" + TRACK + ")/(?:v([0-9.]+)|snapshot)/([^/]+)");

    public static final class Parsed {
        private final String value, track, channel, publicBase;
        private final int[] order;
        private final String buildInfo;
        private final boolean dirty;
        private final int stage;

        Parsed(String value, String track, String channel, String publicBase, int[] order,
               int stage, String buildInfo, boolean dirty) {
            this.value = value;
            this.track = track;
            this.channel = channel;
            this.publicBase = publicBase;
            this.order = order;
            this.stage = stage;
            this.buildInfo = buildInfo;
            this.dirty = dirty;
        }

        public String value() { return value; }
        public String track() { return track; }
        public String channel() { return channel; }
        public String publicBase() { return publicBase; }
        public boolean isStable() { return "stable".equals(channel); }
        public int revisionNumber() { return isSnapshot() ? 0 : order[5]; }
        public boolean isRevision() { return isStable() && revisionNumber() != 0; }
        public boolean isDevelopment() { return isStage() || isDev(); }
        public boolean isDev() { return "dev".equals(channel); }
        public boolean isSnapshot() { return "snapshot".equals(channel); }
        public boolean isStage() { return "stage".equals(channel); }
        public String buildInfo() { return buildInfo; }
        public boolean isDirty() { return dirty; }
        public int stageNumber() { return stage; }
        public boolean isPrerelease() { return isTrackedRelease() && !isStable(); }
        public boolean isTrackedRelease() { return isPublicBuild() && !isSnapshot(); }
        public boolean canReadUpdates() { return isTrackedRelease() || isStage(); }
        public boolean isPublicBuild() { return !isDevelopment(); }
        public String jarFileName() { return JAR_PREFIX + value + JAR_SUFFIX; }
        private String versionPart() { return value.substring(track.length() + 1); }
        public String tag() {
            if (isDev()) return null;
            if (isSnapshot()) return track + "/" + versionPart().replaceFirst("-", "/");
            String base = order[0] + "." + order[1] + "." + order[2];
            String suffix = versionPart().substring(base.length());
            return track + "/v" + base + "/" + (suffix.startsWith("-") ? suffix.substring(1) : "stable" + suffix);
        }
        public String displayVersion() {
            if (isDev()) return track + "/v" + value.substring(track.length() + 1, value.indexOf('_'));
            if (isStage()) return track + "/v" + versionPart();
            return isSnapshot() ? versionPart() : "v" + versionPart();
        }

        /** Compares product versions for archive hints. Callers choose the compatibility-line policy. */
        public int compareProductVersion(Parsed other) {
            // A timestamp cannot establish which product versions a snapshot contains.
            if (isSnapshot() || other.isSnapshot()) return 0;
            for (int i = 0; i < order.length; i++) {
                if (order[i] != other.order[i]) return Integer.compare(order[i], other.order[i]);
            }
            return 0;
        }

        public boolean sameReleaseBase(Parsed other) {
            return !isSnapshot() && !other.isSnapshot() && order[0] == other.order[0]
                && order[1] == other.order[1] && order[2] == other.order[2];
        }
    }

    /** Machine identities always include a track. Git tags are parsed separately. */
    public static Parsed parse(String raw) {
        if (raw == null || raw.length() > 200) return null;
        try {
            Matcher snapshot = SNAPSHOT.matcher(raw);
            if (snapshot.matches()) {
                String track = snapshot.group(1);
                validateTrack(track);
                LocalDateTime time = LocalDateTime.parse(snapshot.group(2), SNAPSHOT_TIME);
                return new Parsed(raw, track, "snapshot", null, null, 0, DISPLAY_TIME.format(time), false);
            }
            Matcher m = VERSION.matcher(raw);
            if (!m.matches()) return null;
            String track = m.group("track"), pre = m.group("pre");
            validateTrack(track);
            boolean stage = m.group("stage") != null, dev = m.group("dev") != null;
            int rank = "pre".equals(pre) ? 1 : "beta".equals(pre) ? 2 : "rc".equals(pre) ? 3 : 4;
            int baseEnd = stage ? m.start("stage") : dev ? m.start("dev") : raw.length();
            String info = "";
            if (dev) {
                Long.parseLong(m.group("count"));
                LocalDateTime time = LocalDateTime.parse(m.group("time"), DEV_TIME);
                info = DISPLAY_TIME.format(time) + " · " + m.group("hash");
                if (m.group("task") != null) info += " · " + m.group("task");
            }
            int[] order = {number(m, "major"), number(m, "minor"), number(m, "patch"), rank,
                number(m, "preNumber"), number(m, "revision"), stage || dev ? 1 : 0};
            String channel = dev ? "dev" : stage ? "stage" : pre == null ? "stable" : pre;
            return new Parsed(raw, track, channel, raw.substring(0, baseEnd),
                order, number(m, "stageNumber"), info, m.group("dirty") != null);
        } catch (NumberFormatException | java.time.DateTimeException invalid) {
            return null;
        }
    }

    private static void validateTrack(String track) {
        for (String part : track.split("\\.")) Integer.parseInt(part);
    }

    private static int number(Matcher matcher, String group) {
        String digits = matcher.group(group);
        return digits == null ? 0 : Integer.parseInt(digits);
    }

    public static Parsed parseTag(String tag) {
        if (tag == null || tag.length() > 200) return null;
        Matcher matcher = TAG.matcher(tag);
        if (!matcher.matches()) return null;
        String base = matcher.group(2), label = matcher.group(3);
        String part = base == null ? "snapshot-" + label
            : base + (label.startsWith("stable") ? label.substring("stable".length()) : "-" + label);
        Parsed version = parse(matcher.group(1) + "-" + part);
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

    public static Parsed developmentVersion(Parsed base, String task, long count,
                                            String committerDate, String hash, boolean dirty) {
        if (base == null || !base.isTrackedRelease() || count < 0 || task == null || (!task.isEmpty() && !task.matches(TASK))
                || hash == null || !hash.matches(HASH))
            throw new IllegalArgumentException("Invalid development version inputs");
        String time = DEV_TIME.format(OffsetDateTime.parse(committerDate).withOffsetSameInstant(ZoneOffset.ofHours(8)));
        Parsed version = parse(base.value() + "+dev" + count + (task.isEmpty() ? "" : "_" + task)
            + "_UTC8_" + time + "_" + hash + (dirty ? "_dirty" : ""));
        if (version == null) throw new IllegalArgumentException("Invalid generated version");
        return version;
    }

    public static Parsed parseInstalledJarName(String name) {
        if (name == null || !name.startsWith(JAR_PREFIX) || !name.endsWith(JAR_SUFFIX)) return null;
        Parsed version = parse(name.substring(JAR_PREFIX.length(), name.length() - JAR_SUFFIX.length()));
        return version != null && version.isPublicBuild() ? version : null;
    }

    public static Parsed parseReleaseJarName(String name) {
        Parsed version = parseInstalledJarName(name);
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
        Parsed parsed = parse(version);
        return parsed == null || !parsed.canReadUpdates() ? null
            : MANIFEST_BASE_URL + parsed.track() + "/" + MANIFEST_NAME;
    }

    public static boolean isPrerelease(String raw) {
        Parsed version = parse(raw);
        return version != null && version.isPrerelease();
    }

    public static boolean isTrackedRelease(String raw) {
        Parsed version = parse(raw);
        return version != null && version.isTrackedRelease();
    }

    public static boolean sameTrack(Parsed first, Parsed second) {
        return first != null && second != null && first.track().equals(second.track());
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
