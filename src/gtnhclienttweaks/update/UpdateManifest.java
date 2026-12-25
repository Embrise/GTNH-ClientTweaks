package gtnhclienttweaks.update;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.ModVersion;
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
        return parseEntry(parseRoot(jsonText));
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
        String version = MiniJson.asString(root.get("version"), "").trim();
        String releaseUrl = MiniJson.asString(root.get("releaseUrl"), FALLBACK_RELEASE_URL).trim();
        String downloadUrl = MiniJson.asString(root.get("downloadUrl"), "").trim();
        String fileName = MiniJson.asString(root.get("fileName"), "").trim();
        String sha256 = MiniJson.asString(root.get("sha256"), "").trim();
        long size = root.get("size") instanceof Number ? ((Number) root.get("size")).longValue() : 0L;
        String gtnhRange = MiniJson.asString(root.get("gtnhRange"), "").trim();
        String summary = MiniJson.asString(root.get("summary"), "").trim();
        if (version.isEmpty() || downloadUrl.isEmpty() || fileName.isEmpty() || sha256.isEmpty()) {
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.missingFields"));
        }

        // An absent declaration in a published v1 manifest means no extra dependencies.
        Map<String, String[]> reqMods = root.containsKey("requiredMods")
            ? parseRequiredMods(root.get("requiredMods")) : new LinkedHashMap<>();
        if (!validReleaseVersion(version))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
        UpdateManifest manifest = new UpdateManifest(version, releaseUrl, downloadUrl, fileName, sha256, size, gtnhRange, summary, reqMods);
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
        Map<String, String> notes = new TreeMap<>((a, b) -> ModVersion.compareVersion(b, a));
        if (history.isEmpty()) return java.util.Collections.singletonMap(version, summary);
        String track = ModVersion.extractTrack(version);
        String base = ModVersion.displayVersion(version).split("-", 2)[0];
        boolean preview = ModVersion.isPrerelease(version);
        for (Map.Entry<String, String> entry : history.entrySet()) {
            String key = entry.getKey();
            if (!track.equals(ModVersion.extractTrack(key))) continue;
            if (!ModVersion.isStable(key) && !(preview && ModVersion.isPrerelease(key)
                    && ModVersion.displayVersion(key).startsWith(base + "-"))) continue;
            try {
                if (ModVersion.compareVersion(key, current) > 0 && ModVersion.compareVersion(key, version) < 0)
                    notes.put(key, entry.getValue());
            } catch (NumberFormatException ignored) {
                // An oversized optional version must not hide the update.
            }
        }
        notes.put(version, summary);
        return notes;
    }

    // Optional metadata must never prevent a stable update.
    static UpdateManifest preview(Map<String, Object> root, String stable, String current) {
        Map<String, Object> entry = MiniJson.asObject(root.get("prerelease"));
        if (entry == null) return null;
        try {
            UpdateManifest p = parseEntry(entry);
            if (!ModVersion.isPrerelease(p.version)
                || !ModVersion.extractTrack(current).equals(ModVersion.extractTrack(p.version))
                || ModVersion.compareVersion(p.version, stable) <= 0
                || ModVersion.compareVersion(p.version, current) <= 0
                || !Sha256.isValidSha256(p.sha256) || !UpdateFiles.isHttpUrl(p.downloadUrl)
                || !UpdateFiles.isSafeJarName(p.fileName) || p.size <= 0
                || !p.fileName.equals("GTNH-ClientTweaks-" + p.version + ".jar")) return null;
            return p;
        } catch (IOException | NumberFormatException invalid) {
            return null;
        }
    }

    static Map<String, String[]> parseRequiredMods(Object value) throws IOException {
        Map<String, Object> raw = MiniJson.asObject(value);
        if (raw == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
        Map<String, String[]> result = new LinkedHashMap<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> bounds = MiniJson.asObject(entry.getValue());
            if (id.trim().isEmpty() || !seen.add(id.toLowerCase(Locale.ROOT)) || bounds == null
                || (bounds.containsKey("min") && !(bounds.get("min") instanceof String))
                || (bounds.containsKey("max") && !(bounds.get("max") instanceof String)))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
            String min = MiniJson.asString(bounds.get("min"), "").trim();
            String max = MiniJson.asString(bounds.get("max"), "").trim();
            if (!validBound(min) || !validBound(max))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
            result.put(id, new String[]{min, max});
        }
        return result;
    }

    private static boolean validBound(String bound) {
        if (bound.isEmpty()) return true;
        if (bound.length() > 128 || !bound.matches("[0-9]+(?:\\.[0-9]+)*")) return false;
        try {
            for (String part : bound.split("\\.")) Integer.parseInt(part);
            return true;
        } catch (NumberFormatException invalid) {
            return false;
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

    static boolean validReleaseVersion(String version) {
        if (version == null || version.length() > 100 || ModVersion.extractTrack(version).isEmpty()
                || (!ModVersion.isStable(version) && !ModVersion.isPrerelease(version))) return false;
        try {
            ModVersion.compareVersion(version, version);
            return true;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    public String checkCompatibility(Map<String, String> installedMods) {
        if (requiredMods == null || requiredMods.isEmpty()) return null;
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
            if (!min.isEmpty() && ModVersion.compareNumericVersion(actual, min) < 0) {
                return L10n.tr("gtnhclienttweaks.update.manifest.modTooOld", modId, actual, min);
            }
            if (!max.isEmpty() && ModVersion.compareNumericVersion(actual, max) > 0) {
                return L10n.tr("gtnhclienttweaks.update.manifest.modTooNew", modId, actual, max);
            }
        }
        return null;
    }
}
