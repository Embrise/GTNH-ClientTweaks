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

    public static final String CURRENT_TRACK = "2.9";
    public static final String MANIFEST_NAME = "manifest.json";
    public static final int MAX_MANIFEST_BYTES = 2 * 1024 * 1024;
    public static final int MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024;
    public static final String MANIFEST_BASE_URL = "https://embrise.github.io/GTNH-ClientTweaks/update/";

    public static final String UPDATE_BASE_ATTRIBUTE = "GTNH-Update-Base";
    private static final String JAR_PREFIX = "GTNH-ClientTweaks-";
    private static final String JAR_SUFFIX = ".jar";
    private static final String NUMBER = "(?:0|[1-9][0-9]*)";
    private static final String POSITIVE = "[1-9][0-9]*";
    private static final String TRACK = NUMBER + "\\." + NUMBER + "(?:\\." + NUMBER + ")?";
    private static final String TASK = "[a-z][a-z0-9]*(?:-[a-z0-9]+)*";
    private static final String HASH = "[0-9a-f]{7,64}";
    private static final String ZONE = "UTC+8";
    private static final String COMMIT = "-(?<hash>" + HASH + ")";
    private static final String MINUTE = "(?<time>[1-9][0-9]{11})";
    private static final String STAMP = "-" + Pattern.quote(ZONE) + "-" + MINUTE;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT);

    private static final String LINE = "(?<track>" + TRACK + ")-";
    private static final Pattern VERSION = Pattern.compile(LINE
        + "(?<product>(?<major>" + NUMBER + ")\\.(?<minor>" + NUMBER + ")\\.(?<patch>" + NUMBER + ")"
        + "(?:(?:-(?<pre>pre|beta|rc)(?<preNumber>" + POSITIVE + "))|(?:-rev(?<revision>" + POSITIVE + ")))?)"
        + "(?:-stage(?<stageNumber>" + POSITIVE + "))?"
        + "(?:-(?<label>dev(?<count>" + NUMBER + ")(?:-" + TASK + ")?" + COMMIT + ")" + STAMP + "(?<dirty>-dirty)?)?"
    );
    private static final String SNAPSHOT_PREFIX = "snapshot-";
    private static final String SNAPSHOT_LABEL = SNAPSHOT_PREFIX + MINUTE;
    private static final Pattern SNAPSHOT = Pattern.compile(SNAPSHOT_LABEL + "-" + Pattern.quote(ZONE) + COMMIT);
    private static final Pattern LEGACY_SNAPSHOT = Pattern.compile(LINE + "snapshot" + COMMIT + STAMP);
    private static final Pattern TAG = Pattern.compile("(" + TRACK + ")/(?:v([^/]+)|" + SNAPSHOT_LABEL + ")");

    /** All external spellings are derived here, before localization or Git operations. */
    public static final class Parsed {
        private final String value, track, channel, publicBase, displayBase, canonical;
        private final int[] order;
        private final String label, commit, buildInfo;
        private final boolean dirty;
        private final int stage;

        Parsed(Matcher m, String snapshotTrack) {
            value = m.group();
            track = m.pattern() == SNAPSHOT ? snapshotTrack : m.group("track");
            if (!track.isEmpty()) validateTrack(track);
            commit = m.group("hash");
            buildInfo = commit == null ? "" : DISPLAY_TIME.format(LocalDateTime.parse(m.group("time"), TIME))
                + " (" + ZONE + ")";
            if (m.pattern() != VERSION) {
                channel = "snapshot";
                label = snapshotName(m.group("time"), commit);
                canonical = track.isEmpty() ? label : snapshotTagPrefix(track) + m.group("time");
                publicBase = displayBase = null;
                order = null;
                stage = 0;
                dirty = false;
                return;
            }

            label = m.group("label");
            String product = m.group("product"), pre = m.group("pre"), count = m.group("count");
            if (count != null) Long.parseLong(count);
            stage = number(m, "stageNumber");
            dirty = m.group("dirty") != null;
            channel = count != null ? "dev" : stage != 0 ? "stage" : pre == null ? "stable" : pre;
            publicBase = track + "-" + product;
            displayBase = "v" + product.replace("-rev", "+rev") + (stage == 0 ? "" : "+stage" + stage);
            canonical = track + "/" + displayBase + (count == null ? "" : "+dev" + count);

            int rank = "pre".equals(pre) ? 1 : "beta".equals(pre) ? 2 : "rc".equals(pre) ? 3 : 4;
            order = new int[]{number(m, "major"), number(m, "minor"), number(m, "patch"), rank,
                number(m, "preNumber"), number(m, "revision"), isDevelopment() ? 1 : 0};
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
        public String commit() { return commit; }
        public String buildInfo() { return buildInfo; }
        public boolean isDirty() { return dirty; }
        public int stageNumber() { return stage; }
        public boolean isPrerelease() { return isTrackedRelease() && !isStable(); }
        public boolean isTrackedRelease() { return isPublicBuild() && !isSnapshot(); }
        public boolean isPublicBuild() { return !isDevelopment(); }

        public String canonicalVersion() { return canonical; }
        public String tag() { return isDev() || track.isEmpty() ? null : canonical; }
        public String jarFileName() { return JAR_PREFIX + value + JAR_SUFFIX; }
        public String releaseChannel() {
            if (isDevelopment()) return "internal";
            return isPrerelease() ? "prerelease" : channel;
        }

        String displayBase() { return displayBase; }
        public String displayVersion() {
            if (label != null) return track.isEmpty() ? label : track + "/" + label;
            return isStage() ? canonical : displayBase;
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

    /** A snapshot filename alone cannot establish a compatibility track. */
    public static Parsed parse(String raw) {
        return parse(raw, "");
    }

    /** Only a build from this line can supply the missing track of a bare snapshot. */
    public static Parsed parseBuild(String raw) {
        return parse(raw, CURRENT_TRACK);
    }

    private static Parsed parse(String raw, String snapshotTrack) {
        if (raw == null || raw.length() > 200) return null;
        try {
            Matcher m = SNAPSHOT.matcher(raw);
            if (m.matches()) return new Parsed(m, snapshotTrack);
            m = VERSION.matcher(raw);
            if (m.matches()) return new Parsed(m, "");
            // Historical JARs, backups and transfer records retain their original machine identity.
            if (!snapshotTrack.isEmpty()) return null;
            m = LEGACY_SNAPSHOT.matcher(raw);
            return m.matches() ? new Parsed(m, "") : null;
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
        return parseTag(tag, null);
    }

    /** Snapshot tags carry the build minute. Git supplies the commit for the machine version. */
    public static Parsed parseTag(String tag, String snapshotCommit) {
        if (tag == null || tag.length() > 200) return null;
        Matcher matcher = TAG.matcher(tag);
        if (!matcher.matches()) return null;
        String track = matcher.group(1), part = matcher.group(2);
        if (part == null && snapshotCommit == null) return null;
        Parsed version = part != null ? parse(track + "-" + part.replace('+', '-'))
            : parse(snapshotName(matcher.group("time"), snapshotCommit), track);
        return version != null && tag.equals(version.tag()) ? version : null;
    }

    /** Only for existing refs. New release requests must pass parseTag without normalization. */
    public static Parsed parseExistingTag(String tag) {
        Parsed version = parseTag(tag);
        if (version != null || tag == null || tag.length() > 200) return version;
        String[] parts = tag.split("/", -1);
        if (parts.length == 3 && parts[1].matches("v[0-9.]+")) {
            String label = parts[2];
            if (!label.matches("(?:stable(?:\\+rev[0-9]+)?|(?:pre|beta|rc)[0-9]+)(?:\\+stage[0-9]+)?")) return null;
            String suffix = label.startsWith("stable") ? label.substring("stable".length()) : "-" + label;
            return parseTag(parts[0] + "/" + parts[1] + suffix);
        }
        Parsed legacy = parse(tag.replaceFirst("^v?([0-9.]+)-v?", "$1-").replace("+rev", "-rev"));
        return legacy != null && legacy.isTrackedRelease() ? legacy : null;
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

    private static String minute(String date) {
        return TIME.format(OffsetDateTime.parse(date).withOffsetSameInstant(ZoneOffset.ofHours(8)));
    }

    public static String snapshotTagPrefix(String track) {
        return track + "/" + SNAPSHOT_PREFIX;
    }

    private static String snapshotName(String time, String hash) {
        return SNAPSHOT_PREFIX + time + "-" + ZONE + "-" + hash;
    }

    public static Parsed snapshotVersion(String track, String hash, String created) {
        Parsed version = parseTag(snapshotTagPrefix(track) + minute(created), hash);
        if (version == null) throw new IllegalArgumentException("Invalid snapshot version");
        return version;
    }

    public static Parsed developmentVersion(Parsed base, String task, long count,
                                            String committerDate, String hash, boolean dirty) {
        if (base == null || base.isDev() || base.isSnapshot() || count < 0
                || task == null || (!task.isEmpty() && !task.matches(TASK)) || hash == null || !hash.matches(HASH))
            throw new IllegalArgumentException("Invalid development version inputs");
        Parsed version = parse(base.value() + "-dev" + count + (task.isEmpty() ? "" : "-" + task)
            + "-" + hash + "-" + ZONE + "-" + minute(committerDate) + (dirty ? "-dirty" : ""));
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
        return parsed == null || !parsed.isTrackedRelease() ? null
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
        return first != null && second != null && !first.track().isEmpty() && first.track().equals(second.track());
    }

    /** The running installer belongs to this build. The proposed release must identify its own track. */
    public static boolean sameInstallTrack(Parsed installed, Parsed target) {
        return installed != null && target != null
            && (installed.track.isEmpty() ? CURRENT_TRACK : installed.track).equals(target.track);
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
