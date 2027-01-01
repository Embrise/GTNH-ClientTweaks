package gtnhclienttweaks.common;

/** Product-facing version presentation and localization. */
public final class ModVersion {
    private ModVersion() {}

    public static String displayVersion(String raw) {
        VersionRules.Parsed version = VersionRules.parse(raw == null ? null : raw.trim());
        return version == null ? raw : version.displayVersion();
    }

    public record Header(String version, String detail) {}

    public static Header header(String raw, String updateBase) {
        return header(raw, updateBase, false);
    }

    public static Header header(String raw, String updateBase, boolean credit) {
        VersionRules.Parsed version = VersionRules.parseBuild(raw);
        String shown = version == null ? raw : version.displayVersion();
        String detail = "";
        if (version != null && version.isSnapshot()) {
            if (credit) {
                shown = "SNAPSHOT";
                detail = updateBase == null ? version.buildInfo()
                    : L10n.tr("gtnhclienttweaks.chrome.snapshotBuild", displayVersion(updateBase), version.buildInfo());
            } else if (updateBase != null) {
                detail = L10n.tr("gtnhclienttweaks.chrome.snapshotBase", displayVersion(updateBase));
            }
        } else if (version != null && version.isDev()) {
            detail = L10n.tr("gtnhclienttweaks.chrome.build", version.displayBase(), version.buildInfo());
            if (version.isDirty()) detail += " · §6Dirty";
        }
        return new Header(credit ? L10n.tr("gtnhclienttweaks.chrome.credit", shown) : shown, detail);
    }

    public static String stageName(String raw) {
        VersionRules.Parsed version = VersionRules.parse(raw);
        return version == null ? "" : L10n.tr("gtnhclienttweaks.update.stage." + version.channel());
    }
}
