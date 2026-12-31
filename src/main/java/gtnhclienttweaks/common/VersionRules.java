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
    private static final String SNAPSHOT = "(?<sign>[-+])snapshot(?<count>" + NUMBER + ")(?:_(?<task>" + TASK
        + "))?_UTC8_(?<time>[0-9]{8}_[0-9]{4})_(?<hash>" + HASH + ")(?<dirty>_dirty)?";
    private static final DateTimeFormatter SNAPSHOT_TIME = DateTimeFormatter.ofPattern("uuuuMMdd_HHmm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm", Locale.ROOT);
    private static final Pattern VERSION = Pattern.compile(
        "(?<track>" + TRACK + ")-(?<major>" + NUMBER + ")\\.(?<minor>" + NUMBER + ")\\.(?<patch>" + NUMBER + ")"
        + "(?:(?:-(?<pre>pre|beta|rc)(?<preNumber>" + POSITIVE + "))|(?:\\+rev(?<revision>" + POSITIVE + ")))?"
        + "(?<stage>\\+stage(?<stageNumber>" + POSITIVE + "))?(?<snapshot>" + SNAPSHOT + ")?"
    );
    private static final Pattern TAG = Pattern.compile("(" + TRACK + ")/v(.+)");

    public static final class Parsed {
        private final String value, track, channel, publicBase;
        private final int[] order;
        private final String snapshotInfo;
        private final boolean dirty;
        private final int stage;

        Parsed(String value, String track, String channel, String publicBase, int[] order,
               int stage, String snapshotInfo, boolean dirty) {
            this.value = value;
            this.track = track;
            this.channel = channel;
            this.publicBase = publicBase;
            this.order = order;
            this.stage = stage;
            this.snapshotInfo = snapshotInfo;
            this.dirty = dirty;
        }

        public String value() { return value; }
        public String track() { return track; }
        public String channel() { return channel; }
        public String publicBase() { return publicBase; }
        public boolean isStable() { return "stable".equals(channel); }
        public int revisionNumber() { return order[5]; }
        public boolean isRevision() { return isStable() && revisionNumber() != 0; }
        public boolean isDevelopment() { return isStage() || isSnapshot(); }
        public boolean isSnapshot() { return "snapshot".equals(channel); }
        public boolean isStage() { return "stage".equals(channel); }
        public String snapshotInfo() { return snapshotInfo; }
        public boolean isDirty() { return dirty; }
        public int stageNumber() { return stage; }
        public boolean isPrerelease() { return !isStable() && !isDevelopment(); }
        public boolean isTrackedRelease() { return !isDevelopment(); }
        public String jarFileName() { return JAR_PREFIX + value + JAR_SUFFIX; }
        public String shortDisplay() { return "v" + value.substring(track.length() + 1); }
        public String fullDisplay() { return track + "/" + shortDisplay(); }
        public String displayVersion() {
            if (isSnapshot()) return track + "/v" + value.substring(track.length() + 1, value.indexOf('_'));
            return isStage() ? fullDisplay() : shortDisplay();
        }
        public String tag() { return !isSnapshot() ? fullDisplay() : null; }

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

    /** Machine identities always include a track. Git tags are parsed separately. */
    public static Parsed parse(String raw) {
        if (raw == null || raw.length() > 200) return null;
        Matcher m = VERSION.matcher(raw);
        if (!m.matches()) return null;
        String track = m.group("track"), pre = m.group("pre");
        boolean stage = m.group("stage") != null, snapshot = m.group("snapshot") != null;
        boolean beforeRelease = "-".equals(m.group("sign"));
        if (beforeRelease && (pre != null || m.group("revision") != null || stage)) return null;
        // The first tagged preview follows the untagged development snapshots.
        int rank = beforeRelease ? 0 : "pre".equals(pre) ? 1 : "beta".equals(pre) ? 2 : "rc".equals(pre) ? 3 : 4;
        int baseEnd = stage ? m.start("stage") : snapshot ? m.start("snapshot") : raw.length();
        try {
            for (String part : track.split("\\.")) Integer.parseInt(part);
            String info = "";
            if (snapshot) {
                Long.parseLong(m.group("count"));
                LocalDateTime time = LocalDateTime.parse(m.group("time"), SNAPSHOT_TIME);
                info = DISPLAY_TIME.format(time) + " (UTC+8) · " + m.group("hash");
                if (m.group("task") != null) info += " · " + m.group("task");
            }
            int[] order = {number(m, "major"), number(m, "minor"), number(m, "patch"), rank,
                number(m, "preNumber"), number(m, "revision"), stage || snapshot ? 1 : 0};
            String channel = snapshot ? "snapshot" : stage ? "stage" : pre == null ? "stable" : pre;
            return new Parsed(raw, track, channel, raw.substring(0, baseEnd),
                order, number(m, "stageNumber"), info, m.group("dirty") != null);
        } catch (NumberFormatException | java.time.DateTimeException invalid) {
            return null;
        }
    }

    private static int number(Matcher matcher, String group) {
        String digits = matcher.group(group);
        return digits == null ? 0 : Integer.parseInt(digits);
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

    public static Parsed developmentVersion(Parsed base, boolean fromTag, String task, long count,
                                            String committerDate, String hash, boolean dirty) {
        if (base == null || base.tag() == null || count < 0 || task == null || (!task.isEmpty() && !task.matches(TASK))
                || hash == null || !hash.matches(HASH))
            throw new IllegalArgumentException("Invalid development version inputs");
        String time = SNAPSHOT_TIME.format(OffsetDateTime.parse(committerDate).withOffsetSameInstant(ZoneOffset.ofHours(8)));
        String suffix = fromTag ? "+snapshot" : "-snapshot";
        Parsed version = parse(base.value() + suffix + count + (task.isEmpty() ? "" : "_" + task)
            + "_UTC8_" + time + "_" + hash + (dirty ? "_dirty" : ""));
        if (version == null) throw new IllegalArgumentException("Invalid generated version");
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
        return track.isEmpty() ? null : MANIFEST_BASE_URL + track + "/" + MANIFEST_NAME;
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
