package gtnhclienttweaks.update;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** One selectable release and the notes relevant to that release. */
public final class UpdateOffer {
    public static final String FALLBACK_RELEASE_URL = "https://github.com/Embrise/GTNH-ClientTweaks/releases/latest";

    public final String version;
    public final String releaseUrl;
    public final String downloadUrl;
    public final String fileName;
    public final String sha256;
    public final long size;
    public final String gtnhRange;
    public final String summary;
    private final Map<String, String> history = new LinkedHashMap<>();
    private final Map<String, String[]> requiredMods;
    private final String declaration;

    UpdateOffer(UpdateFeed.Entry entry, UpdateFeed feed) {
        version = entry.version().value();
        releaseUrl = entry.text("releaseUrl");
        downloadUrl = entry.text("downloadUrl");
        fileName = entry.text("fileName");
        sha256 = entry.text("sha256");
        size = entry.size();
        gtnhRange = entry.text("gtnhRange");
        summary = entry.text("summary");
        declaration = MiniJson.toJson(entry.fields().get("requiredMods"), false);
        requiredMods = entry.dependencies();
        history.putAll(feed.history());
        if (feed.stable() != null && entry != feed.stable())
            history.put(feed.stable().version().value(), feed.stable().text("summary"));
    }

    /** Only the target has download metadata. Older entries are display text. */
    public Map<String, String> notesSince(String current) {
        Parsed target = VersionRules.parse(version), running = VersionRules.parse(current);
        if (history.isEmpty() || !VersionRules.sameTrack(target, running))
            return java.util.Collections.singletonMap(version, summary);
        Map<Parsed, String> sorted = new TreeMap<>((a, b) -> b.compareProductVersion(a));
        for (Map.Entry<String, String> entry : history.entrySet()) {
            Parsed prior = VersionRules.parse(entry.getKey());
            if (!VersionRules.sameTrack(target, prior)) continue;
            if (!prior.isStable() && !(target.isPrerelease() && prior.isPrerelease()
                    && prior.sameReleaseBase(target))) continue;
            if (prior.compareProductVersion(running) > 0 && prior.compareProductVersion(target) < 0)
                sorted.put(prior, entry.getValue());
        }
        sorted.put(target, summary);
        Map<String, String> notes = new LinkedHashMap<>();
        sorted.forEach((release, text) -> notes.put(release.value(), text));
        return notes;
    }

    String requiredModsJson() { return declaration; }

    public String checkCompatibility(Map<String, String> installedMods) {
        return checkCompatibility(requiredMods, installedMods);
    }

    static String checkCompatibility(Map<String, String[]> requiredMods, Map<String, String> installedMods) {
        if (requiredMods.isEmpty()) return null;
        Map<String, String> lowerLookup = new LinkedHashMap<>();
        if (installedMods != null) {
            for (Map.Entry<String, String> e : installedMods.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    lowerLookup.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
                }
            }
        }
        for (Map.Entry<String, String[]> e : requiredMods.entrySet()) {
            String modId = e.getKey();
            String[] bounds = e.getValue();
            String min = bounds[0], max = bounds[1];
            String actual = lowerLookup.get(modId.toLowerCase(Locale.ROOT));
            if (actual == null || actual.isEmpty()) {
                return L10n.tr("gtnhclienttweaks.update.manifest.missingMod", modId);
            }
            if (!min.isEmpty() && DependencyVersion.compare(actual, min) < 0) {
                return L10n.tr("gtnhclienttweaks.update.manifest.modTooOld", modId, actual, min);
            }
            if (!max.isEmpty() && DependencyVersion.compare(actual, max) > 0) {
                return L10n.tr("gtnhclienttweaks.update.manifest.modTooNew", modId, actual, max);
            }
        }
        return null;
    }
}
