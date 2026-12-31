package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.gradle.api.GradleException;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ValueSource;
import org.gradle.api.provider.ValueSourceParameters;

/** The resolved identity is tracked by Gradle as a configuration input. */
public abstract class GitVersion implements ValueSource<String, GitVersion.Parameters> {
    public interface Parameters extends ValueSourceParameters {
        Property<File> getDirectory();
        Property<String> getBootstrapVersion();
        Property<String> getReleaseTag();
    }

    @Override public String obtain() {
        return resolve(getParameters().getDirectory().get(), getParameters().getBootstrapVersion().get(),
            getParameters().getReleaseTag().getOrElse(""));
    }

    public static String resolve(File directory, String bootstrapVersion, String releaseTag) {
        Parsed bootstrap = VersionRules.parse(bootstrapVersion);
        if (bootstrap == null || bootstrap.tag() == null || !bootstrap.isStable() || bootstrap.isRevision())
            throw new GradleException("bootstrapVersion must be a tracked ordinary stable machine version");
        Git git = new Git(directory);
        String head = git.run("rev-parse", "--verify", "HEAD");
        if (!git.run("rev-parse", "--show-prefix").isEmpty())
            throw new GradleException("The project must be at the root of its own Git checkout");
        if ("true".equals(git.run("rev-parse", "--is-shallow-repository")))
            throw new GradleException("Full Git history is required to derive the version. Fetch with --unshallow.");
        String task;
        try {
            task = VersionRules.taskForBranch(bootstrap.track(), git.run("rev-parse", "--abbrev-ref", "HEAD"));
        } catch (IllegalArgumentException invalid) {
            throw new GradleException(invalid.getMessage(), invalid);
        }
        boolean dirty = !git.run("status", "--porcelain", "--untracked-files=normal").isEmpty();
        if (!releaseTag.isEmpty()) {
            Set<String> reachable = Set.copyOf(git.run("tag", "--merged", head).lines().toList());
            return tagged(git, reachable, head, bootstrap, releaseTag, dirty);
        }

        Parsed base = null;
        long bestDistance = Long.MAX_VALUE;
        // Commit distance comes first. Resolve ties within the same public base by its stage number.
        // This only selects a Git baseline and does not order client builds.
        for (String row : developmentTags(git, head).lines().toList()) {
            String[] fields = row.split(" ");
            Parsed candidate = readTag(fields[0]);
            if (!VersionRules.sameTrack(candidate, bootstrap)) continue;
            // A merged tag is zero commits ahead. Its behind count is exactly tag..HEAD, including merges.
            long distance = fields.length == 1 ? count(git, "refs/tags/" + fields[0], head) : Long.parseLong(fields[2]);
            if (distance < bestDistance || distance == bestDistance && prefer(candidate, base)) {
                base = candidate;
                bestDistance = distance;
            }
        }
        if (base == null) {
            base = bootstrap;
            String root = git.run("rev-list", "--max-parents=0", head);
            if (root.isEmpty() || root.contains("\n")) throw new GradleException("Tag a baseline for this multi-root history");
            bestDistance = count(git, root, head);
        }
        String hash = git.run("rev-parse", "--short=7", head);
        String timestamp = git.run("show", "-s", "--format=%cI", head);
        return VersionRules.developmentVersion(base, task, bestDistance, timestamp, hash, dirty).value();
    }

