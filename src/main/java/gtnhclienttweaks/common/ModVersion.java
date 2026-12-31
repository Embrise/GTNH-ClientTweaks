package gtnhclienttweaks.common;

/** Product-facing version presentation and localization. */
public final class ModVersion {
    private ModVersion() {}

    public static String displayVersion(String raw) {
        VersionRules.Parsed version = VersionRules.parse(raw == null ? null : raw.trim());
        return version == null ? raw : version.displayVersion();
    }

    public static String snapshotInfo(String raw) {
        VersionRules.Parsed version = VersionRules.parse(raw);
        if (version == null || !version.isSnapshot()) return "";
        return version.snapshotInfo() + (version.isDirty() ? " · §6Dirty" : "");
    }

    public static String stageName(String raw) {
        VersionRules.Parsed version = VersionRules.parse(raw);
        return version == null ? "" : L10n.tr("gtnhclienttweaks.update.stage." + version.channel());
    }
}
