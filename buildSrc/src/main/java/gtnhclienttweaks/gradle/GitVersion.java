package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.gradle.api.GradleException;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ValueSource;
import org.gradle.api.provider.ValueSourceParameters;

/** The resolved identity is tracked by Gradle as a configuration input. */
public abstract class GitVersion implements ValueSource<GitVersion.Identity, GitVersion.Parameters> {
    public record Identity(String version, String snapshotBase) implements java.io.Serializable {}

    public interface Parameters extends ValueSourceParameters {
        Property<File> getDirectory();
        Property<String> getTrack();
        Property<String> getBootstrapVersion();
        Property<String> getReleaseTag();
        Property<String> getSnapshotAt();
    }

    @Override public Identity obtain() {
        Parameters p = getParameters();
        return resolve(p.getDirectory().get(), p.getTrack().get(), p.getBootstrapVersion().getOrElse(""),
            p.getReleaseTag().getOrElse(""), p.getSnapshotAt().getOrElse(""));
    }

    static Identity resolve(File directory, String track, String bootstrapVersion, String releaseTag) {
        return resolve(directory, track, bootstrapVersion, releaseTag, "");
    }

    static Identity resolve(File directory, String track, String bootstrapVersion, String releaseTag, String snapshotAt) {
        Git git = new Git(directory);
        String head = git.run("rev-parse", "--verify", "HEAD");
        if (!git.run("rev-parse", "--show-prefix").isEmpty())
            throw new GradleException("The project must be at the root of its own Git checkout");
        if ("true".equals(git.run("rev-parse", "--is-shallow-repository")))
            throw new GradleException("Full Git history is required to derive the version. Fetch with --unshallow.");
        String task;
        try {
            task = VersionRules.taskForBranch(track, git.run("rev-parse", "--abbrev-ref", "HEAD"));
        } catch (IllegalArgumentException invalid) {
            throw new GradleException(invalid.getMessage(), invalid);
        }
        boolean dirty = !git.run("status", "--porcelain", "--untracked-files=normal").isEmpty();
        Map<String, Parsed> reachable = new HashMap<>();
        Map<Parsed, Long> stages = new HashMap<>();
        Parsed base = null;
        long bestDistance = Long.MAX_VALUE;
        String tags = git.run("for-each-ref", "--merged=" + head,
            "--format=%(refname:strip=2) %(ahead-behind:" + head + ")", "refs/tags");
        for (String row : tags.lines().toList()) {
            String[] fields = row.split(" ");
            Parsed candidate = VersionRules.parseExistingTag(fields[0]);
            if (candidate == null || !track.equals(candidate.track())) continue;
            reachable.put(candidate.value(), candidate);
            // A merged tag is zero commits ahead. Its behind count is exactly tag..HEAD, including merges.
            long distance = Long.parseLong(fields[2]);
            if (candidate.isStage()) stages.put(candidate, distance);
            if (!candidate.isTrackedRelease()) continue;
            if (distance < bestDistance || distance == bestDistance && candidate.compareProductVersion(base) > 0) {
                base = candidate;
                bestDistance = distance;
            }
        }
        if (!releaseTag.isEmpty() || !snapshotAt.isEmpty()) {
            Parsed release;
            if (snapshotAt.isEmpty()) {
                release = tagged(git, reachable, head, track, releaseTag, dirty);
            } else {
                if (!releaseTag.isEmpty() || dirty)
                    throw new GradleException("A snapshot candidate requires a clean worktree without -PreleaseTag.");
                release = VersionRules.snapshotVersion(track, git.run("rev-parse", "--short=7", head), snapshotAt);
            }
            if (!release.isSnapshot()) return new Identity(release.value(), null);
            if (base == null) throw new GradleException("A snapshot requires a reachable release on " + track);
            if (!head.startsWith(release.commit()))
                throw new GradleException("Snapshot hash does not match its tagged commit: " + releaseTag);
            return new Identity(release.value(), base.value());
        }
        if (base == null) {
            base = VersionRules.parse(bootstrapVersion);
            if (base == null || !track.equals(base.track()) || !base.isStable() || base.isRevision())
                throw new GradleException("No reachable tag for " + track
                    + ". Fetch the release tags or specify an approved first release with -PbootstrapVersion.");
            String root = git.run("rev-list", "--max-parents=0", head);
            if (root.isEmpty() || root.contains("\n")) throw new GradleException("Tag a baseline for this multi-root history");
            bestDistance = Long.parseLong(git.run("rev-list", "--count", root + ".." + head));
        } else {
            // Only dev counts from a stage. A snapshot always updates from the public release above.
            for (var entry : stages.entrySet()) {
                Parsed stage = entry.getKey();
                long distance = entry.getValue();
                if (!stage.publicBase().equals(base.publicBase())) continue;
                if (distance < bestDistance || distance == bestDistance && stage.stageNumber() > base.stageNumber()) {
                    base = stage;
                    bestDistance = distance;
                }
            }
        }
        String hash = git.run("rev-parse", "--short=7", head);
        String timestamp = git.run("show", "-s", "--format=%cI", head);
        return new Identity(VersionRules.developmentVersion(base, task, bestDistance, timestamp, hash, dirty).value(), null);
    }