    private static String developmentTags(Git git, String head) {
        try {
            return git.run("for-each-ref", "--merged=" + head,
                "--format=%(refname:strip=2) %(ahead-behind:" + head + ")", "refs/tags");
        } catch (GradleException error) {
            // Git before 2.41 can only supply the names. Keep other Git failures visible.
            if (!error.getMessage().contains("unknown field name: ahead-behind:")) throw error;
            return git.run("tag", "--merged", head);
        }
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

    static Parsed readTag(String tag) {
        Parsed parsed = VersionRules.parseTag(tag);
        // Reserve existing repository tags without exposing their spelling to the installed client.
        if (parsed == null && tag.length() <= 200)
            parsed = VersionRules.parse(tag.replaceFirst("^v?([0-9.]+)-v?", "$1-"));
        return parsed != null && parsed.tag() != null ? parsed : null;
    }

    private static boolean prefer(Parsed first, Parsed second) {
        int order = VersionRules.parse(first.publicBase()).compareProductVersion(VersionRules.parse(second.publicBase()));
        if (order != 0) return order > 0;
        return first.stageNumber() > second.stageNumber();
    }

    private static String tagged(Git git, Set<String> reachable, String head, Parsed bootstrap, String tag, boolean dirty) {
        Parsed version = VersionRules.parseTag(tag);
        if (!VersionRules.sameTrack(bootstrap, version)) throw new GradleException("Invalid release or stage tag: " + tag);
        if (dirty) throw new GradleException("A tagged build requires a clean worktree");
        if (!reachable.contains(tag)
                || !head.equals(git.run("rev-parse", "refs/tags/" + tag + "^{commit}")))
            throw new GradleException("Tag must exist and point to HEAD: " + tag);
        boolean baseFound = false;
        Set<Integer> inherited = new HashSet<>();
        for (String priorTag : localTags(git.directory).lines().toList()) {
            if (priorTag.equals(tag)) continue;
            Parsed prior = readTag(priorTag);
            if (!VersionRules.sameTrack(version, prior)) continue;
            // Names are reserved repository-wide. Only ancestors can be inherited by this build.
            if (prior.value().equals(version.value())) throw new GradleException("Version already has a tag: " + priorTag);
            if (!reachable.contains(priorTag)) continue;
            if (prior.isTrackedRelease() && prior.value().equals(version.publicBase())) baseFound = true;
            if (version.isStage() && version.publicBase().equals(prior.publicBase())
                    && version.stageNumber() <= prior.stageNumber())
                throw new GradleException("Stage number must advance within its public base: " + priorTag);
            if (version.isTrackedRelease() && prior.isTrackedRelease() && version.sameReleaseBase(prior)
                    && version.compareProductVersion(prior) <= 0)
                throw new GradleException("Release would move backwards within its base version: " + priorTag);
            if (version.isRevision() && prior.isStable() && version.sameReleaseBase(prior))
                inherited.add(prior.revisionNumber());
        }
        if (version.isStage() && !baseFound && !version.publicBase().equals(bootstrap.value()))
            throw new GradleException("A stage requires its reachable public baseline: " + tag);
        if (version.isRevision()) {
            if (!inherited.contains(0))
                throw new GradleException("A revision requires its reachable ordinary stable tag: " + tag);
            // The order check bounds all distinct predecessors to [0, N). Zero is the ordinary release.
            if (inherited.size() != version.revisionNumber())
                throw new GradleException("A revision must inherit every preceding revision starting with +rev1: " + tag);
        }
        return version.value();
    }

    private static long count(Git git, String base, String head) {
        return Long.parseLong(git.run("rev-list", "--count", base + ".." + head));
    }

    private static final class Git {
        private final File directory;
        Git(File directory) { this.directory = directory; }

        String run(String... args) {
            List<String> command = new ArrayList<>();
            command.add("git");
            command.add("--no-optional-locks");
            command.addAll(Arrays.asList(args));
            try {
                ProcessBuilder builder = new ProcessBuilder(command).directory(directory).redirectErrorStream(true);
                builder.environment().put("LC_ALL", "C");
                // These commands inspect a local checkout and do not need injected network settings.
                builder.environment().remove("GIT_CONFIG_COUNT");
                Process process = builder.start();
                String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (process.waitFor() != 0) throw new GradleException("git " + String.join(" ", args) + ": " + result);
                return result;
            } catch (IOException e) {
                throw new GradleException("Cannot read version from Git in " + directory, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GradleException("Interrupted while reading Git version", e);
            }
        }
    }
}
