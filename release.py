"""Local release checks by default. Only --publish VERSION can change remotes."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile

from tools.privacy_check import issues
from tools.release_notes import release_history, release_notes

ROOT = Path(__file__).resolve().parent
BUILD = ROOT / "build"
REPO = "Embrise/GTNH-ClientTweaks"
ORIGIN = "https://github.com/" + REPO
API = "https://" + "api.github.com/repos/" + REPO + "/releases"
SITE = "https://embrise.github.io/GTNH-ClientTweaks/"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def git(*args, data=None, env=None):
    return subprocess.run(["git", *args], cwd=ROOT, check=True, input=data,
                          stdout=subprocess.PIPE, env=env).stdout


def check_build(args):
    log = BUILD / "release-check.log"
    with log.open("wb") as output:
        for cmd in ([sys.executable, "build.py", *args], ["node", "test/preview.js"]):
            if subprocess.call(cmd, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT):
                output.flush()
                print("\n".join(log.read_text(encoding="utf8", errors="replace").splitlines()[-14:]))
                raise ValueError("Check failed. See build/release-check.log")
    print("OK build + preview + release tests", flush=True)


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def unique_json(raw):
    def object_pairs(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, "Duplicate JSON field in release metadata")
            result[key] = value
        return result
    def invalid_number(_):
        raise ValueError("Invalid JSON numeric constant in release metadata")
    return json.loads(raw, object_pairs_hook=object_pairs, parse_constant=invalid_number)


def canonical_json(value):
    # Keep JSON scalar types distinct (Python otherwise equates True, 1 and 1.0).
    return json.dumps(value, sort_keys=True, ensure_ascii=False, allow_nan=False, separators=(",", ":"))


def download(url, limit):
    with urllib.request.urlopen(url, timeout=45) as response:
        raw = response.read(limit + 1)
    require(len(raw) <= limit, "Unexpected response size")
    return raw


def wait_for(read, expected, attempts=12):
    for attempt in range(attempts):
        try:
            if read() == expected:
                return
        except urllib.error.HTTPError as error:
            if error.code not in (404, 502, 503, 504):
                raise
        except (urllib.error.URLError, TimeoutError):
            pass
        if attempt + 1 < attempts:
            time.sleep(10)
    raise ValueError("Public verification timed out. Retry the same command.")


def github():
    raw = git("credential", "fill", data=b"protocol=https\nhost=github.com\n\n")
    auth = dict(line.split(b"=", 1) for line in raw.splitlines() if b"=" in line)[b"password"].decode()

    def request(path, payload=None, method=None):
        headers = {"Authorization": "Bearer " + auth, "Accept": "application/vnd.github+json"}
        if isinstance(payload, bytes):
            url = "https://" + "uploads.github.com/repos/" + REPO + "/releases" + path
            headers["Content-Type"] = "application/java-archive"
        else:
            url = API + path
            if payload is not None:
                payload = json.dumps(payload).encode()
                headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, payload, headers, method=method)
        with urllib.request.urlopen(req, timeout=60) as response:
            return json.load(response)
    return request


def publish_jar(request, item, body, raw, preview):
    tag = "v" + item["version"]
    existing = request("?per_page=100")
    release = next((r for r in existing if r["tag_name"] == tag), None)
    latest = "false" if preview else "true"
    if release is None:
        release = request("", dict(tag_name=tag, name="GTNH-ClientTweaks " + item["version"],
                                   draft=True, prerelease=preview, body=body, make_latest="false"))
    require(release["prerelease"] == preview and (release["body"] or "").splitlines() == body.splitlines(),
            "Existing release differs. Inspect GitHub before continuing.")
    path = "/" + str(release["id"])
    assets = release["assets"]
    if not assets and release["draft"]:
        assets = [request(path + "/assets?name=" + item["fileName"], raw)]
    require(len(assets) == 1 and assets[0]["name"] == item["fileName"]
            and assets[0]["size"] == len(raw) and assets[0]["state"] == "uploaded"
            and assets[0].get("digest") == "sha256:" + digest(raw), "Asset conflict or digest mismatch")
    if release["draft"]:
        release = request(path, dict(draft=False, prerelease=preview, make_latest=latest), "PATCH")
    require(not release["draft"] and release["html_url"] == item["releaseUrl"]
            and release["prerelease"] == preview, "Unexpected GitHub release state")
    wait_for(lambda: download(item["downloadUrl"], len(raw)), raw, 4)
    print("OK public JAR", digest(raw), flush=True)


def check_push_target():
    for mode in ((), ("--push",)):
        urls = git("remote", "get-url", *mode, "--all", "origin").decode().splitlines()
        require(len(urls) == 1 and urls[0] in (ORIGIN, ORIGIN + ".git"), "Unexpected origin URLs")
    for key in ("push.followTags", "remote.origin.mirror"):
        require(git("config", "--type=bool", "--default=false", "--get", key).strip() == b"false",
                "Unsafe effective " + key + "; inspect configuration before publishing")


def push_refs(*refs, atomic=False):
    check_push_target()
    # Explicit refspecs and flags; never include non-release history tags.
    git("push", "--no-follow-tags", "--no-mirror", *(("--atomic",) if atomic else ()), "origin", *refs)


def push_pages(parent, files):
    # Stage only the two generated files, without touching the source checkout.
    with tempfile.TemporaryDirectory(dir=BUILD) as temp:
        index = dict(os.environ, GIT_INDEX_FILE=str(Path(temp) / "index"))
        git("read-tree", parent, env=index)
        for name, raw in files.items():
            blob = git("hash-object", "-w", "--stdin", data=raw).decode().strip()
            git("update-index", "--add", "--cacheinfo", "100644", blob, name, env=index)
        tree = git("write-tree", env=index).decode().strip()
    commit = git("commit-tree", tree, "-p", parent, "-m",
                 "chore(pages): 同步 " + version_of_source() + " 更新清单与预览").decode().strip()
    push_refs(commit + ":refs/heads/gh-pages")


def version_of_source():
    return json.loads((ROOT / "mcmod.info").read_bytes())[0]["version"]


def verify_files(version, before, manifest, raw, preview):
    item = manifest["prerelease"] if preview else manifest
    jar = "GTNH-ClientTweaks-" + version + ".jar"
    require(item["track"] == version.split("-")[0]
            and type(manifest["schemaVersion"]) is int and manifest["schemaVersion"] == 1
            and type(item["schemaVersion"]) is int and item["schemaVersion"] == 1
            and 0 < len(raw) <= 20 * 1024 * 1024
            and item["version"] == version and item["fileName"] == jar
            and item["sha256"] == digest(raw) and type(item["size"]) is int and item["size"] == len(raw)
            and item["releaseUrl"] == ORIGIN + "/releases/tag/v" + version
            and item["downloadUrl"] == ORIGIN + "/releases/download/v" + version + "/" + jar
            and item["summary"].strip(), "Invalid release metadata")
    if preview:
        require(canonical_json(manifest) == canonical_json(dict(before, prerelease=item)), "Stable metadata changed")
    else:
        require("prerelease" not in manifest, "Stable manifest includes a preview")
    return item


def ordinary_file(path):
    path = Path(os.path.abspath(path))
    # Approval files must not redirect to another directory or be build output aliases.
    require(path.resolve(strict=True) == path and path.is_file(), "Invalid approved file location")
    for part in (path, *path.parents):
        info = part.lstat()
        require(not stat.S_ISLNK(info.st_mode)
                and not (getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
                "Approved file path traverses a link or reparse point")
    return path


def jar_entries(raw, mcmod, version):
    require(0 < len(raw) <= 20 * 1024 * 1024, "Invalid approved/rebuilt JAR size")
    entries = {}
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as archive:
            for info in archive.infolist():
                name = info.filename
                key = name.rstrip("/")
                require(name == info.orig_filename and name and not name.startswith("/")
                        and "\\" not in name and ":" not in name
                        and not any(ord(c) < 32 for c in name)
                        and all(part not in ("", ".", "..") for part in key.split("/"))
                        and not name.endswith("//") and key not in entries,
                        "Duplicate or unsafe JAR entry")
                require(info.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED)
                        and not (info.flag_bits & 1), "Unsupported compression or encrypted JAR entry")
                sha = hashlib.sha256()
                size = 0
                with archive.open(info) as source:
                    while block := source.read(1024 * 1024):
                        sha.update(block)
                        size += len(block)
                require(size == info.file_size and (not info.is_dir() or size == 0), "Invalid JAR entry size")
                entries[key] = (name, size, sha.hexdigest())
            require("mcmod.info" in entries and entries["mcmod.info"][1] == len(mcmod)
                    and entries["mcmod.info"][2] == digest(mcmod)
                    and json.loads(mcmod)[0]["version"] == version, "JAR metadata differs from reviewed source")
    except (zipfile.BadZipFile, RuntimeError, NotImplementedError, OSError) as error:
        raise ValueError("Invalid JAR entries or CRC") from error
    return entries


def effective_manifest(manifest, preview):
    result = dict(manifest)
    item = dict(result["prerelease"]) if preview else result
    if preview:
        result["prerelease"] = item
    # These are independently verified against each actual JAR by verify_files.
    del item["sha256"], item["size"]
    return canonical_json(result)


def load_reviewed(path, sha, version, track, preview, head, tree):
    require(path and isinstance(sha, str) and re.fullmatch(r"[0-9a-fA-F]{64}", sha),
            "Publishing requires --approved and --approved-sha256 from the reviewed snapshot")
    metadata = ordinary_file(path)
    raw = metadata.read_bytes()
    require(digest(raw) == sha.lower(), "Approved metadata SHA differs; obtain a new review")
    review = unique_json(raw)
    require(isinstance(review, dict) and isinstance(review.get("files"), dict), "Invalid approval metadata")
    require((review["sourceCommit"], review["sourceTree"], review["version"]) == (head, tree, version),
            "Approved source commit/tree or version differs")
    stem = "GTNH-ClientTweaks-" + version
    note = "releases/" + version + ".md" if preview else "CHANGELOG.md"
    sources = {"mcmod.info", note} | (set() if preview else {"README.md"})
    manifest_name = "pages/update/" + track + "/v1.json"
    jar_name, body_name, index_name = stem + ".jar", stem + "-release.md", "pages/index.html"
    copies = {}
    for name in sorted(sources | {jar_name, body_name, manifest_name, index_name}):
        approved = ordinary_file(metadata.parent / name)
        output = (ROOT if name in sources else BUILD) / name
        require(approved != output.resolve() and not (output.exists() and approved.samefile(output)),
                "Approved snapshot must be independent of source and build output")
        data = approved.read_bytes()
        record = review["files"][name]
        require(isinstance(record, dict) and type(record.get("size")) is int and record["size"] == len(data)
                and isinstance(record.get("sha256"), str) and record["sha256"].lower() == digest(data),
                "Approved file differs: " + name)
        if name in sources:
            require(data == output.read_bytes(), "Approved source differs: " + name)
        copies[name] = data
    candidate = copies[jar_name]
    require(type(review.get("artifactBytes")) is int and review["artifactBytes"] == len(candidate)
            and isinstance(review.get("artifactSha256"), str) and review["artifactSha256"].lower() == digest(candidate),
            "Approved JAR SHA or size differs")
    manifest = unique_json(copies[manifest_name])
    item = verify_files(version, manifest, manifest, candidate, preview)
    require((item["summary"], copies[body_name].decode("utf8")) ==
            release_notes(copies[note].decode("utf8"), None if preview else version)
            and item.get("history") == release_history(ROOT, version), "Approved release notes differ from source")
    return (jar_entries(candidate, copies["mcmod.info"], version), effective_manifest(manifest, preview),
            copies[body_name], copies[index_name])


def publish(version, approved=None, approved_sha256=None):
    match = re.fullmatch(r"(\d+\.\d+(?:\.\d+)?)-(\d+\.\d+\.\d+)(-(?:beta|rc)[1-9]\d*)?", version)
    require(match and version == version_of_source(), "Expected exact non-dev mcmod.info version")
    track, base, suffix = match.groups()
    preview = bool(suffix)
    tag = "v" + version
    require(git("branch", "--show-current").decode().strip() == track, "Wrong source branch")
    check_push_target()
    notes = "releases/" + version + ".md"
    allowed = {"mcmod.info", notes} if preview else {"mcmod.info", "CHANGELOG.md", "README.md"}

    def workspace():
        return (git("rev-parse", "HEAD"), git("status", "--porcelain", "-uall"),
                {f: digest((ROOT / f).read_bytes()) for f in allowed if (ROOT / f).is_file()})

    initial = workspace()
    require(not initial[1], "Commit and review the release preparation before publishing")
    head = initial[0].decode().strip()
    tree = git("rev-parse", "HEAD^{tree}").decode().strip()
    reviewed = load_reviewed(approved, approved_sha256, version, track, preview, head, tree)
    BUILD.mkdir(exist_ok=True)
    if not preview:
        require("当前正式版 **" + version + "**" in (ROOT / "README.md").read_text(encoding="utf8"),
                "Update README.md stable version")
    git("fetch", "--quiet", "origin", "--tags")
    git("merge-base", "--is-ancestor", "origin/" + track, head)
    parent = git("rev-parse", "origin/gh-pages").decode().strip()
    path = "update/" + track + "/v1.json"
    before = unique_json(git("show", parent + ":" + path))
    require(before["track"] == track and type(before["schemaVersion"]) is int
            and before["schemaVersion"] == 1, "Wrong baseline")
    stem = "GTNH-ClientTweaks-" + version
    files = [BUILD / (stem + ".jar"), BUILD / (stem + "-release.md"),
             BUILD / "pages" / path, BUILD / "pages/index.html"]
    marker = BUILD / (stem + "-verified.json")

    def fingerprint():
        return [git("rev-parse", "HEAD").decode().strip(), *[digest(p.read_bytes()) for p in files]]

    tagged = bool(git("tag", "--list", tag))
    if tagged:
        require(git("rev-parse", "refs/tags/" + tag + "^{commit}").decode().strip() == head
                and marker.exists() and json.loads(marker.read_bytes())[1:] == fingerprint(),
                "Tag exists without matching verified build. Inspect manually.")
    else:
        require(canonical_json(unique_json(download(SITE + path + "?check=" + str(time.time_ns()), 2097152)))
                == canonical_json(before), "Wait for Pages to match origin/gh-pages")
        options = []
        if preview:
            baseline = BUILD / "published-v1.json"
            baseline.write_bytes(json.dumps(before).encode())
            options = ["--stable-manifest", str(baseline), "--notes", notes]
        else:
            require(tuple(map(int, base.split("."))) > tuple(map(int, before["version"].split("-")[1].split("."))),
                    "Stable release must advance")
        check_build(options)

    jar, body_file, update, index = files
    raw, body_raw, update_raw, index_raw = (p.read_bytes() for p in files)
    manifest = unique_json(update_raw)
    body = body_raw.decode("utf8")
    item = verify_files(version, before, manifest, raw, preview)
    require(len(update_raw) <= 2097152, "Manifest exceeds client download limit")
    require(item.get("history") == release_history(ROOT, version), "Release history differs from source")
    source = (ROOT / (notes if preview else "CHANGELOG.md")).read_text(encoding="utf8")
    require((item["summary"], body) == release_notes(source, None if preview else version),
            "Release notes differ from source")
    actual = (jar_entries(raw, (ROOT / "mcmod.info").read_bytes(), version),
              effective_manifest(manifest, preview), body_raw, index_raw)
    require(actual == reviewed, "Rebuilt JAR contents, release notes or Pages differ from approved snapshot; re-review")
    require(load_reviewed(approved, approved_sha256, version, track, preview, head, tree) == reviewed,
            "Approved snapshot changed during build")
    pages = {path: update_raw, "index.html": index_raw}
    for name, content in pages.items():
        require(not any(issues(content.decode("utf8"))), "Privacy check failed: " + name)
    require(workspace() == initial, "Workspace changed during build")
    verified = [head, *[digest(data) for data in (raw, body_raw, update_raw, index_raw)]]
    require(fingerprint() == verified, "Build output changed during validation")
    check_push_target()
    if not tagged:
        marker.write_bytes(json.dumps([parent, *verified]).encode())
        git("tag", tag, head)
    else:
        require(json.loads(marker.read_bytes())[1:] == verified, "Verified build marker changed")
    published = canonical_json(before) == canonical_json(manifest)
    if tagged and not published:
        require(json.loads(marker.read_bytes())[0] == parent, "Pages baseline changed since staging")
    tag_object = git("rev-parse", "refs/tags/" + tag).decode().strip()
    require(git("rev-parse", tag_object + "^{commit}").decode().strip() == head, "Tag differs from approved commit")
    require(workspace() == initial and git("branch", "--show-current").decode().strip() == track,
            "Source changed before push")
    request = github()
    # Push immutable reviewed objects, never re-resolve moving local refs in the push command.
    push_refs(f"{head}:refs/heads/{track}", f"{tag_object}:refs/tags/{tag}", atomic=True)
    print("OK source + tag", tag, flush=True)
    publish_jar(request, item, body, raw, preview)
    if not published:
        push_pages(parent, pages)
    print("Checking Pages...", flush=True)
    wait_for(lambda: canonical_json(unique_json(download(SITE + path + "?check=" + str(time.time_ns()), 2097152))),
             canonical_json(manifest))
    require(request("/latest")["tag_name"] == "v" + manifest["version"], "Check GitHub Latest")
    print("OK Pages", manifest["version"], manifest.get("prerelease", {}).get("version", ""))
    print(item["releaseUrl"])


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--publish", metavar="VERSION", help="publish exact version from mcmod.info")
    parser.add_argument("--approved", type=Path, help="Independent reviewed candidate metadata.json")
    parser.add_argument("--approved-sha256", help="Metadata SHA256 from the maintainer's approval")
    args = parser.parse_args()
    if args.publish:
        if not args.approved or not args.approved_sha256:
            parser.error("--publish requires --approved and --approved-sha256")
        publish(args.publish, args.approved, args.approved_sha256)
    else:
        if args.approved or args.approved_sha256:
            parser.error("Approval options require --publish")
        BUILD.mkdir(exist_ok=True)
        check_build([])
        print("Local checks only:", version_of_source())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        sys.exit("Stopped: " + str(error))
