package gtnhclienttweaks.gradle;

import gtnhclienttweaks.update.ReleaseFeed;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.gradle.api.GradleException;

/** Check the public repository and update channel before tagging and in tag CI. */
public final class ReleaseCheck {
    private static final String REPOSITORY = "Embrise/GTNH-ClientTweaks";
    static final String PUBLIC_REPOSITORY = "https://github.com/" + REPOSITORY;

    private ReleaseCheck() {}

    public static void verify(String tag, File directory, boolean buildingTag) {
        Parsed candidate = VersionRules.parseTag(tag);
        if (candidate == null) throw new GradleException("Invalid release tag: " + tag);
        if (candidate.isStage()) return;

        String localTags = GitVersion.localTags(directory);
        if (!buildingTag && localTags.lines().anyMatch(tag::equals))
            throw new GradleException("Local tag already exists: " + tag);
        try {
            List<String> tags = otherPublicTags(directory, tag, buildingTag, publicTagRefs(directory));
            if (candidate.isSnapshot()) {
                if (tags.contains(tag)) throw new GradleException("Public tag already exists: " + tag);
                return;
            }
            check(candidate, tags, localTags, ReleaseCheck::get);
        } catch (IOException e) {
            throw new GradleException("Unable to verify publication of " + tag, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GradleException("Interrupted while checking published releases", e);
        }
    }

    record Response(int status, String body) {}

    private static Response get(String url) {
        try {
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "GTNH-ClientTweaks-release-check");
            try {
                int status = connection.getResponseCode();
                if (status != 200) return new Response(status, "");
                try (var input = connection.getInputStream()) {
                    byte[] bytes = input.readNBytes(VersionRules.MAX_MANIFEST_BYTES + 1);
                    if (bytes.length > VersionRules.MAX_MANIFEST_BYTES) throw new GradleException("Oversize response: " + url);
                    return new Response(status, new String(bytes, StandardCharsets.UTF_8));
                }
            } finally {
                connection.disconnect();
            }
        } catch (IOException e) {
            throw new GradleException("Cannot read " + url, e);
        }
    }

    private static List<String> publicTagRefs(File directory) throws IOException, InterruptedException {
        // No credentials or checkout authorization headers are needed for this public repository.
        ProcessBuilder git = new ProcessBuilder("git", "-c", "credential.helper=", "-c", "http.extraHeader=",
            "-c", "http.https://github.com/.extraHeader=", "-c", "http.lowSpeedLimit=1", "-c", "http.lowSpeedTime=30",
            "ls-remote", "--tags", "--refs", PUBLIC_REPOSITORY + ".git").directory(directory).redirectError(ProcessBuilder.Redirect.DISCARD);
        git.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = git.start();
        try (var output = process.inputReader(StandardCharsets.UTF_8)) {
            List<String> tags = output.lines().toList();
            if (process.waitFor() != 0) throw new GradleException("Cannot read public tags from " + PUBLIC_REPOSITORY);
            return tags;
        } finally {
            process.destroy();
        }
    }

    // A preflight reserves every spelling. Tag CI sees its own newly pushed ref too.
    static List<String> otherPublicTags(File directory, String tag, boolean buildingTag, List<String> refs) {
        String expected = buildingTag ? GitVersion.tagObjectAtHead(directory, tag) : null;
        boolean found = false;
        List<String> others = new ArrayList<>();
        for (String line : refs) {
            int start = line.indexOf("\trefs/tags/");
            if (start < 1) throw new GradleException("Invalid response from git ls-remote");
            String name = line.substring(start + "\trefs/tags/".length());
            if (buildingTag && tag.equals(name)) {
                if (!expected.equals(line.substring(0, start)))
                    throw new GradleException("Public tag differs from the checked-out tag: " + tag);
                found = true;
            } else {
                others.add(name);
            }
        }
        if (buildingTag && !found) throw new GradleException("Missing public tag: " + tag);
        return others;
    }

    static void check(Parsed candidate, List<String> publicTags, String localTags, Function<String, Response> get) {
        checkTags(candidate, publicTags, "public tag");
        // GitVersion separately verifies the checked-out tag and its ancestry during tagged builds.
        List<String> others = localTags.lines().filter(tag -> !tag.equals(candidate.tag())).toList();
        checkTags(candidate, others, "local tag");
        Response feed = get.apply(VersionRules.manifestUrlForVersion(candidate.value()));
        if (feed.status == 404) {
            // A renamed tag can predate the feed. Check the file's history, including deletions.
            String path = "update/" + candidate.track() + "/" + VersionRules.MANIFEST_NAME;
            Response history = get.apply("https://api.github.com/repos/" + REPOSITORY
                + "/commits?sha=gh-pages&path=" + path + "&per_page=1");
            if (history.status != 200)
                throw new GradleException("Cannot verify gh-pages history for " + path + ": HTTP " + history.status);
            if (history.body.matches("\\s*\\[\\s*]\\s*")) return;
            throw new GradleException("Missing " + path + " (HTTP 404). Check its gh-pages history before publishing.");
        }
        if (feed.status != 200)
            throw new GradleException("Cannot verify update manifest for " + candidate.track() + ": HTTP " + feed.status);
        checkManifest(candidate, feed.body);
    }

    /** Both publication checks and offline assembly must reserve every published version. */
    static ReleaseFeed checkManifest(Parsed candidate, String body) {
        try {
            ReleaseFeed feed = ReleaseFeed.read(body, candidate.track(), ReleaseFeed.MINECRAFT);
            if (feed.stable() != null) {
                Parsed stable = VersionRules.parse((String) feed.stable().get("version"));
                if (candidate.compareProductVersion(stable) <= 0)
                    throw new GradleException(candidate.value() + " must follow stable " + stable.value());
            }
            if (candidate.isPrerelease() && feed.prerelease() != null) {
                Parsed preview = VersionRules.parse((String) feed.prerelease().get("version"));
                if (candidate.compareProductVersion(preview) <= 0)
                    throw new GradleException(candidate.value() + " must follow prerelease " + preview.value());
            }
            for (String version : feed.history().keySet()) requireAdvance(candidate, VersionRules.parse(version), "history");
            return feed;
        } catch (IllegalArgumentException invalid) {
            throw new GradleException("Invalid published manifest for " + candidate.track(), invalid);
        }
    }

    private static void checkTags(Parsed candidate, List<String> tags, String source) {
        for (String tag : tags) {
            Parsed prior = VersionRules.parseExistingTag(tag);
            if (!VersionRules.sameTrack(candidate, prior) || !prior.isTrackedRelease()) continue;
            requireAdvance(candidate, prior, source);
        }
    }

    private static void requireAdvance(Parsed candidate, Parsed prior, String source) {
        if (candidate.value().equals(prior.value()))
            throw new GradleException(candidate.value() + " is already used by " + source);
        if (candidate.sameReleaseBase(prior) && candidate.compareProductVersion(prior) < 0)
            throw new GradleException(candidate.value() + " must follow " + source + " " + prior.value());
    }
}
