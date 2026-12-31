package gtnhclienttweaks.update;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** One wire format for the release builder, publication checks and in-game updates. */
public record UpdateFeed(String track, Entry stable, Entry prerelease, Map<String, String> history) {
    private static final Set<String> ROOT = Set.of("schemaVersion", "track", "stable", "prerelease", "history");
    private static final Set<String> FIELDS = Set.of("version", "fileName", "size", "sha256", "releaseUrl",
        "downloadUrl", "mcVersion", "gtnhRange", "summary", "requiredMods");

    public record Entry(Parsed version, Map<String, Object> fields, Map<String, String[]> dependencies) {
        public String text(String key) { return (String) fields.get(key); }
        public long size() { return ((Number) fields.get("size")).longValue(); }
    }

    public static UpdateFeed parse(String json, String track, String minecraft) {
        var root = MiniJson.asObject(MiniJson.parseMetadata(json));
        if (root == null || !ROOT.containsAll(root.keySet()) || !track.equals(root.get("track"))
                || !(root.get("schemaVersion") instanceof Number schema)
                || !Integer.toString(VersionRules.SCHEMA_VERSION).equals(schema.toString()))
            throw new IllegalArgumentException("Invalid feed schema or track");
        Entry stable = root.containsKey("stable") ? entry(root.get("stable"), track, minecraft) : null;
        Entry preview = root.containsKey("prerelease") ? entry(root.get("prerelease"), track, minecraft) : null;
        if (stable == null && preview == null) throw new IllegalArgumentException("Empty feed");
        if (stable != null && !stable.version.isStable()) throw new IllegalArgumentException("Expected a stable release");
        if (preview != null && (!preview.version.isPrerelease()
                || stable != null && preview.version.compareProductVersion(stable.version) <= 0))
            throw new IllegalArgumentException("Expected a preview ahead of stable");

        var notes = MiniJson.asObject(root.get("history"));
        if (notes == null) throw new IllegalArgumentException("Expected a history object");
        Map<String, String> history = new LinkedHashMap<>();
        notes.forEach((key, value) -> {
            Parsed prior = VersionRules.parse(key);
            if (prior == null || !prior.isTrackedRelease() || !prior.track().equals(track)
                    || !(value instanceof String text) || text.trim().isEmpty()
                    || stable != null && key.equals(stable.version.value())
                    || preview != null && key.equals(preview.version.value()))
                throw new IllegalArgumentException("Invalid or repeated history entry: " + key);
            history.put(key, text);
        });
        return new UpdateFeed(track, stable, preview, history);
    }

    public static Entry entry(Object raw, String track, String minecraft) {
        var fields = MiniJson.asObject(raw);
        if (fields == null || !fields.keySet().equals(FIELDS)) throw new IllegalArgumentException("Invalid release fields");
        Parsed version = VersionRules.parse(MiniJson.asString(fields.get("version"), ""));
        if (version == null || !version.isTrackedRelease() || !version.track().equals(track)
                || !version.jarFileName().equals(fields.get("fileName")) || !minecraft.equals(fields.get("mcVersion"))
                || !Sha256.isValidSha256(MiniJson.asString(fields.get("sha256"), ""))
                || MiniJson.asString(fields.get("summary"), "").trim().isEmpty()
                || !(fields.get("size") instanceof Number size) || !size.toString().matches("[1-9][0-9]{0,7}")
                || size.longValue() > VersionRules.MAX_DOWNLOAD_BYTES)
            throw new IllegalArgumentException("Invalid release identity or asset");
        for (String key : new String[]{"downloadUrl", "releaseUrl"}) {
            if (!acceptsUrl(MiniJson.asString(fields.get(key), "")))
                throw new IllegalArgumentException("Invalid " + key);
        }
        return new Entry(version, fields, validateCompatibility(track, fields));
    }

    static boolean acceptsUrl(String url) {
        if (url == null) return false;
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null && uri.getUserInfo() == null && ("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public static Map<String, String[]> validateCompatibility(String track, Map<String, Object> fields) {
        String range = MiniJson.asString(fields.get("gtnhRange"), "");
        String[] bounds = range.split("–", -1);
        if (bounds.length > 2 || endpoint(track, bounds[0]) > endpoint(track, bounds[bounds.length - 1]))
            throw new IllegalArgumentException("Invalid gtnhRange for " + track + ": " + range);
        return DependencyVersion.parseRequiredMods(fields.get("requiredMods"));
    }

    private static int endpoint(String track, String value) {
        if (!value.matches("(?:0|[1-9][0-9]*)(?:\\.(?:0|[1-9][0-9]*)){2}")
                || !(value.equals(track) || value.startsWith(track + ".")))
            throw new IllegalArgumentException("Pack version " + value + " does not belong to " + track);
        return Integer.parseInt(value.substring(value.lastIndexOf('.') + 1));
    }
}
