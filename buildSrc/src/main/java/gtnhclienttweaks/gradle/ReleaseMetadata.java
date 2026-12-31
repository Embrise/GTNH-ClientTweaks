package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.update.DependencyVersion;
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
        validateCompatibility(track, config);
        range = (String) config.get("gtnhRange");
        dependencies = MiniJson.asObject(config.get("requiredMods"));
    }

    static void validateCompatibility(String track, Map<String, Object> config) {
        String range = MiniJson.asString(config.get("gtnhRange"), "");
        String[] bounds = range.split("–", -1);
        if (bounds.length > 2 || endpoint(track, bounds[0]).compareProductVersion(endpoint(track, bounds[bounds.length - 1])) > 0)
            throw new IllegalArgumentException("Invalid gtnhRange for " + track + ": " + range);
        var dependencies = MiniJson.asObject(config.get("requiredMods"));
        DependencyVersion.parseRequiredMods(dependencies);
        for (var mod : dependencies.entrySet()) {
            if (!mod.getKey().equals(mod.getKey().trim())
                    || !Set.of("min", "max").containsAll(MiniJson.asObject(mod.getValue()).keySet()))
                throw new IllegalArgumentException("Invalid requiredMods entry for " + mod.getKey());
        }
    }

    private static Parsed endpoint(String track, String value) {
        Parsed parsed = VersionRules.parse(value);
        if (parsed == null || !parsed.track().isEmpty() || !parsed.isStable()
                || !(value.equals(track) || value.startsWith(track + ".")))
            throw new IllegalArgumentException("Pack version " + value + " does not belong to " + track);
        return parsed;
    }

    public String range() { return range; }

    public String entry(Parsed release, String minecraftVersion, String digest, long size, String summary) {
        if (!release.isTrackedRelease() || !track.equals(release.track()))
            throw new IllegalArgumentException("Expected a public release for " + track);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("schemaVersion", VersionRules.SCHEMA_VERSION);
        fields.put("track", track);
        fields.put("version", release.value());
        fields.put("fileName", release.jarFileName());
        fields.put("sha256", digest);
        fields.put("size", size);
        fields.put("mcVersion", minecraftVersion);
        fields.put("gtnhRange", range);
        fields.put("summary", summary);
        fields.put("requiredMods", dependencies);
        return MiniJson.toJson(fields, true) + "\n";
    }
}
