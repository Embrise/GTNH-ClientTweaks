package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CI consumes the tested files. Only the draft job can write to GitHub. */
public final class GitHubRelease {
    private static final String RELEASES = "repos/" + GitHub.REPOSITORY + "/releases";

    private static String gh(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("gh"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) throw new IOException("GitHub CLI failed: " + args[0]);
        return output;
    }

    private static Map<String, Object> json(String text) {
        return MiniJson.asObject(MiniJson.parseMetadata(text));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private static void checkRefs(Parsed tag, String head, String oid) throws Exception {
        String ref = "refs/tags/" + tag.tag();
        var refs = GitHub.refs(null, ref, ref + "^{}", "refs/heads/" + tag.track());
        require(refs.contains(oid + "\t" + ref), "Release tag changed");
        if (tag.isSnapshot()) {
            require(refs.contains(head + "\t" + ref + "^{}") && refs.contains(head + "\trefs/heads/" + tag.track()),
                "Snapshot no longer points at the mainline tip");
        }
    }

    // Only an empty, matching draft may resume an interrupted upload.
    static Map<String, Object> attachment(Map<String, Object> release, Parsed tag, String notes, Map<String, Object> entry) {
        boolean draft = Boolean.TRUE.equals(release.get("draft"));
        require(tag.tag().equals(release.get("tag_name")) && Boolean.valueOf(!tag.isStable()).equals(release.get("prerelease")),
            "Wrong release tag or channel");
        if (notes != null) {
            require(draft || tag.isSnapshot(), "Regular release already published");
            require(tag.releaseTitle().equals(release.get("name"))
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

    private static void publish(Parsed tag, String head) throws Exception {
        var receipt = json(Files.readString(Path.of("release.json")));
        var entry = MiniJson.asObject(receipt.get("entry"));
        String oid = (String) receipt.get("tagObject");
        String notes = Files.readString(Path.of("notes.md")).strip();
        String jar = tag.jarFileName();
        require(tag.tag().equals(receipt.get("tag")) && tag.releaseChannel().equals(receipt.get("channel"))
            && jar.equals(entry.get("fileName")) && !notes.isEmpty(), "Wrong release artifact");
        if (tag.isSnapshot()) GitHub.workflow(head, tag.track(), "build-and-test", false);
        // Include drafts and reject ambiguous retries. A fresh draft can then be read directly by tag.
        String id = gh("api", RELEASES + "?per_page=100", "--paginate", "--jq",
            ".[] | select(.tag_name == \"" + tag.tag() + "\") | .id");
        checkRefs(tag, head, oid);
        if (id.isEmpty()) {
            gh("release", "create", tag.tag(), "--repo", GitHub.REPOSITORY, "--verify-tag", "--draft",
                "--title", tag.releaseTitle(), "--notes-file", "notes.md", "--prerelease=" + !tag.isStable(),
                "--target", head, jar);
            id = gh("release", "view", tag.tag(), "--repo", GitHub.REPOSITORY, "--json", "databaseId", "--jq", ".databaseId");
        }
        require(id.matches("[0-9]+"), "Missing or ambiguous release for " + tag.tag());
        String path = RELEASES + "/" + id;
        var release = json(gh("api", path));
        var asset = attachment(release, tag, notes, entry);
        if (asset == null) {
            gh("release", "upload", tag.tag(), "--repo", GitHub.REPOSITORY, jar);
            release = json(gh("api", path));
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
            gh("api", path, "--method", "PATCH", "-F", "draft=false", "-F", "prerelease=true", "-f", "make_latest=false");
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
        Parsed tag = VersionRules.parseTag((String) draft.get("tag"));
        require(draft.get("releaseId").equals(release.get("id")), "Release changed");
        var entry = MiniJson.asObject(draft.get("entry"));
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
        Parsed tag = VersionRules.parseTag(System.getenv("GITHUB_REF_NAME"));
        require(args.length == 2 && args[0].equals("draft") && GitHub.REPOSITORY.equals(System.getenv("GITHUB_REPOSITORY"))
            && tag != null && tag.isPublicBuild(), "Unexpected release request");
        publish(tag, args[1]);
    }
}
