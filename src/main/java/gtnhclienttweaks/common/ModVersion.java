package gtnhclienttweaks.common;

/** Product-facing version presentation; pure syntax and ordering are shared with maintenance. */
public final class ModVersion {
    private ModVersion() {}

    public static String extractTrack(String raw) { return VersionRules.extractTrack(raw); }
    public static String displayVersion(String raw) { return VersionRules.displayVersion(raw); }
    public static int compareVersion(String a, String b) { return VersionRules.compareVersion(a, b); }
    public static boolean sameReleaseBase(String a, String b) { return VersionRules.sameReleaseBase(a, b); }
    public static boolean isPrerelease(String raw) { return VersionRules.isPrerelease(raw); }
    public static boolean isDevelopment(String raw) { return VersionRules.isDevelopment(raw); }
    public static boolean isStable(String raw) { return VersionRules.isStable(raw); }
    public static int compareNumericVersion(String a, String b) { return VersionRules.compareNumericVersion(a, b); }

    public static String stageName(String version) {
        String channel = VersionRules.channel(version);
        return channel.isEmpty() ? "" : L10n.tr("gtnhclienttweaks.update.stage." + channel);
    }
}