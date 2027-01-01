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
        VersionRules.Parsed base = VersionRules.parse(updateBase);
        VersionRules.Parsed version = VersionRules.parse(raw, base != null && base.isTrackedRelease() ? base.track() : "");
        String shown = version == null ? raw : version.displayVersion();
        String detail = "";
        if (version != null && version.isSnapshot()) {
            if (VersionRules.sameTrack(version, base) && base.isTrackedRelease())
                detail = L10n.tr("gtnhclienttweaks.chrome.snapshotBase", base.displayVersion());
            // The entire identifier gets its own line even at the minimum GUI width.
            if (credit) return new Header(L10n.tr("gtnhclienttweaks.chrome.provider")
                + (detail.isEmpty() ? "" : " · " + detail), shown);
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
