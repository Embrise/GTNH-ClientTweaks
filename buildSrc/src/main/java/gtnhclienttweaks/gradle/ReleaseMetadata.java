package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.update.ReleaseFeed;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Compatibility declared by the active track, shared by mcmod.info and release entries. */
public final class ReleaseMetadata {
    private final String track, range;
    private final Map<String, Object> dependencies;

    public ReleaseMetadata(String track, String json) {
        this.track = track;
        Map<String, Object> config = MiniJson.asObject(MiniJson.parseMetadata(json));
        if (config == null || !config.keySet().equals(Set.of("gtnhRange", "requiredMods")))
            throw new IllegalArgumentException("Expected gtnhRange and requiredMods for " + track);
        ReleaseFeed.validateCompatibility(track, config);
        range = (String) config.get("gtnhRange");
        dependencies = MiniJson.asObject(config.get("requiredMods"));
    }

    public String range() { return range; }

    public Map<String, Object> entry(Parsed release, String minecraftVersion, String digest, long size, String summary) {
        if (release.isDev() || !track.equals(release.track()))
            throw new IllegalArgumentException("Expected a tagged build for " + track);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("fileName", release.jarFileName());
        fields.put("sha256", digest);
        fields.put("size", size);
        if (!release.isTrackedRelease()) return fields;
        if (summary == null || summary.isBlank()) throw new IllegalArgumentException("Missing release notes for " + release.tag());
        fields.put("version", release.value());
        fields.put("mcVersion", minecraftVersion);
        fields.put("gtnhRange", range);
        fields.put("summary", summary);
        fields.put("requiredMods", dependencies);
        return fields;
    }
}
