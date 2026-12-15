package gtnhclienttweaks.update;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Update manifest model parsed from update.json with requiredMods compatibility checking.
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
    public final Map<String, String[]> requiredMods;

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
        this.requiredMods = requiredMods;
    }

    public static UpdateManifest parse(String jsonText) throws IOException {
        return parseEntry(parseRoot(jsonText));
    }

    static Map<String, Object> parseRoot(String jsonText) throws IOException {
        Object parsed;
        try {
            parsed = MiniJson.parse(jsonText);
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

        Map<String, String[]> reqMods = new LinkedHashMap<>();
        Map<String, Object> rawMods = MiniJson.asObject(root.get("requiredMods"));
        if (rawMods != null) {
            for (Map.Entry<String, Object> e : rawMods.entrySet()) {
                Map<String, Object> bounds = MiniJson.asObject(e.getValue());
                if (bounds == null) continue;
                reqMods.put(e.getKey(), new String[]{
                    MiniJson.asString(bounds.get("min"), "").trim(),
                    MiniJson.asString(bounds.get("max"), "").trim()
                });
            }
        }
        return new UpdateManifest(version, releaseUrl, downloadUrl, fileName, sha256, size, gtnhRange, summary, reqMods);
    }

    // Optional metadata must never prevent a stable update.
    static UpdateManifest preview(Map<String, Object> root, String stable, String current) {
        Map<String, Object> entry = MiniJson.asObject(root.get("prerelease"));
        if (entry == null) return null;
        try {
            if (entry.containsKey("requiredMods")) {
                Map<String, Object> mods = MiniJson.asObject(entry.get("requiredMods"));
                if (mods == null) return null;
                for (Object value : mods.values()) {
                    Map<String, Object> bounds = MiniJson.asObject(value);
                    if (bounds == null || (bounds.containsKey("min") && !(bounds.get("min") instanceof String))
                        || (bounds.containsKey("max") && !(bounds.get("max") instanceof String))) return null;
                }
            }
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
