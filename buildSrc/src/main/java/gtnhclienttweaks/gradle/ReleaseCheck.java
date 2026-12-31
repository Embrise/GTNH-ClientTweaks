package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.gradle.api.GradleException;

/** Read-only checks against the public project sharing our update channel. */
public final class ReleaseCheck {
    private static final String ORIGINAL = "https://github.com/Embrise/GTNH-ClientTweaks.git";

    private ReleaseCheck() {}

    public static void verify(String tag, File directory, boolean buildingTag) {
        Parsed candidate = VersionRules.parseTag(tag);
        if (candidate == null) throw new GradleException("Expected a canonical tag: <track>/v<version>");
        if (candidate.isStage()) return;

        String localTags = GitVersion.localTags(directory);
        if (!buildingTag && localTags.lines().anyMatch(tag::equals))
            throw new GradleException("Local tag already exists: " + tag);
        String url = VersionRules.manifestUrlForVersion(candidate.value());
        try {
            List<String> tags = originalTags(directory);
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            try {
                int status = connection.getResponseCode();
                String body = status == 200 ? readManifest(connection) : "";
                check(candidate, tags, localTags, status, body);
            } finally {
                connection.disconnect();
            }
        } catch (IOException e) {
            throw new GradleException("Unable to verify the original tags and " + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GradleException("Interrupted while checking published releases", e);
        }
    }

    private static String readManifest(HttpURLConnection connection) throws IOException {
        try (var input = connection.getInputStream()) {
            byte[] bytes = input.readNBytes(VersionRules.MAX_MANIFEST_BYTES + 1);
            if (bytes.length > VersionRules.MAX_MANIFEST_BYTES) throw new GradleException("Oversize manifest: " + connection.getURL());
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static List<String> originalTags(File directory) throws IOException, InterruptedException {
        // No credentials or checkout authorization headers are needed for this public repository.
        ProcessBuilder git = new ProcessBuilder("git", "-c", "credential.helper=", "-c", "http.extraHeader=",
            "-c", "http.https://github.com/.extraHeader=", "-c", "http.lowSpeedLimit=1", "-c", "http.lowSpeedTime=30",
            "ls-remote", "--tags", "--refs", ORIGINAL).directory(directory).redirectError(ProcessBuilder.Redirect.DISCARD);
        git.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = git.start();
        try (var output = process.inputReader(StandardCharsets.UTF_8)) {
            List<String> tags = output.lines().map(line -> {
                int start = line.indexOf("\trefs/tags/");
                if (start < 0) throw new GradleException("Invalid response from git ls-remote");
                return line.substring(start + "\trefs/tags/".length());
            }).toList();
            if (process.waitFor() != 0) throw new GradleException("Cannot read public tags from " + ORIGINAL);
            return tags;
        } finally {
            process.destroy();
        }
    }

    static void check(Parsed candidate, List<String> originalTags, String localTags, int status, String body) {
        boolean established = checkTags(candidate, originalTags, "original tag");
        // GitVersion separately verifies the checked-out tag and its ancestry during tagged builds.
        List<String> others = localTags.lines().filter(tag -> !tag.equals(candidate.tag())).toList();
        established |= checkTags(candidate, others, "local tag");
        // The first tag on a new track may precede creation of its v1.json.
        if (status == 404 && !established) return;
        if (status != 200)
            throw new GradleException("Cannot verify update manifest for " + candidate.track() + ": HTTP " + status);

        checkManifest(candidate, body);
    }

    /** Both publication checks and offline assembly must reserve every published version. */
    static Map<String, Object> checkManifest(Parsed candidate, String body) {
        try {
            Map<String, Object> root = MiniJson.asObject(MiniJson.parseMetadata(body));
            Parsed base = checkEntry(candidate, root);
            if (!base.isStable() || base.isRevision()) throw new IllegalArgumentException("Invalid ordinary root");
            if (root.containsKey("stableRev")) {
                Parsed rev = checkEntry(candidate, MiniJson.asObject(root.get("stableRev")));
                if (!rev.isRevision() || !rev.sameReleaseBase(base)) throw new IllegalArgumentException("Invalid stableRev");
            }
            if (root.containsKey("prerelease")) {
                Parsed preview = checkEntry(candidate, MiniJson.asObject(root.get("prerelease")));
                if (!preview.isPrerelease()) throw new IllegalArgumentException("Invalid prerelease");
            }
            return root;
        } catch (IllegalArgumentException invalid) {
            throw new GradleException("Invalid published manifest for " + candidate.track(), invalid);
        }
    }

    private static boolean checkTags(Parsed candidate, List<String> tags, String source) {
        boolean established = false;
        for (String tag : tags) {
            Parsed prior = GitVersion.readTag(tag);
            if (!VersionRules.sameTrack(candidate, prior) || !prior.isTrackedRelease()) continue;
            established = true;
            requireAdvance(candidate, prior, source);
        }
        return established;
    }

    private static Parsed checkEntry(Parsed candidate, Map<String, Object> entry) {
        Parsed version = VersionRules.parseManifestVersion(entry);
        if (!VersionRules.sameTrack(candidate, version))
            throw new IllegalArgumentException("Invalid published version");
        requireAdvance(candidate, version, "manifest");
        if (entry.containsKey("history")) {
            Map<String, Object> history = MiniJson.asObject(entry.get("history"));
            if (history == null) throw new IllegalArgumentException("Invalid history");
            history.forEach((key, notes) -> {
                Parsed prior = GitVersion.readTag(key);
                if (prior == null || !prior.isTrackedRelease() || !(notes instanceof String))
                    throw new IllegalArgumentException("Invalid history entry");
                if (VersionRules.sameTrack(candidate, prior)) requireAdvance(candidate, prior, "history");
            });
        }
        return version;
    }

    private static void requireAdvance(Parsed candidate, Parsed prior, String source) {
        if (candidate.value().equals(prior.value()))
            throw new GradleException(candidate.value() + " is already used by " + source);
        if (candidate.sameReleaseBase(prior) && candidate.compareProductVersion(prior) < 0)
            throw new GradleException(candidate.value() + " must follow " + source + " " + prior.value());
    }
}