    static String localTags(File directory) {
        return new Git(directory).run("tag", "--list");
    }

    // Compare the tag object itself across repositories, including its annotation.
    static String tagObjectAtHead(File directory, String tag) {
        Git git = new Git(directory);
        String object = git.run("rev-parse", "--verify", "refs/tags/" + tag);
        if (!git.run("rev-parse", "--verify", object + "^{commit}").equals(git.run("rev-parse", "--verify", "HEAD")))
            throw new GradleException("Tag must point to HEAD: " + tag);
        return object;
    }

    private static void checkStageBase(Parsed version, Map<String, Parsed> reachable) {
        if (version.isStage() && !reachable.containsKey(version.publicBase()))
            throw new GradleException("A stage requires its reachable public baseline: " + version.tag());
    }

    private static Parsed tagged(Git git, Map<String, Parsed> reachable, String head, String track, String tag, boolean dirty) {
        Parsed version = VersionRules.parseTag(tag);
        if (version == null || !track.equals(version.track())) throw new GradleException("Invalid release tag: " + tag);
        if (dirty) throw new GradleException("A tagged build requires a clean worktree");
        if (!reachable.containsKey(version.value())
                || !head.equals(git.run("rev-parse", "refs/tags/" + tag + "^{commit}")))
            throw new GradleException("Tag must exist and point to HEAD: " + tag);
        checkStageBase(version, reachable);
        Set<Integer> inherited = new HashSet<>();
        for (Parsed prior : reachable.values()) {
            if (prior.value().equals(version.value())) continue;
            if (version.isStage() && version.publicBase().equals(prior.publicBase())
                    && version.stageNumber() <= prior.stageNumber())
                throw new GradleException("Stage number must advance within its public base: " + prior.tag());
            if (version.isTrackedRelease() && prior.isTrackedRelease() && version.sameReleaseBase(prior)
                    && version.compareProductVersion(prior) <= 0)
                throw new GradleException("Release would move backwards within its base version: " + prior.tag());
            if (version.isRevision() && prior.isStable() && version.sameReleaseBase(prior))
                inherited.add(prior.revisionNumber());
        }
        if (version.isRevision()) {
            if (!inherited.contains(0))
                throw new GradleException("A revision requires its reachable ordinary stable tag: " + tag);
            // The order check bounds all distinct predecessors to [0, N). Zero is the ordinary release.
            if (inherited.size() != version.revisionNumber())
                throw new GradleException("A revision must inherit every preceding revision starting with +rev1: " + tag);
        }
        return version;
    }

    static class Git {
        private final File directory;
        Git(File directory) { this.directory = directory; }

        String run(String... args) {
            return runWithInput(null, args);
        }

        String runWithInput(String input, String... args) {
            List<String> command = new ArrayList<>();
            command.add("git");
            command.add("--no-replace-objects");
            command.add("--no-optional-locks");
            command.addAll(Arrays.asList(args));
            try {
                ProcessBuilder builder = new ProcessBuilder(command).directory(directory).redirectErrorStream(true);
                builder.environment().put("LC_ALL", "C");
                // Do not inherit injected checkout authorization headers.
                builder.environment().remove("GIT_CONFIG_COUNT");
                Process process = builder.start();
                try (var stdin = process.getOutputStream()) {
                    if (input != null) stdin.write(input.getBytes(StandardCharsets.UTF_8));
                }
                String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (process.waitFor() != 0) throw new GradleException("git " + String.join(" ", args) + ": " + result);
                return result;
            } catch (IOException e) {
                throw new GradleException("Cannot run git " + args[0], e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GradleException("Interrupted while running Git", e);
            }
        }
    }
}
