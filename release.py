"""Local release checks by default. Only --publish VERSION can change remotes."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile

from privacy_check import issues
from release_notes import release_history, release_notes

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
        for cmd in ([sys.executable, "build.py", *args], ["node", "test/preview.js"],
                    [sys.executable, "-m", "unittest", "discover", "-s", "test", "-p", "test_release.py"]):
            if subprocess.call(cmd, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT):
                output.flush()
                print("\n".join(log.read_text(encoding="utf8", errors="replace").splitlines()[-14:]))
                raise ValueError("Check failed. See build/release-check.log")
    print("OK build + preview + release tests", flush=True)


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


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
    git("push", "origin", commit + ":refs/heads/gh-pages")


def version_of_source():
    return json.loads((ROOT / "mcmod.info").read_bytes())[0]["version"]


def verify_files(version, before, manifest, raw, preview):
    item = manifest["prerelease"] if preview else manifest
    jar = "GTNH-ClientTweaks-" + version + ".jar"
    require(item["track"] == version.split("-")[0] and item["schemaVersion"] == 1
            and 0 < len(raw) <= 20 * 1024 * 1024
            and item["version"] == version and item["fileName"] == jar
            and item["sha256"] == digest(raw) and item["size"] == len(raw)
            and item["releaseUrl"] == ORIGIN + "/releases/tag/v" + version
            and item["downloadUrl"] == ORIGIN + "/releases/download/v" + version + "/" + jar
            and item["summary"].strip(), "Invalid release metadata")
    if preview:
        require(manifest == dict(before, prerelease=item), "Stable metadata changed")
    else:
        require("prerelease" not in manifest, "Stable manifest includes a preview")
    return item


def publish(version):
    match = re.fullmatch(r"(\d+\.\d+(?:\.\d+)?)-(\d+\.\d+\.\d+)(-(?:beta|rc)[1-9]\d*)?", version)
    require(match and version == version_of_source(), "Expected exact non-dev mcmod.info version")
    track, base, suffix = match.groups()
    preview = bool(suffix)
    tag = "v" + version
    require(git("branch", "--show-current").decode().strip() == track, "Wrong source branch")
    for key in ([], ["--push"]):
        require(git("remote", "get-url", *key, "origin").decode().strip() in (ORIGIN, ORIGIN + ".git"),
                "Unexpected origin")
    notes = "releases/" + version + ".md"
    allowed = {"mcmod.info", notes} if preview else {"mcmod.info", "CHANGELOG.md", "README.md"}

    def workspace():
        return (git("rev-parse", "HEAD"), git("status", "--porcelain", "-uall"),
                {f: digest((ROOT / f).read_bytes()) for f in allowed if (ROOT / f).is_file()})

    initial = workspace()
    status = initial[1].decode().splitlines()
    require(all(line[:2] in (" M", "??", "M ", "A ") and line[3:] in allowed for line in status),
            "Unexpected changes. Review git status.")
    if not preview:
        require("当前正式版 **" + version + "**" in (ROOT / "README.md").read_text(encoding="utf8"),
                "Update README.md stable version")
    git("fetch", "--quiet", "origin", "--tags")
    git("merge-base", "--is-ancestor", "origin/" + track, "HEAD")
    parent = git("rev-parse", "origin/gh-pages").decode().strip()
    path = "update/" + track + "/v1.json"
    before = json.loads(git("show", parent + ":" + path))
    require(before["track"] == track and before["schemaVersion"] == 1, "Wrong baseline")
    stem = "GTNH-ClientTweaks-" + version
    files = [BUILD / (stem + ".jar"), BUILD / (stem + "-release.md"),
             BUILD / "pages" / path, BUILD / "pages/index.html"]
    marker = BUILD / (stem + "-verified.json")

    def fingerprint():
        return [git("rev-parse", "HEAD").decode().strip(), *[digest(p.read_bytes()) for p in files]]

    tagged = bool(git("tag", "--list", tag))
    if tagged:
        require(not status and git("rev-parse", tag + "^{commit}") == git("rev-parse", "HEAD")
                and marker.exists() and json.loads(marker.read_bytes())[1:] == fingerprint(),
                "Tag exists without matching verified build. Inspect manually.")
    else:
        require(json.loads(download(SITE + path + "?check=" + str(time.time_ns()), 2097152)) == before,
                "Wait for Pages to match origin/gh-pages")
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
    raw = jar.read_bytes()
    manifest = json.loads(update.read_bytes())
    body = body_file.read_text(encoding="utf8")
    item = verify_files(version, before, manifest, raw, preview)
    require(len(update.read_bytes()) <= 2097152, "Manifest exceeds client download limit")
    require(item.get("history") == release_history(ROOT, version), "Release history differs from source")
    with zipfile.ZipFile(jar) as archive:
        require(json.loads(archive.read("mcmod.info"))[0]["version"] == version, "JAR version mismatch")
    source = (ROOT / (notes if preview else "CHANGELOG.md")).read_text(encoding="utf8")
    require((item["summary"], body) == release_notes(source, None if preview else version),
            "Release notes differ from source")
    pages = {path: update.read_bytes(), "index.html": index.read_bytes()}
    for name, content in pages.items():
        require(not any(issues(content.decode("utf8"))), "Privacy check failed: " + name)
    require(workspace() == initial, "Workspace changed during build")
    if not tagged:
        if status:
            git("add", "--", *[line[3:] for line in status])
            git("diff", "--cached", "--check")
            git("commit", "-m", "chore(release): 发布 " + version)
        require(not git("status", "--porcelain"), "Dirty release checkout")
        marker.write_bytes(json.dumps([parent, *fingerprint()]).encode())
        git("tag", tag)
    published = before == manifest
    if tagged and not published:
        require(json.loads(marker.read_bytes())[0] == parent, "Pages baseline changed since staging")
    require(git("rev-parse", tag + "^{commit}") == git("rev-parse", "HEAD"), "Tag moved")
    request = github()
    git("push", "--atomic", "origin", track, "refs/tags/" + tag)
    print("OK source + tag", tag, flush=True)
    publish_jar(request, item, body, raw, preview)
    if not published:
        push_pages(parent, pages)
    print("Checking Pages...", flush=True)
    wait_for(lambda: json.loads(download(SITE + path + "?check=" + str(time.time_ns()), 2097152)), manifest)
    require(request("/latest")["tag_name"] == "v" + manifest["version"], "Check GitHub Latest")
    print("OK Pages", manifest["version"], manifest.get("prerelease", {}).get("version", ""))
    print(item["releaseUrl"])


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--publish", metavar="VERSION", help="publish exact version from mcmod.info")
    args = parser.parse_args()
    BUILD.mkdir(exist_ok=True)
    if args.publish:
        publish(args.publish)
    else:
        check_build([])
        print("Local checks only:", version_of_source())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        sys.exit("Stopped: " + str(error))
