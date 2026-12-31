package gtnhclienttweaks.update;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.net.URI;
import java.util.Map;
import java.util.Set;

/** One checked document for publishing and reading updates. The enclosing URL selects the track. */
public record ReleaseFeed(Map<String, Object> stable, Map<String, Object> prerelease, Map<String, Object> history) {
    public static final String MINECRAFT = "1.7.10";
    private static final Set<String> CHANNELS = Set.of("stable", "prerelease", "history");
    private static final Set<String> FIELDS = Set.of("version", "fileName", "sha256", "size", "mcVersion",
        "gtnhRange", "summary", "requiredMods", "releaseUrl", "downloadUrl");

    public static ReleaseFeed read(String json, String track, String minecraft) {
        return read(json, track, minecraft, null);
    }

    static ReleaseFeed read(String json, String track, String minecraft, URI origin) {
        Map<String, Object> root = MiniJson.asObject(MiniJson.parseMetadata(json));
        if (root == null || !CHANNELS.containsAll(root.keySet())) throw new IllegalArgumentException("Invalid update feed");
        Map<String, Object> history = MiniJson.asObject(root.get("history"));
        if (history == null) throw new IllegalArgumentException("Expected a history object");
        for (Map.Entry<String, Object> note : history.entrySet()) {
            version(note.getKey(), track);
            if (!(note.getValue() instanceof String text) || text.isBlank())
                throw new IllegalArgumentException("Invalid release notes for " + note.getKey());
        }
        Map<String, Object> stable = channel(root, "stable", track, minecraft, history, origin);
        Map<String, Object> preview = channel(root, "prerelease", track, minecraft, history, origin);
        if (stable != null && preview != null &&
                !VersionRules.isNewerOnSameTrack((String) preview.get("version"), (String) stable.get("version")))
            throw new IllegalArgumentException("Prerelease must follow stable");
        return new ReleaseFeed(stable, preview, history);
    }

    private static Map<String, Object> channel(Map<String, Object> root, String name, String track, String minecraft,
                                                Map<String, Object> history, URI origin) {
        if (!root.containsKey(name)) return null;
        Map<String, Object> entry = MiniJson.asObject(root.get(name));
        Parsed release = validate(entry, track, minecraft, origin);
        if (release.isStable() != "stable".equals(name) || history.containsKey(release.value()))
            throw new IllegalArgumentException("Invalid " + name + " target " + release.value());
        return entry;
    }

    public static Parsed validate(Map<String, Object> entry, String track, String minecraft) {
        return validate(entry, track, minecraft, null);
    }

    private static Parsed validate(Map<String, Object> entry, String track, String minecraft, URI origin) {
        if (entry == null || !entry.keySet().equals(FIELDS)) throw new IllegalArgumentException("Invalid release fields");
        Parsed release = version(MiniJson.asString(entry.get("version"), ""), track);
        Object size = entry.get("size");
        if (!release.jarFileName().equals(entry.get("fileName")) || !minecraft.equals(entry.get("mcVersion"))
                || !(entry.get("sha256") instanceof String sha) || sha.length() != 64 || !Sha256.isValidSha256(sha)
                || !(size instanceof Number bytes) || !bytes.toString().matches("[1-9][0-9]{0,7}")
                || bytes.longValue() > VersionRules.MAX_DOWNLOAD_BYTES
                || MiniJson.asString(entry.get("summary"), "").isBlank()
                || !validLink(entry.get("releaseUrl"), null) || !validLink(entry.get("downloadUrl"), origin))
            throw new IllegalArgumentException("Invalid release metadata for " + release.value());
        validateCompatibility(track, entry);
        return release;
    }

    private static Parsed version(String value, String track) {
        Parsed release = VersionRules.parse(value);
        if (release == null || !release.isTrackedRelease() || !track.equals(release.track()))
            throw new IllegalArgumentException("Invalid release for " + track + " " + value);
        return release;
    }

    // A local HTTP feed may use its own origin. Public feeds and all published links require HTTPS.
    private static boolean validLink(Object value, URI origin) {
        URI url = URI.create(MiniJson.asString(value, ""));
        if (url.getHost() == null || url.getUserInfo() != null) return false;
        return "https".equalsIgnoreCase(url.getScheme()) || origin != null && "http".equals(origin.getScheme())
            && "127.0.0.1".equals(origin.getHost()) && "http".equals(url.getScheme())
            && origin.getAuthority().equals(url.getAuthority());
    }

    public static void validateCompatibility(String track, Map<String, Object> entry) {
        String range = MiniJson.asString(entry.get("gtnhRange"), "");
        String[] bounds = range.split("–", -1);
        if (bounds.length > 2 || endpoint(track, bounds[0]).compareProductVersion(endpoint(track, bounds[bounds.length - 1])) > 0)
            throw new IllegalArgumentException("Invalid gtnhRange for " + track + " " + range);
        DependencyVersion.parseRequiredMods(entry.get("requiredMods"));
    }

    private static Parsed endpoint(String track, String value) {
        Parsed parsed = VersionRules.parse(value);
        if (parsed == null || !parsed.track().isEmpty() || !parsed.isStable()
                || !(value.equals(track) || value.startsWith(track + ".")))
            throw new IllegalArgumentException("Pack version " + value + " does not belong to " + track);
        return parsed;
    }
}
