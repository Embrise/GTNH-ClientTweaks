package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.jar.JarFile;
import org.gradle.api.GradleException;

/** Mainline fixes the JAR and template. Only the author's text comes from the later tag. */
public final class Snapshot {
    private final File root;
    private final GitVersion.Git git;
    private final String range;

    public Snapshot(File root, String range) {
        this.root = root;
        this.git = new GitVersion.Git(root);
        this.range = range;
    }

    static String notes(String text) {
        String value = text.replaceFirst("^\\uFEFF", "").strip();
        if (value.isEmpty() || value.indexOf('\0') >= 0)
            throw new GradleException("Write snapshot notes in temp/snapshot.md.");
        Privacy.check(value, "snapshot notes");
        return value;
    }

    String render(Parsed tag, Parsed base, String head, String text) throws IOException {
        if (!tag.isSnapshot() || !head.startsWith(tag.commit()) || !VersionRules.sameTrack(tag, base)
                || !base.isTrackedRelease()) throw new GradleException("Snapshot commit or base does not match.");
        String built = tag.buildInfo().replaceFirst("(\\d+)-0?(\\d+)-0?(\\d+) (\\d+:\\d+) \\((.*)\\)", "$1 年 $2 月 $3 日 $4（$5）");
        String template = Files.readString(root.toPath().resolve("releases/snapshot.md")).strip();
        if (!template.contains("{notes}") || !template.contains("{snapshot}"))
            throw new GradleException("Expected {notes} and {snapshot} in releases/snapshot.md");
        return template.replace("{track}", tag.track()).replace("{range}", range)
            .replace("{snapshot}", tag.displayVersion()).replace("{version}", base.displayVersion()).replace("{built}", built)
            .replace("{short}", tag.commit()).replace("{head}", head).replace("{notes}", text);
    }

    private String annotation(Parsed tag, String head, String oid) {
        return GitHubRelease.annotation(tag, head, git.run("cat-file", "tag", oid));
    }

    public void stage(Parsed tag, File jar, File destination, String head, String oid) throws IOException {
        try (JarFile archive = new JarFile(jar)) {
            String base = archive.getManifest().getMainAttributes().getValue(VersionRules.UPDATE_BASE_ATTRIBUTE);
            String body = render(tag, VersionRules.parse(base), head, oid.isEmpty() ? "{notes}" : annotation(tag, head, oid));
            Files.writeString(destination.toPath().resolve("notes.md"), body + "\n");
        }
    }

    static Parsed candidate(List<Object> artifacts, String track, String head) {
        Parsed found = null;
        for (Object row : artifacts) {
            var artifact = MiniJson.asObject(row);
            Parsed version = VersionRules.parse((String) artifact.get("name"), track);
            if (version == null || !Boolean.FALSE.equals(artifact.get("expired"))) continue;
            if (version.isTrackedRelease())
                throw new GradleException("Mainline built " + version.tag() + " instead of a snapshot. Check the release notes.");
            if (!version.isSnapshot() || !version.value().startsWith("snapshot-")) continue;
            var source = MiniJson.asObject(artifact.get("workflow_run"));
            if (found != null || !track.equals(version.track()) || !head.startsWith(version.commit())
                    || source == null || !head.equals(source.get("head_sha")) || !track.equals(source.get("head_branch")))
                throw new GradleException("Ambiguous or mismatched mainline snapshot artifact.");
            found = version;
        }
        if (found == null) throw new GradleException("No tested snapshot artifact. Rerun the mainline build before publishing.");
        return found;
    }

    static String remote(List<String> refs, String track, String head) {
        if (!refs.contains(head + "\trefs/heads/" + track))
            throw new GradleException("HEAD must match the remote " + track + " tip.");
        String prefix = head + "\trefs/tags/" + track + "/snapshot-";
        return refs.stream().filter(r -> r.startsWith(prefix))
            .map(r -> r.substring(r.indexOf("refs/tags/") + 10))
            .map(t -> t.endsWith("^{}") ? t.substring(0, t.length() - 3) : t)
            .filter(t -> VersionRules.parseTag(t, head) != null)
            .max(String::compareTo).orElse(null);
    }

