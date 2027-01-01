"""Publish only tested snapshot files. Tracked releases stop at a verified draft."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.error import HTTPError
from urllib.request import urlopen

sys.path.insert(0, str(Path(__file__).resolve().parent))
import snapshot

RELEASES = f"repos/{snapshot.REPO}/releases"


def api(path, *args):
    return json.loads(subprocess.check_output(["gh", "api", path, *args]))


def read_public(url, limit):
    if not url.startswith("https://"):
        sys.exit("Expected an HTTPS URL.")
    for attempt in range(4):
        try:
            with urlopen(url, timeout=30) as response:
                data = response.read(limit + 1)
                if not response.url.startswith("https://") or len(data) > limit:
                    sys.exit("Unexpected download URL or size.")
                return data
        except HTTPError as error:
            if error.code not in (404, 502, 503, 504) or attempt == 3:
                raise
            time.sleep(2 ** attempt)


def metadata(file):
    return dict(fileName=file.name, size=file.stat().st_size, sha256=hashlib.sha256(file.read_bytes()).hexdigest())


def asset(release, item):
    matches = [a for a in release["assets"] if a["name"] == item["fileName"]]
    if len(matches) != 1 or matches[0]["state"] != "uploaded" or matches[0]["size"] != item["size"] \
            or matches[0]["digest"] != "sha256:" + item["sha256"]:
        sys.exit("Unexpected release attachment: " + item["fileName"])
    return matches[0]


def verify_public(draft):
    release = json.loads(read_public(f"{snapshot.API}/releases/{draft['releaseId']}", 2 * 1024 * 1024))
    if release["draft"] or release["id"] != draft["releaseId"] or release["tag_name"] != draft["tag"] \
            or release["prerelease"] != draft["prerelease"] or not release["html_url"].startswith("https://"):
        sys.exit("Unexpected public release.")
    entry = draft["entry"]
    for key, item in (("assetId", entry), ("checksumId", draft.get("checksum"))):
        if item is None:  # Drafts prepared before checksum verification.
            continue
        remote = asset(release, item)
        if remote["id"] != draft[key]:
            sys.exit("Release attachment changed.")
        data = read_public(remote["browser_download_url"], item["size"])
        if len(data) != item["size"] or hashlib.sha256(data).hexdigest() != item["sha256"]:
            sys.exit("Anonymous download differs from the tested file.")
        if key == "assetId":
            entry.update(releaseUrl=release["html_url"], downloadUrl=remote["browser_download_url"])
    return entry


def draft_release(tag, head, title, prerelease, files):
    def find():
        pages = api(RELEASES + "?per_page=100", "--paginate", "--slurp")
        return [r for page in pages for r in page if r["tag_name"] == tag]

    found = find()
    if not found:
        subprocess.run(["gh", "release", "create", tag, "--repo", snapshot.REPO, "--verify-tag", "--draft",
                        "--title", title, "--notes-file", "notes.md", "--target", head,
                        f"--prerelease={str(prerelease).lower()}", *files], check=True)
        found = find()
    if len(found) != 1:
        sys.exit("Cannot identify a unique GitHub release for " + tag)
    return found[0]


def prepare(tag, head):
    channel = Path("release-channel.txt").read_text().strip()
    if channel not in ("snapshot", "stable", "prerelease"):
        sys.exit("Not a public build.")
    auto = channel == "snapshot"
    prerelease = channel != "stable"
    title = Path("release-title.txt").read_text().strip()
    notes = Path("notes.md").read_text().strip()
    jar, = Path().glob("*.jar")
    checksum = Path(jar.name + ".sha256")
    entry, sidecar = metadata(jar), metadata(checksum)
    if checksum.read_text() != f"{entry['sha256']}  {jar.name}\n":
        sys.exit("Invalid checksum.")
    if not auto:
        tracked = json.loads(Path("release-entry.json").read_text())
        if not entry.items() <= tracked.items():
            sys.exit("Release entry does not match the tested JAR.")
        entry = tracked
    oid = Path("tag-object.txt").read_text().strip()
    if auto:
        track = tag.split("/")[0]
        snapshot.workflow(head, track, "build-and-test", False)
        snapshot.remote(track, head, tag, oid)
    elif snapshot.git("ls-remote", snapshot.WEB + ".git", "refs/tags/" + tag) != oid + "\trefs/tags/" + tag:
        sys.exit("Release tag changed.")

    expected = {jar.name: entry, checksum.name: sidecar}
    release = draft_release(tag, head, title, prerelease, expected)
    path = f"{RELEASES}/{release['id']}"
    if release["tag_name"] != tag or release["name"] != title or release["prerelease"] != prerelease \
            or (not release["draft"] and not auto) or release["body"].replace("\r\n", "\n").strip() != notes:
        sys.exit("Conflicting release. Review it before retrying.")
    # A failed upload may have left a partial draft. Never replace an existing attachment.
    missing = expected.keys() - {a["name"] for a in release["assets"]}
    if missing and release["draft"]:
        for existing in release["assets"]:
            asset(release, expected[existing["name"]])
        subprocess.run(["gh", "release", "upload", tag, "--repo", snapshot.REPO, *sorted(missing)], check=True)
        release = api(path)
    if len(release["assets"]) != 2:
        sys.exit("Unexpected release attachments.")
    draft = dict(releaseId=release["id"], tag=tag, prerelease=prerelease, entry=entry, checksum=sidecar,
                 assetId=asset(release, entry)["id"], checksumId=asset(release, sidecar)["id"])
    if not auto:
        Path("draft.json").write_text(json.dumps(draft))
        return f"After publishing, verify draft run **{os.environ['GITHUB_RUN_ID']}**."
    if release["draft"]:
        snapshot.remote(track, head, tag, oid)
        api(path, "--method", "PATCH", "-F", "draft=false", "-F", "prerelease=true", "-f", "make_latest=false")
    return "Verified snapshot: " + verify_public(draft)["releaseUrl"]


if __name__ == "__main__":
    if sys.argv[1:] == ["verify"]:
        verified = verify_public(json.loads(Path("draft.json").read_text()))
        Path("verified-update-entry.json").write_text(json.dumps(verified))
    elif sys.argv[1:] == ["prepare"] and os.environ["GITHUB_REPOSITORY"] == snapshot.REPO:
        summary = prepare(os.environ["GITHUB_REF_NAME"], snapshot.git("rev-parse", "HEAD"))
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            print(summary, file=out)
    else:
        sys.exit("Unexpected release request.")
