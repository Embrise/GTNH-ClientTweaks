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
        VersionRules.Parsed version = VersionRules.parse(raw);
        if (version == null) return new Header(raw, "");
        String detail = version.buildInfo();
        if (version.isDev() || version.isSnapshot() && updateBase != null) {
            String base = version.isDev() ? version.displayBase() : displayVersion(updateBase);
            detail = L10n.tr("gtnhclienttweaks.chrome.build", base, detail);
        }
        return new Header(version.displayVersion(), version.isDirty() ? detail + " · §6Dirty" : detail);
    }

    public static String stageName(String raw) {
        VersionRules.Parsed version = VersionRules.parse(raw);
        return version == null ? "" : L10n.tr("gtnhclienttweaks.update.stage." + version.channel());
    }
}
