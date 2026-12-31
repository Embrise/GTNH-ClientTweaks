package gtnhclienttweaks.update;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Update manifest for one compatibility track, including requiredMods checks.
 */
public final class UpdateManifest {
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

    public UpdateManifest(
        String version,
        String releaseUrl,
        String downloadUrl,
        String fileName,
        String sha256,
        long size,
        String gtnhRange,
        String summary,
        Map<String, String[]> requiredMods
    ) {
        this.version = version;
        this.releaseUrl = releaseUrl;
        this.downloadUrl = downloadUrl;
        this.fileName = fileName;
        this.sha256 = sha256;
        this.size = size;
        this.gtnhRange = gtnhRange;
        this.summary = summary;
        this.requiredMods = new LinkedHashMap<>();
        if (requiredMods != null) requiredMods.forEach((id, bounds) ->
            this.requiredMods.put(id, bounds == null ? new String[0] : bounds.clone()));
    }

    public static UpdateManifest parse(String jsonText) throws IOException {
        return stable(parseRoot(jsonText));
    }

    static Map<String, Object> parseRoot(String jsonText) throws IOException {
        Object parsed;
        try {
            parsed = MiniJson.parseMetadata(jsonText);
        } catch (RuntimeException e) {
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"), e);
        }
        Map<String, Object> root = MiniJson.asObject(parsed);
        if (root == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.rootObject"));
        return root;
    }

    static UpdateManifest parseEntry(Map<String, Object> root) throws IOException {
        String releaseUrl = MiniJson.asString(root.get("releaseUrl"), FALLBACK_RELEASE_URL).trim();
        String downloadUrl = MiniJson.asString(root.get("downloadUrl"), "").trim();
        String fileName = MiniJson.asString(root.get("fileName"), "").trim();
        String sha256 = MiniJson.asString(root.get("sha256"), "").trim();
        long size = 0L;
        if (root.get("size") instanceof Number bytes) {
            try {
                size = Long.parseLong(bytes.toString());
            } catch (NumberFormatException invalid) {
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"), invalid);
            }
        }
        String gtnhRange = MiniJson.asString(root.get("gtnhRange"), "").trim();
        String summary = MiniJson.asString(root.get("summary"), "").trim();
        if (!root.containsKey("version") || downloadUrl.isEmpty() || fileName.isEmpty() || sha256.isEmpty()) {
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.missingFields"));
        }
        Parsed release = VersionRules.parseManifestVersion(root);
        if (release == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));

        // An absent declaration in a published v1 manifest means no extra dependencies.
        Map<String, String[]> reqMods = root.containsKey("requiredMods")
            ? parseRequiredMods(root.get("requiredMods")) : new LinkedHashMap<>();
        UpdateManifest manifest = new UpdateManifest(release.value(), releaseUrl, downloadUrl, fileName, sha256, size, gtnhRange, summary, reqMods);
        Map<String, Object> entries = MiniJson.asObject(root.get("history"));
        if (entries != null) {
            for (Map.Entry<String, Object> entry : entries.entrySet()) {
                if (entry.getValue() instanceof String) {
                    String text = ((String) entry.getValue()).trim();
                    if (!text.isEmpty()) manifest.history.put(entry.getKey(), text);
                }
            }
        }
        return manifest;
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
                sorted.putIfAbsent(prior, entry.getValue()); // Equal ordinal aliases retain the first published text.
        }
        sorted.put(target, summary);
        Map<String, String> notes = new LinkedHashMap<>();
        sorted.forEach((release, text) -> notes.put(release.value(), text));
        return notes;
    }

    /** v1 keeps a legacy-readable ordinary release at the root. */
    static UpdateManifest stable(Map<String, Object> root) throws IOException {
        UpdateManifest fallback = parseEntry(root);
        Parsed base = VersionRules.parse(fallback.version);
        if (!base.isStable() || base.isRevision())
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
        Map<String, Object> entry = MiniJson.asObject(root.get("stableRev"));
        if (entry == null) return fallback;
        try {
            UpdateManifest revision = parseEntry(entry);
            Parsed candidate = VersionRules.parse(revision.version);
            if (!candidate.isRevision() || !VersionRules.sameTrack(candidate, base) || !candidate.sameReleaseBase(base)
                || !revision.hasValidDownload()) return fallback;
            fallback.history.forEach(revision.history::putIfAbsent);
            revision.history.putIfAbsent(fallback.version, fallback.summary);
            return revision;
        } catch (IOException invalid) {
            return fallback;
        }
    }

    private boolean hasValidDownload() {
        if (size <= 0 || size > VersionRules.MAX_DOWNLOAD_BYTES || !Sha256.isValidSha256(sha256)
                || !VersionRules.matchesReleaseJarName(version, fileName) || !UpdateFiles.isHttpUrl(downloadUrl)) return false;
        try {
            return new java.net.URI(downloadUrl).getHost() != null;
        } catch (java.net.URISyntaxException malformed) {
            return false;
        }
    }

    // Optional metadata must never prevent a stable update.
    static UpdateManifest preview(Map<String, Object> root, String stable, String current) {
        Map<String, Object> entry = MiniJson.asObject(root.get("prerelease"));
        if (entry == null) return null;
        try {
            UpdateManifest p = parseEntry(entry);
            if (!VersionRules.isPrerelease(p.version)
                || !VersionRules.isNewerOnSameTrack(p.version, stable)
                || !VersionRules.isNewerOnSameTrack(p.version, current)
                || !p.hasValidDownload()) return null;
            return p;
        } catch (IOException invalid) {
            return null;
        }
    }

    static Map<String, String[]> parseRequiredMods(Object value) throws IOException {
        try {
            return DependencyVersion.parseRequiredMods(value);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"), invalid);
        }
    }

    String requiredModsJson() {
        Map<String, Object> raw = new LinkedHashMap<>();
        requiredMods.forEach((id, bounds) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            if (bounds.length > 0 && bounds[0] != null) entry.put("min", bounds[0]);
            if (bounds.length > 1 && bounds[1] != null) entry.put("max", bounds[1]);
            raw.put(id, entry);
        });
        return MiniJson.toJson(raw, false);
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
            String min = bounds != null && bounds.length > 0 ? bounds[0] : "";
            String max = bounds != null && bounds.length > 1 ? bounds[1] : "";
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
