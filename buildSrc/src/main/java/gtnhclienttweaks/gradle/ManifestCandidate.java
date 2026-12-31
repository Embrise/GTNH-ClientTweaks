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
import java.util.Map;
import org.gradle.api.GradleException;

/** Local review copy only. The URLs and the asset metadata come from the verified CI artifact. */
public final class ManifestCandidate {
    private ManifestCandidate() {}

    public static void write(String track, String minecraft, Path current, Path verified, Path output) throws IOException {
        if (Files.exists(output) && (current != null && Files.isSameFile(current, output) || Files.isSameFile(verified, output)))
            throw new GradleException("Keep both inputs outside the candidate output: " + output);
        String candidate = merge(track, minecraft, current == null ? null : read(current), read(verified));
        Files.createDirectories(output.getParent());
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

    static String merge(String track, String minecraft, String current, String verified) {
        try {
            return assemble(track, minecraft, current, verified);
        } catch (IllegalArgumentException invalid) {
            throw new GradleException("Invalid update metadata: " + invalid.getMessage(), invalid);
        }
    }

    private static String assemble(String track, String minecraft, String current, String verified) {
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
        String json = MiniJson.toJson(result, true) + "\n";
        if (json.getBytes(StandardCharsets.UTF_8).length > VersionRules.MAX_MANIFEST_BYTES)
            throw new GradleException("Complete feed exceeds the 2 MiB client limit, including history");
        ReleaseFeed.read(json, track, minecraft);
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
