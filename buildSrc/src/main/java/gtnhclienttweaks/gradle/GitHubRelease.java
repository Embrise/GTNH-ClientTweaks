package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** CI consumes the tested files. Only the draft job can write to GitHub. */
public final class GitHubRelease {
    private static final String RELEASES = "repos/" + GitHub.REPOSITORY + "/releases";

    private static String run(String... args) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) throw new IOException("Command failed: " + args[0] + " " + args[1]);
        return output;
    }

    private static Map<String, Object> json(String text) {
        return MiniJson.asObject(MiniJson.parseMetadata(text));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private static void checkRefs(Parsed tag, String head, String oid) throws Exception {
        if (tag.isTrackedRelease()) {
            // This job has no private tags. Check the exact pushed ref and all public spellings in one read.
            ReleaseCheck.verify(tag.tag(), "", oid);
            return;
        }
        String ref = "refs/tags/" + tag.tag();
        var refs = GitHub.refs(null, ref, ref + "^{}", "refs/heads/" + tag.track());
        require(refs.contains(oid + "\t" + ref), "Release tag changed");
        require(refs.contains(head + "\t" + ref + "^{}") && refs.contains(head + "\trefs/heads/" + tag.track()),
            "Snapshot no longer points at the mainline tip");
    }

    // Only an empty, matching draft may resume an interrupted upload.
    static Map<String, Object> attachment(Map<String, Object> release, Parsed tag, String notes, Map<String, Object> entry) {
        boolean draft = Boolean.TRUE.equals(release.get("draft"));
        require(tag.tag().equals(release.get("tag_name")) && Boolean.valueOf(!tag.isStable()).equals(release.get("prerelease")),
            "Wrong release tag or channel");
        if (notes != null) {
            require(draft || tag.isSnapshot(), "Regular release already published");
            require(tag.tag().equals(release.get("name"))
                && notes.equals(((String) release.get("body")).replace("\r\n", "\n").strip()), "Conflicting release text");
        } else require(Boolean.FALSE.equals(release.get("draft")), "Release is not public");
        var files = MiniJson.asArray(release.get("assets"));
        if (draft && files.isEmpty()) return null;
        require(files.size() == 1, "Expected one release JAR");
        var jar = MiniJson.asObject(files.get(0));
        require(tag.jarFileName().equals(jar.get("name")) && tag.jarFileName().equals(entry.get("fileName"))
            && "uploaded".equals(jar.get("state")) && jar.get("id") instanceof Number
            && entry.get("size").equals(jar.get("size")) && ("sha256:" + entry.get("sha256")).equals(jar.get("digest")),
            "Release JAR differs from the tested file");
        return jar;
    }

    static String annotation(Parsed tag, String head, String object) {
        String[] parts = object.split("\n\n", 2);
        require(parts.length == 2 && parts[0].startsWith("object " + head + "\ntype commit\ntag " + tag.tag() + "\n")
            && !parts[1].isBlank() && !parts[1].contains("\0"), "Unexpected snapshot tag, commit or notes");
        Privacy.check(parts[1], "snapshot notes");
        return parts[1].strip();
    }

    static void checkJar(Parsed tag, Map<String, Object> entry, Path jar) throws IOException {
        long size = Files.size(jar);
        require(tag.jarFileName().equals(entry.get("fileName")) && size > 0 && size <= VersionRules.MAX_DOWNLOAD_BYTES
            && size == ((Number) entry.get("size")).longValue()
            && Sha256.computeSha256(jar).equals(entry.get("sha256")), "JAR differs from the tested file");
    }

    static String prepareFiles(Parsed tag, String head, String oid, Map<String, Object> receipt, Path directory) throws Exception {
        require(head.equals(receipt.get("head")) && tag.tag().equals(receipt.get("tag"))
            && tag.value().equals(receipt.get("version")) && tag.releaseChannel().equals(receipt.get("channel")),
            "Wrong release artifact");
        var entry = MiniJson.asObject(receipt.get("entry"));
        checkJar(tag, entry, directory.resolve(tag.jarFileName()));
        Path file = directory.resolve("notes.md");
        String notes = Files.readString(file).strip();
        require(!notes.isEmpty(), "Missing release notes");
        if (tag.isSnapshot()) {
            require(head.startsWith(tag.commit()) && notes.contains("{notes}"),
                "Snapshot candidate does not match this commit or template");
            notes = notes.replace("{notes}", annotation(tag, head, run("git", "cat-file", "tag", oid)));
            Files.writeString(file, notes + "\n");
        } else {
            require(tag.value().equals(entry.get("version")) && notes.equals(entry.get("summary")),
                "Version or release notes differ from the tested update entry");
        }
        return notes;
    }

    private static void publish(String name) throws Exception {
        String ref = "refs/tags/" + name;
        String[] checkout = run("git", "rev-parse", "HEAD", ref, ref + "^{commit}", "--short=7", "HEAD").split("\\R");
        String head = checkout[0], oid = checkout[1];
        require(head.equals(checkout[2]), "Tag must point to the checked-out commit");
        Parsed tag = VersionRules.parseTag(name, checkout[3]);
        require(tag != null && tag.isPublicBuild(), "Unexpected release tag");
        long build = GitHub.workflow(head, tag.track(), "build-and-test", false);
        run("gh", "run", "download", Long.toString(build), "--repo", GitHub.REPOSITORY, "--name", tag.value());
        var receipt = json(Files.readString(Path.of("release.json")));
        String notes = prepareFiles(tag, head, oid, receipt, Path.of("."));
        var entry = MiniJson.asObject(receipt.get("entry"));
        String jar = tag.jarFileName();
        // Include drafts and reject ambiguous retries. A fresh draft can then be read directly by tag.
        String id = run("gh", "api", RELEASES + "?per_page=100", "--paginate", "--jq",
            ".[] | select(.tag_name == \"" + tag.tag() + "\") | .id");
        checkRefs(tag, head, oid);
        if (id.isEmpty()) {
            run("gh", "release", "create", tag.tag(), "--repo", GitHub.REPOSITORY, "--verify-tag", "--draft",
                "--title", tag.tag(), "--notes-file", "notes.md", "--prerelease=" + !tag.isStable(),
                "--target", head, jar);
            id = run("gh", "release", "view", tag.tag(), "--repo", GitHub.REPOSITORY, "--json", "databaseId", "--jq", ".databaseId");
        }
        require(id.matches("[0-9]+"), "Missing or ambiguous release for " + tag.tag());
        String path = RELEASES + "/" + id;
        var release = json(run("gh", "api", path));
        var asset = attachment(release, tag, notes, entry);
        if (asset == null) {
            run("gh", "release", "upload", tag.tag(), "--repo", GitHub.REPOSITORY, jar);
            release = json(run("gh", "api", path));
            asset = attachment(release, tag, notes, entry);
            require(asset != null, "Missing JAR after upload");
        }
        var draft = Map.of("releaseId", release.get("id"), "tag", tag.tag(), "entry", entry, "assetId", asset.get("id"));
        if (!tag.isSnapshot()) {
            Files.writeString(Path.of("draft.json"), MiniJson.toJson(draft, false));
            return;
        }
        if (Boolean.TRUE.equals(release.get("draft"))) {
            checkRefs(tag, head, oid);
            run("gh", "api", path, "--method", "PATCH", "-F", "draft=false", "-F", "prerelease=true", "-f", "make_latest=false");
        }
        verify(draft);
    }

    private static void verify(Map<String, Object> draft) throws Exception {
        var release = GitHub.read("/releases/" + draft.get("releaseId"));
        var entry = verify(draft, release, GitHub::download);
        if (entry.containsKey("version"))
            Files.writeString(Path.of("verified-update-entry.json"), MiniJson.toJson(entry, true));
        System.out.println("Verified " + release.get("html_url"));
    }

    interface Download {
        byte[] read(String url, int limit) throws IOException, InterruptedException;
    }

    static Map<String, Object> verify(Map<String, Object> draft, Map<String, Object> release, Download download)
            throws IOException, InterruptedException {
        var entry = MiniJson.asObject(draft.get("entry"));
        Parsed jar = VersionRules.parseInstalledJarName((String) entry.get("fileName"));
        Parsed tag = jar == null ? null : VersionRules.parseTag((String) draft.get("tag"), jar.commit());
        require(tag != null && tag.value().equals(jar.value())
            && draft.get("releaseId").equals(release.get("id")), "Release changed");
        var asset = attachment(release, tag, null, entry);
        require(asset.get("id").equals(draft.get("assetId")), "Attachment changed");
        String url = (String) asset.get("browser_download_url");
        int size = ((Number) entry.get("size")).intValue();
        require(size > 0 && size <= VersionRules.MAX_DOWNLOAD_BYTES, "Unexpected JAR size");
        byte[] bytes = download.read(url, size);
        require(bytes.length == size && Sha256.toHex(Sha256.sha256Digest().digest(bytes)).equals(entry.get("sha256")),
            "Public download differs from " + tag.jarFileName());
        var verified = new LinkedHashMap<>(entry);
        verified.put("releaseUrl", release.get("html_url"));
        verified.put("downloadUrl", url);
        return verified;
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("verify")) {
            verify(json(Files.readString(Path.of("draft.json"))));
            return;
        }
        require(args.length == 1 && args[0].equals("draft") && GitHub.REPOSITORY.equals(System.getenv("GITHUB_REPOSITORY"))
            && "tag".equals(System.getenv("GITHUB_REF_TYPE")), "Unexpected release request");
        publish(System.getenv("GITHUB_REF_NAME"));
    }
}
