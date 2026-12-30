package gtnhclienttweaks.gradle;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
        boolean dirty = !git.run("status", "--porcelain", "--untracked-files=normal").isEmpty();
        String tags = git.run("tag", "--merged", head);
        if (!releaseTag.isEmpty()) return tagged(git, tags, head, bootstrap, releaseTag, dirty);

        Parsed base = null;
        long bestDistance = Long.MAX_VALUE;
        // Commit distance comes first. Resolve ties within the same public base by its stage number.
        // This only selects a Git baseline and does not order client builds.
        for (String tag : tags.split("\n")) {
            Parsed candidate = readTag(tag);
            if (!VersionRules.sameTrack(candidate, bootstrap)) continue;
            long distance = count(git, "refs/tags/" + tag, head);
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
        String branch = git.run("rev-parse", "--abbrev-ref", "HEAD");
        String hash = git.run("rev-parse", "--short=7", head);
        String timestamp = git.run("show", "-s", "--format=%cI", head);
        return VersionRules.developmentVersion(base, VersionRules.taskForBranch(base.track(), branch),
            bestDistance, timestamp, hash, dirty).value();
    }

    private static Parsed readTag(String tag) {
        Parsed parsed = VersionRules.parseTag(tag);
        if (parsed == null) parsed = VersionRules.parseHistorical(tag);
        return parsed != null && parsed.tag() != null ? parsed : null;
    }

    private static boolean prefer(Parsed first, Parsed second) {
        int order = VersionRules.parse(first.publicBase()).compareProductVersion(VersionRules.parse(second.publicBase()));
        if (order != 0) return order > 0;
        return first.stageNumber() > second.stageNumber();
    }

    private static String tagged(Git git, String tags, String head, Parsed bootstrap, String tag, boolean dirty) {
        Parsed version = VersionRules.parseTag(tag);
        if (!VersionRules.sameTrack(bootstrap, version)) throw new GradleException("Invalid release or stage tag: " + tag);
        if (dirty) throw new GradleException("A tagged build requires a clean worktree");
        if (!Arrays.asList(tags.split("\n")).contains(tag)
                || !head.equals(git.run("rev-parse", "refs/tags/" + tag + "^{commit}")))
            throw new GradleException("Tag must exist and point to HEAD: " + tag);
        boolean baseFound = false;
        for (String priorTag : tags.split("\n")) {
            if (priorTag.equals(tag)) continue;
            Parsed prior = readTag(priorTag);
            if (!VersionRules.sameTrack(version, prior)) continue;
            if (prior.isTrackedRelease() && prior.value().equals(version.publicBase())) baseFound = true;
            if (prior.value().equals(version.value())) throw new GradleException("Version already has a tag: " + priorTag);
            if (version.isStage() && version.publicBase().equals(prior.publicBase())
                    && version.stageNumber() <= prior.stageNumber())
                throw new GradleException("Stage number must advance within its public base: " + priorTag);
            if (version.isTrackedRelease() && prior.isTrackedRelease() && version.sameReleaseBase(prior)
                    && version.compareProductVersion(prior) <= 0)
                throw new GradleException("Release would move backwards within its base version: " + priorTag);
        }
        if (version.isStage() && !baseFound && !version.publicBase().equals(bootstrap.value()))
            throw new GradleException("A stage requires its reachable public baseline: " + tag);
        if (version.isRevision()) {
            String stable = version.value().substring(0, version.value().lastIndexOf('+'));
            boolean releasedBase = Arrays.stream(tags.split("\n")).map(GitVersion::readTag)
                .anyMatch(prior -> prior != null && prior.isStable() && stable.equals(prior.value()));
            if (!releasedBase) throw new GradleException("A revision requires its reachable ordinary stable tag: " + tag);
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
