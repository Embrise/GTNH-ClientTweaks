package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.update.ReleaseFeed;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.gradle.api.GradleException;

/** Local review copy only. The URLs and the asset metadata come from the verified CI artifact. */
public record ManifestCandidate(String manifest, String v1) {
    public static final String V1_NAME = "v1.json";

    public static void write(String track, String minecraft, Path current, Path verified, Path currentV1, Path output)
            throws IOException {
        Path legacy = output.resolveSibling(V1_NAME);
        for (Path target : List.of(output, legacy)) {
            if (Files.exists(target) && (Files.isSameFile(verified, target)
                    || current != null && Files.isSameFile(current, target)
                    || currentV1 != null && Files.isSameFile(currentV1, target)))
                throw new GradleException("Keep inputs outside the candidate outputs: " + target);
        }
        ManifestCandidate candidate = merge(track, minecraft, current == null ? null : read(current),
            read(verified), currentV1 == null ? null : read(currentV1));
        Files.createDirectories(output.getParent());
        if (candidate.v1 == null) Files.deleteIfExists(legacy); // Don't carry a prior candidate into this release.
        else replace(legacy, candidate.v1);
        replace(output, candidate.manifest);
    }

    private static void replace(Path output, String candidate) throws IOException {
        Path temporary = Files.createTempFile(output.getParent(), "candidate-", ".tmp");
        try {
            Files.writeString(temporary, candidate);
            Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String read(Path path) throws IOException {
        if (Files.size(path) > VersionRules.MAX_MANIFEST_BYTES)
            throw new GradleException("Update metadata exceeds 2 MiB: " + path);
        return Files.readString(path);
    }

    static ManifestCandidate merge(String track, String minecraft, String current, String verified, String currentV1) {
        try {
            return assemble(track, minecraft, current, verified, currentV1);
        } catch (IllegalArgumentException invalid) {
            throw new GradleException("Invalid update metadata: " + invalid.getMessage(), invalid);
        }
    }

    private static ManifestCandidate assemble(String track, String minecraft, String current, String verified, String currentV1) {
        Map<String, Object> entry = MiniJson.asObject(MiniJson.parseMetadata(verified));
        Parsed next = ReleaseFeed.validate(entry, track, minecraft);
        requirePublishedUrl((String) entry.get("releaseUrl"), "tag/" + next.tag());
        requirePublishedUrl((String) entry.get("downloadUrl"), "download/" + next.tag() + "/" + next.jarFileName());
        ReleaseFeed previous = current == null ? new ReleaseFeed(null, null, new LinkedHashMap<>())
            : ReleaseCheck.checkManifest(next, current);
        Map<String, Object> stable = previous.stable();
        Map<String, Object> preview = previous.prerelease();
        Map<String, Object> history = previous.history();
        if (next.isPrerelease()) {
            archive(history, preview);
            preview = entry;
        } else {
            archive(history, stable);
            stable = entry;
            if (preview != null && !VersionRules.isNewerOnSameTrack((String) preview.get("version"), next.value())) {
                archive(history, preview);
                preview = null;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (stable != null) result.put("stable", stable);
        if (preview != null) result.put("prerelease", preview);
        result.put("history", history);
        String json = encode(result);
        ReleaseFeed.read(json, track, minecraft);
        String v1 = currentV1 != null && next.isStable() && !next.isRevision() ? legacyFeed(next, entry, currentV1) : null;
        return new ManifestCandidate(json, v1);
    }

    // v1 clients read a single ordinary release at the root and the four preceding stable summaries.
    private static String legacyFeed(Parsed next, Map<String, Object> entry, String current) {
        Map<String, Object> old = MiniJson.asObject(MiniJson.parseMetadata(current));
        if (old == null || !(old.get("schemaVersion") instanceof Number schema) || !"1".equals(schema.toString())
                || !next.track().equals(old.get("track")))
            throw new GradleException("Expected v1.json for " + next.track());

        Map<String, Object> history = MiniJson.asObject(old.get("history"));
        String previous = MiniJson.asString(old.get("version"), "");
        if (history == null || history.containsKey(previous))
            throw new GradleException("Invalid v1.json history");
        history.put(previous, old.get("summary"));
        for (var note : history.entrySet()) {
            Parsed prior = VersionRules.parse(note.getKey());
            if (!VersionRules.sameTrack(next, prior) || !prior.isStable() || prior.isRevision()
                    || next.compareProductVersion(prior) <= 0 || !(note.getValue() instanceof String text) || text.isBlank())
                throw new GradleException("Invalid previous v1 release: " + note.getKey());
        }
        Map<String, Object> recent = new LinkedHashMap<>();
        history.keySet().stream().map(VersionRules::parse).sorted((a, b) -> b.compareProductVersion(a))
            .limit(4).forEach(v -> recent.put(v.value(), history.get(v.value())));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schemaVersion", 1);
        result.put("track", next.track());
        result.putAll(entry);
        result.put("history", recent);
        return encode(result);
    }

    private static String encode(Map<String, Object> result) {
        String json = MiniJson.toJson(result, true) + "\n";
        if (json.getBytes(StandardCharsets.UTF_8).length > VersionRules.MAX_MANIFEST_BYTES)
            throw new GradleException("Complete feed exceeds the 2 MiB client limit, including history");
        return json;
    }

    private static void archive(Map<String, Object> history, Map<String, Object> entry) {
        if (entry != null) history.put((String) entry.get("version"), entry.get("summary"));
    }

    private static void requirePublishedUrl(String value, String path) {
        URI actual = URI.create(value);
        URI expected = URI.create(ReleaseCheck.PUBLIC_REPOSITORY + "/releases/" + path);
        if (!expected.getScheme().equals(actual.getScheme()) || !expected.getAuthority().equals(actual.getAuthority()) || !expected.getPath().equals(actual.getPath())
                || actual.getRawQuery() != null || actual.getRawFragment() != null)
            throw new GradleException("Expected the published GitHub URL for " + path);
    }
}