    private void clean(String track, GitVersion.Checkout checkout) {
        if (!checkout.branch().equals(track) || checkout.dirty())
            throw new GradleException("Use a clean " + track + " worktree.");
        String origin = git.run("remote", "get-url", "--push", "--all", "origin").replaceFirst("\\.git$", "");
        if (!GitHub.PUSH_URLS.contains(origin))
            throw new GradleException("Expected one origin push URL for " + GitHub.REPOSITORY);
    }

    String pending(Parsed tag, String head, String text) {
        String refs = git.run("for-each-ref", "--format=%(refname:strip=2) %(objectname) %(*objectname)",
            "refs/tags/" + tag.track() + "/snapshot-*");
        String oid = "";
        for (String row : refs.lines().toList()) {
            String[] ref = row.split(" ");
            if (ref[0].equals(tag.tag())) oid = ref[1];
            else if (head.equals(ref[1]) || ref.length == 3 && head.equals(ref[2]))
                throw new GradleException("Review the existing snapshot tag: " + ref[0]);
        }
        if (!oid.isEmpty() && !annotation(tag, head, oid).equals(text))
            throw new GradleException("Review the existing local tag and temp/snapshot.md before retrying.");
        return oid;
    }

    public void run(Parsed dev, GitVersion.Checkout checkout, boolean publish, boolean offline) throws IOException, InterruptedException {
        if (!dev.isDev() || (publish && offline)) throw new GradleException("Run without -PreleaseTag. Only preview supports --offline.");
        String track = dev.track(), head = checkout.head(), oid = "";
        Parsed tag;
        String text = notes(Files.readString(root.toPath().resolve("temp/snapshot.md")));
        if (offline) {
            tag = VersionRules.snapshotVersion(track, dev.commit(), Instant.now().toString());
        } else {
            clean(track, checkout);
            long run = GitHub.workflow(head, track, "build-and-test", publish);
            var refs = GitHub.refs(root, "refs/heads/" + track, "refs/tags/" + track + "/snapshot-*");
            String existing = remote(refs, track, head);
            if (existing != null) {
                System.out.println("Snapshot already pushed. No new tag: " + existing);
                GitHub.workflow(head, existing, "release-tags", publish);
                System.out.println(GitHub.WEB + "/releases/tag/" + existing);
                return;
            }
            var artifacts = GitHub.read("/actions/runs/" + run + "/artifacts");
            tag = candidate(MiniJson.asArray(artifacts.get("artifacts")), track, head);
            if (refs.stream().anyMatch(r -> r.endsWith("\trefs/tags/" + tag.tag())))
                throw new GradleException("Remote tag already exists: " + tag.tag());
            oid = pending(tag, head, text);
        }
        System.out.println(tag.tag() + "\n" + head + "\n" + render(tag, VersionRules.parse(dev.publicBase()), head, text));
        if (!publish) return;
        // CI may have taken minutes. Recheck the working copy and push destination before writing.
        if (!checkout.equals(git.checkout())) throw new GradleException("Checkout changed while waiting for CI.");
        clean(track, checkout);
        String ref = "refs/tags/" + tag.tag();
        if (oid.isEmpty()) {
            git.runWithInput(text + "\n", "tag", "--no-sign", "-a", "--cleanup=verbatim", "-F", "-", tag.tag(), head);
            oid = git.run("rev-parse", ref);
            if (!annotation(tag, head, oid).equals(text)) throw new GradleException("Snapshot notes changed.");
        }
        git.run("push", "--no-follow-tags", "origin", oid + ":" + ref);
        GitHub.workflow(head, tag.tag(), "release-tags", true);
        System.out.println(GitHub.WEB + "/releases/tag/" + tag.tag());
    }
}
