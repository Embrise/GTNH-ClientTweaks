package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.update.UpdateFeed;
import gtnhclienttweaks.update.UpdateFeed.Entry;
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
        Entry entry = UpdateFeed.entry(MiniJson.parseMetadata(verified), track, minecraft);
        Parsed next = entry.version();
        requirePublishedUrl(entry.text("releaseUrl"), "tag/" + next.tag());
        requirePublishedUrl(entry.text("downloadUrl"), "download/" + next.tag() + "/" + next.jarFileName());

        UpdateFeed feed = current == null ? new UpdateFeed(track, null, null, Map.of())
            : ReleaseCheck.checkManifest(next, current);
        Entry stable = feed.stable(), preview = feed.prerelease();
        Map<String, String> history = new LinkedHashMap<>(feed.history());
        if (stable != null && next.compareProductVersion(stable.version()) <= 0)
            throw new GradleException("Cannot move behind the current stable release");
        if (next.isPrerelease()) {
            if (preview != null && next.compareProductVersion(preview.version()) <= 0)
                throw new GradleException("Cannot move behind the current preview");
            retire(history, preview);
            preview = entry;
        } else {
            retire(history, stable);
            stable = entry;
            if (preview != null && preview.version().compareProductVersion(next) <= 0) {
                retire(history, preview);
                preview = null;
            }
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", VersionRules.SCHEMA_VERSION);
        root.put("track", track);
        if (stable != null) root.put("stable", stable.fields());
        if (preview != null) root.put("prerelease", preview.fields());
        root.put("history", history);
        String json = MiniJson.toJson(root, true) + "\n";
        if (json.getBytes(StandardCharsets.UTF_8).length > VersionRules.MAX_MANIFEST_BYTES)
            throw new GradleException("Feed exceeds the 2 MiB client limit, including history");
        UpdateFeed.parse(json, track, minecraft);
        return json;
    }

    private static void retire(Map<String, String> history, Entry previous) {
        if (previous != null) history.put(previous.version().value(), previous.text("summary"));
    }

    private static void requirePublishedUrl(String value, String path) {
        URI actual = URI.create(value);
        URI expected = URI.create(ReleaseCheck.PUBLIC_REPOSITORY + "/releases/" + path);
        if (!expected.getScheme().equals(actual.getScheme()) || !expected.getAuthority().equals(actual.getAuthority()) || !expected.getPath().equals(actual.getPath())
                || actual.getRawQuery() != null || actual.getRawFragment() != null)
            throw new GradleException("Expected the published GitHub URL for " + path);
    }
}
