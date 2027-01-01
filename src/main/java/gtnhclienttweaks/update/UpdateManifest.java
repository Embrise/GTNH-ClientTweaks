package gtnhclienttweaks.update;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** A single selectable release and the notes visible from that release. */
public final class UpdateManifest {
    public static final String RELEASES_URL = "https://github.com/Embrise/GTNH-ClientTweaks/releases";
    public static final String FALLBACK_RELEASE_URL = RELEASES_URL + "/latest";

    public final String version, releaseUrl, downloadUrl, fileName, sha256, gtnhRange, summary;
    public final long size;
    private final Map<String, Object> history;
    private final Map<String, String[]> requiredMods;
    final String requiredModsJson;

    private UpdateManifest(Map<String, Object> entry, Map<String, Object> history) {
        version = (String) entry.get("version");
        releaseUrl = (String) entry.get("releaseUrl");
        downloadUrl = (String) entry.get("downloadUrl");
        fileName = (String) entry.get("fileName");
        sha256 = (String) entry.get("sha256");
        size = ((Number) entry.get("size")).longValue();
        gtnhRange = (String) entry.get("gtnhRange");
        summary = (String) entry.get("summary");
        requiredMods = DependencyVersion.parseRequiredMods(entry.get("requiredMods"));
        requiredModsJson = MiniJson.toJson(entry.get("requiredMods"), false);
        this.history = history;
    }

    record Offers(UpdateManifest stable, UpdateManifest preview, boolean published) {}

    static Offers offers(String json, String current, URI origin) throws IOException {
        try {
            Parsed running = VersionRules.parse(current);
            if (running == null || !running.canReadUpdates()) throw new IllegalArgumentException("Missing update track");
            ReleaseFeed feed = ReleaseFeed.read(json, running.track(), ReleaseFeed.MINECRAFT, origin);
            UpdateManifest stable = feed.stable() == null ? null : new UpdateManifest(feed.stable(), feed.history());
            // A prerelease installation completes its current cycle before offering the next one.
            boolean finishCycle = running.isPrerelease() && stable != null && VersionRules.isNewerOnSameTrack(stable.version, current);
            Map<String, Object> preview = feed.prerelease();
            boolean offer = running.isTrackedRelease() && !finishCycle && preview != null
                && VersionRules.isNewerOnSameTrack((String) preview.get("version"), current);
            if (!offer) return new Offers(stable, null, stable != null || preview != null);
            Map<String, Object> notes = new LinkedHashMap<>(feed.history());
            if (stable != null) notes.put(stable.version, stable.summary);
            return new Offers(stable, new UpdateManifest(preview, notes), true);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"), invalid);
        }
    }

    public Map<String, String> notesSince(String current) {
        Parsed target = VersionRules.parse(version), running = VersionRules.parse(current);
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put(version, summary);
        if (!VersionRules.sameTrack(target, running)) return notes;
        Map<Parsed, String> priorNotes = new TreeMap<>((a, b) -> b.compareProductVersion(a));
        history.forEach((key, text) -> {
            Parsed prior = VersionRules.parse(key);
            if (prior.isPrerelease() && !(target.isPrerelease() && prior.sameReleaseBase(target))) return;
            if (prior.compareProductVersion(running) > 0 && prior.compareProductVersion(target) < 0)
                priorNotes.put(prior, (String) text);
        });
        priorNotes.forEach((release, text) -> notes.put(release.value(), text));
        return notes;
    }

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
            String min = bounds[0];
            String max = bounds[1];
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
