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
    public record Checkout(String head, String branch, boolean dirty) implements java.io.Serializable {}
    public record Identity(String version, String snapshotBase, Checkout checkout, String tagObject)
        implements java.io.Serializable {}

    public interface Parameters extends ValueSourceParameters {
        Property<File> getDirectory();
        Property<String> getTrack();
        Property<String> getBootstrapVersion();
        Property<String> getReleaseTag();
        Property<String> getMainlineAt();
    }

    @Override public Identity obtain() {
        Parameters p = getParameters();
        return resolve(p.getDirectory().get(), p.getTrack().get(), p.getBootstrapVersion().getOrElse(""),
            p.getReleaseTag().getOrElse(""), p.getMainlineAt().getOrElse(""));
    }

    static Identity resolve(File directory, String track, String bootstrapVersion, String releaseTag) {
        return resolve(directory, track, bootstrapVersion, releaseTag, "");
    }

    static Identity resolve(File directory, String track, String bootstrapVersion, String releaseTag, String mainlineAt) {
        Git git = new Git(directory);
        Checkout checkout = git.checkout();
        String head = checkout.head();
        var repository = git.run("rev-parse", "--is-shallow-repository", "--show-prefix", "--short=7", head).lines().toList();
        if (repository.size() != 3 || !repository.get(1).isEmpty())
            throw new GradleException("The project must be at the root of its own Git checkout");
        if (!repository.get(0).equals("false"))
            throw new GradleException("Full Git history is required to derive the version. Fetch with --unshallow.");
        String hash = repository.get(2);
        String task;
        try {
            task = VersionRules.taskForBranch(track, checkout.branch());
        } catch (IllegalArgumentException invalid) {
            throw new GradleException(invalid.getMessage(), invalid);
        }
        String tagObject = "";
        Map<String, Parsed> reachable = new HashMap<>();
        Set<String> pastReleases = new HashSet<>();
        Map<Parsed, Long> stages = new HashMap<>();
        Parsed base = null;
        long bestDistance = Long.MAX_VALUE;
        String tags = git.run("for-each-ref", "--merged=" + head,
            "--format=%(refname:strip=2) %(ahead-behind:" + head + ") %(objectname)", "refs/tags");
        for (String row : tags.lines().toList()) {
            String[] fields = row.split(" ");
            Parsed candidate = VersionRules.parseExistingTag(fields[0]);
            if (candidate == null || !track.equals(candidate.track())) continue;
            reachable.put(candidate.value(), candidate);
            // A merged tag is zero commits ahead. Its behind count is exactly tag..HEAD, including merges.
            long distance = Long.parseLong(fields[2]);
            if (distance == 0 && fields[0].equals(releaseTag)) tagObject = fields[3];
            if (candidate.isStage()) stages.put(candidate, distance);
            if (!candidate.isTrackedRelease()) continue;
            if (distance > 0) pastReleases.add(candidate.value());
            if (distance < bestDistance || distance == bestDistance && candidate.compareProductVersion(base) > 0) {
                base = candidate;
                bestDistance = distance;
            }
        }
        if (!releaseTag.isEmpty() || !mainlineAt.isEmpty()) {
            if (checkout.dirty()) throw new GradleException("A release build requires a clean worktree");
            Parsed release;
            if (mainlineAt.isEmpty()) {
                release = VersionRules.parseTag(releaseTag);
                if (release == null || !track.equals(release.track()))
                    throw new GradleException("Invalid release tag: " + releaseTag);
                if (tagObject.isEmpty()) throw new GradleException("Tag must exist and point to HEAD: " + releaseTag);
            } else {
                if (!releaseTag.isEmpty()) throw new GradleException("Choose either -PmainlineAt or -PreleaseTag.");
                release = mainlineRelease(git, track, pastReleases);
                if (release == null) release = VersionRules.snapshotVersion(track, hash, mainlineAt);
            }
            if (!release.isSnapshot()) {
                checkAncestry(release, reachable);
                return new Identity(release.value(), null, checkout, tagObject);
            }
            if (base == null) throw new GradleException("A snapshot requires a reachable release on " + track);
            if (!head.startsWith(release.commit()))
                throw new GradleException("Snapshot hash does not match its tagged commit: " + releaseTag);
            return new Identity(release.value(), base.value(), checkout, tagObject);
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
        String timestamp = git.run("show", "-s", "--no-show-signature", "--format=%cI", head);
        Parsed dev = VersionRules.developmentVersion(base, task, bestDistance, timestamp, hash, checkout.dirty());
        return new Identity(dev.value(), null, checkout, "");
    }

    public static String localTags(File directory) {
        return new Git(directory).run("tag", "--list");
    }

    // A rerun at the tagged commit must select the same version. Older notes stay in the archive.
    private static Parsed mainlineRelease(Git git, String track, Set<String> pastReleases) {
        Parsed selected = null;
        String paths = git.run("ls-files", "--", ":(glob)releases/" + track + "/v*/notes.md");
        for (String path : paths.lines().toList()) {
            Parsed version = VersionRules.parseTag(path.substring("releases/".length(), path.length() - "/notes.md".length()));
            if (version == null || !version.isTrackedRelease()) throw new GradleException("Invalid release notes path: " + path);
            if (pastReleases.contains(version.value())) continue;
            if (selected != null) throw new GradleException("Multiple pending releases: " + selected.tag() + ", " + version.tag());
            selected = version;
        }
        return selected;
    }

    private static void checkAncestry(Parsed version, Map<String, Parsed> reachable) {
        String tag = version.tag();
        if (version.isStage() && !reachable.containsKey(version.publicBase()))
            throw new GradleException("A stage requires its reachable public baseline: " + version.tag());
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
    }

    static class Git {
        private final File directory;
        Git(File directory) { this.directory = directory; }

        Checkout checkout() {
            String head = "", branch = "";
            boolean dirty = false;
            String status = run("status", "--porcelain=v2", "--branch", "--no-ahead-behind", "--untracked-files=normal");
            for (String line : status.lines().toList()) {
                if (line.startsWith("# branch.oid ")) head = line.substring("# branch.oid ".length());
                else if (line.startsWith("# branch.head ")) branch = line.substring("# branch.head ".length());
                else if (!line.startsWith("# ")) dirty = true;
            }
            if (!head.matches("[0-9a-f]{40}|[0-9a-f]{64}") || branch.isEmpty())
                throw new GradleException("Expected a Git checkout with a commit");
            return new Checkout(head, branch, dirty);
        }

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
