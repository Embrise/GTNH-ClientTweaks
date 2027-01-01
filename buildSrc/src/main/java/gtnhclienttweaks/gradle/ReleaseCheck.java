package gtnhclienttweaks.gradle;

import gtnhclienttweaks.update.ReleaseFeed;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Check the public repository and update channel before tagging and in tag CI. */
public final class ReleaseCheck {
    private ReleaseCheck() {}

    public static void verify(String tag, String localTags, String tagObject) {
        Parsed candidate = VersionRules.parseTag(tag);
        if (candidate == null || candidate.isSnapshot()) throw new IllegalArgumentException("Expected a regular or stage tag: " + tag);
        if (candidate.isStage()) return;

        if (tagObject.isEmpty() && localTags.lines().anyMatch(tag::equals))
            throw new IllegalArgumentException("Local tag already exists: " + tag);
        try {
            List<String> tags = otherPublicTags(tag, tagObject, GitHub.refs(null, "refs/tags/*"));
            check(candidate, tags, localTags, ReleaseCheck::get);
        } catch (IOException e) {
            throw new IllegalArgumentException("Unable to verify publication of " + tag, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("Interrupted while checking published releases", e);
        }
    }

    record Response(int status, String body) {}

    static Response get(String url) {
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
                    if (bytes.length > VersionRules.MAX_MANIFEST_BYTES) throw new IllegalArgumentException("Oversize response: " + url);
                    return new Response(status, new String(bytes, StandardCharsets.UTF_8));
                }
            } finally {
                connection.disconnect();
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read " + url, e);
        }
    }

    // A preflight reserves every spelling. Tag CI sees its own newly pushed ref too.
    static List<String> otherPublicTags(String tag, String tagObject, List<String> refs) {
        boolean buildingTag = !tagObject.isEmpty();
        if (buildingTag && !refs.contains(tagObject + "\trefs/tags/" + tag))
            throw new IllegalArgumentException("Missing or changed public tag: " + tag);
        List<String> others = new ArrayList<>();
        for (String line : refs) {
            int start = line.indexOf("\trefs/tags/");
            if (start < 1) throw new IllegalArgumentException("Invalid response from git ls-remote");
            String name = line.substring(start + "\trefs/tags/".length());
            if (!name.endsWith("^{}") && !(buildingTag && tag.equals(name))) others.add(name);
        }
        return others;
    }

    static void check(Parsed candidate, List<String> publicTags, String localTags, Function<String, Response> get) {
        checkTags(candidate, publicTags, "public tag");
        // Only the canonical spelling can match the ref checked above.
        List<String> others = localTags.lines().filter(tag -> !tag.equals(candidate.tag())).toList();
        checkTags(candidate, others, "local tag");
        Response feed = get.apply(VersionRules.manifestUrlForVersion(candidate.value()));
        if (feed.status == 404) {
            // A renamed tag can predate the feed. Check the file's history, including deletions.
            String path = "update/" + candidate.track() + "/" + VersionRules.MANIFEST_NAME;
            Response history = get.apply(GitHub.API
                + "/commits?sha=gh-pages&path=" + path + "&per_page=1");
            if (history.status != 200)
                throw new IllegalArgumentException("Cannot verify gh-pages history for " + path + ": HTTP " + history.status);
            if (history.body.matches("\\s*\\[\\s*]\\s*")) return;
            throw new IllegalArgumentException("Missing " + path + " (HTTP 404). Check its gh-pages history before publishing.");
        }
        if (feed.status != 200)
            throw new IllegalArgumentException("Cannot verify update manifest for " + candidate.track() + ": HTTP " + feed.status);
        checkManifest(candidate, feed.body);
    }

    /** Both publication checks and offline assembly must reserve every published version. */
    static ReleaseFeed checkManifest(Parsed candidate, String body) {
        ReleaseFeed feed = ReleaseFeed.read(body, candidate.track(), ReleaseFeed.MINECRAFT);
        if (feed.stable() != null) {
            Parsed stable = VersionRules.parse((String) feed.stable().get("version"));
            if (candidate.compareProductVersion(stable) <= 0)
                throw new IllegalArgumentException(candidate.value() + " must follow stable " + stable.value());
        }
        if (candidate.isPrerelease() && feed.prerelease() != null) {
            Parsed preview = VersionRules.parse((String) feed.prerelease().get("version"));
            if (candidate.compareProductVersion(preview) <= 0)
                throw new IllegalArgumentException(candidate.value() + " must follow prerelease " + preview.value());
        }
        for (String version : feed.history().keySet()) requireAdvance(candidate, VersionRules.parse(version), "history");
        return feed;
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
            throw new IllegalArgumentException(candidate.value() + " is already used by " + source);
        if (candidate.sameReleaseBase(prior) && candidate.compareProductVersion(prior) < 0)
            throw new IllegalArgumentException(candidate.value() + " must follow " + source + " " + prior.value());
    }
}
