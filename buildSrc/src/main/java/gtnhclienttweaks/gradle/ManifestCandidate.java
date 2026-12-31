package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.update.DependencyVersion;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.gradle.api.GradleException;

/** Local review copy only. The URLs and the asset metadata come from the verified CI artifact. */
public final class ManifestCandidate {
    private static final Set<String> VERIFIED_FIELDS = Set.of("schemaVersion", "track", "version", "fileName",
        "sha256", "size", "mcVersion", "gtnhRange", "summary", "requiredMods", "releaseUrl", "downloadUrl");

    private ManifestCandidate() {}

    public static void write(String track, String minecraft, Path current, Path verified, Path output) throws IOException {
        if (Files.exists(output) && (Files.isSameFile(current, output) || Files.isSameFile(verified, output)))
            throw new GradleException("Keep both inputs outside the candidate output: " + output);
        String candidate = merge(track, minecraft, read(current), read(verified));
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
        Parsed next = VersionRules.parseManifestVersion(entry);
        if (next == null || !track.equals(next.track()) || !entry.keySet().equals(VERIFIED_FIELDS)
                || !minecraft.equals(entry.get("mcVersion")) || MiniJson.asString(entry.get("summary"), "").isBlank())
            throw new GradleException("Expected a verified update entry for " + track + " / Minecraft " + minecraft);
        ReleaseMetadata.validateCompatibility(track, entry);
        checkAsset(next, entry, false);

        Map<String, Object> root = ReleaseCheck.checkManifest(next, current);
        Map<String, Object> revision = MiniJson.asObject(root.get("stableRev"));
        Map<String, Object> preview = MiniJson.asObject(root.get("prerelease"));
        Map<String, Object> notes = new LinkedHashMap<>();
        Parsed base = checkPublished(root, minecraft, true, notes);
        if (revision != null) checkPublished(revision, minecraft, false, notes);
        Parsed priorPreview = preview == null ? null : checkPublished(preview, minecraft, false, notes);

        // ReleaseCheck reserves versions within each base. Moving an active slot also requires global ordering.
        if (next.compareProductVersion(base) <= 0 || (next.isRevision() && !next.sameReleaseBase(base)))
            throw new GradleException(next.value() + " cannot advance stable base " + base.value());
        if (next.isPrerelease()) {
            if (priorPreview != null && next.compareProductVersion(priorPreview) <= 0)
                throw new GradleException(next.value() + " cannot replace " + priorPreview.value());
            // Preview clients only read the nested history, unlike revision clients which inherit the root.
            archive(entry, preview);
            root.put("prerelease", entry);
        } else {
            archive(root, revision);
            if (next.isRevision()) {
                root.put("stableRev", entry);
            } else {
                archive(root, root);
                root.remove("stableRev");
                root.putAll(entry);
            }
            if (priorPreview != null && priorPreview.compareProductVersion(next) <= 0) {
                archive(root, preview);
                root.remove("prerelease");
            }
        }

        String json = MiniJson.toJson(root, true) + "\n";
        if (json.getBytes(StandardCharsets.UTF_8).length > VersionRules.MAX_MANIFEST_BYTES)
            throw new GradleException("Complete v1.json exceeds the 2 MiB client limit, including history");
        return json;
    }

    private static Parsed checkPublished(Map<String, Object> entry, String minecraft, boolean root,
                                         Map<String, Object> notes) {
        Parsed version = VersionRules.parseManifestVersion(entry);
        if (!root && (entry.containsKey("prerelease") || entry.containsKey("stableRev")))
            throw new GradleException("Nested release slots in " + version.value());
        if (entry.containsKey("mcVersion") && !minecraft.equals(entry.get("mcVersion")))
            throw new GradleException("Unexpected Minecraft version in " + version.value());
        if (entry.containsKey("requiredMods")) DependencyVersion.parseRequiredMods(entry.get("requiredMods"));
        checkAsset(version, entry, root);
        if (entry.containsKey("summary")) remember(notes, version.value(), entry.get("summary"));
        if (entry.containsKey("history")) {
            MiniJson.asObject(entry.get("history")).forEach((key, text) -> {
                Parsed prior = VersionRules.parse(key);
                if (!VersionRules.sameTrack(prior, version) || !prior.isTrackedRelease())
                    throw new GradleException("Expected a machine version for " + version.track() + " in history: " + key);
                remember(notes, key, text);
            });
        }
        return version;
    }

    private static void remember(Map<String, Object> notes, String version, Object text) {
        if (!(text instanceof String) || ((String) text).isBlank())
            throw new GradleException("Invalid release notes for " + version);
        Object previous = notes.putIfAbsent(version, text);
        if (previous != null && !previous.equals(text))
            throw new GradleException("Conflicting release notes for " + version);
    }

    private static void archive(Map<String, Object> target, Map<String, Object> previous) {
        if (previous == null || (!previous.containsKey("summary") && !previous.containsKey("history"))) return;
        Map<String, Object> history = MiniJson.asObject(target.computeIfAbsent("history", key -> new LinkedHashMap<>()));
        if (target != previous && previous.containsKey("history")) history.putAll(MiniJson.asObject(previous.get("history")));
        if (previous.containsKey("summary")) history.put((String) previous.get("version"), previous.get("summary"));
    }

    private static void checkAsset(Parsed version, Map<String, Object> entry, boolean legacyRoot) {
        if (!version.value().equals(entry.get("version")) || !version.jarFileName().equals(entry.get("fileName"))
                || !Sha256.isValidSha256(MiniJson.asString(entry.get("sha256"), ""))
                || !https(entry.get("downloadUrl")) || (entry.containsKey("releaseUrl") && !https(entry.get("releaseUrl"))))
            throw new GradleException("Invalid file, SHA-256 or HTTPS URL for " + version.value());
        if (!legacyRoot || entry.containsKey("size")) {
            Object size = entry.get("size");
            if (!(size instanceof Number) || !size.toString().matches("[1-9][0-9]{0,7}")
                    || ((Number) size).longValue() > VersionRules.MAX_DOWNLOAD_BYTES)
                throw new GradleException("Invalid JAR size for " + version.value());
        }
    }

    private static boolean https(Object value) {
        URI url = URI.create(MiniJson.asString(value, ""));
        return "https".equalsIgnoreCase(url.getScheme()) && url.getHost() != null && url.getUserInfo() == null;
    }
}
