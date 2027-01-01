"""One annotated tag carries the reviewed notes from a clean mainline checkout to CI."""
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.request import urlopen
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / ".githooks"))
from privacy import check

REPO = "Embrise/GTNH-ClientTweaks"
HOST = "github.com"
WEB = f"https://{HOST}/{REPO}"
API = f"https://api.github.com/repos/{REPO}"


def git(*args, data=None):
    return subprocess.check_output(["git", "--no-replace-objects", *args], input=data).decode().strip()


def notes(text):
    text = text.strip()
    check(text.encode(), "snapshot notes")
    if not text or "\0" in text:
        sys.exit("Write the snapshot notes in temp/snapshot.md.")
    return text


def jar_base(jar):
    with ZipFile(jar) as archive:
        manifest = archive.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
    for line in manifest.splitlines():
        if line.startswith("GTNH-Update-Base: "):
            return line.split(": ", 1)[1]
    sys.exit("Missing GTNH-Update-Base in the snapshot JAR.")


def body(tag, head, base, text):
    # Use the actual tag, including when a failed push is retried in a later minute.
    track, name = tag.split("/")
    kind, short, zone, stamp = name.split("-")
    if kind != "snapshot" or not short or not head.startswith(short) or not base.startswith(track + "-"):
        sys.exit("Snapshot commit or base does not match the tag.")
    built = time.strftime("%Y-%m-%d %H:%M", time.strptime(stamp, "%Y%m%d%H%M"))
    version = "v" + base.split("-", 1)[1].replace("-rev", "+rev")
    config = ROOT / "releases" / track / "compatibility.json"
    pack_range = json.loads(config.read_text(encoding="utf-8"))["gtnhRange"]
    return f"""> [!IMPORTANT]
> 开发快照仅供提前体验，快照之间不保证兼容。请先完整备份游戏实例，建议在副本中试用。

| 版本信息 | |
| --- | --- |
| 适用版本 | GTNH {pack_range} |
| 基于版本 | `{version}` |
| 构建时间 | {built}（{zone}） |
| 源码提交 | [`{short}`]({WEB}/commit/{head}) |

- **手动安装**　退出游戏，移出旧版 JAR，再将本页附件中的 JAR 放入客户端 `mods/`。请确保 `mods/` 和 `mods/1.7.10/` 中合计只保留一份。
- **后续更新**　快照之间不推送更新。你可以在游戏内更新至高于 `{version}` 的预发行版或正式版。

---

## 快照说明

{text}

---

[使用指南]({WEB}/blob/{track}/docs/user-guide.md) · [问题反馈]({WEB}/issues) · [全部版本]({WEB}/releases)"""


def annotation(tag, head, oid):
    if git("cat-file", "-t", oid) != "tag":
        sys.exit("Snapshot notes require an annotated tag: " + tag)
    header, _, message = git("cat-file", "tag", oid).partition("\n\n")
    if header.splitlines()[:3] != ["object " + head, "type commit", "tag " + tag]:
        sys.exit("Unexpected snapshot tag or commit: " + tag)
    return notes(message)


def stage(tag):
    head = git("rev-parse", "HEAD")
    text = annotation(tag, head, Path("tag-object.txt").read_text().strip())
    jar, = Path().glob("*.jar")
    Path("notes.md").write_text(body(tag, head, jar_base(jar), text), encoding="utf-8")


def workflow(head, branch, name, wait):
    url = f"{API}/actions/workflows/{name}.yml/runs?event=push&head_sha={head}"
    for attempt in range(25):
        if os.environ.get("GITHUB_ACTIONS") and os.environ.get("GH_TOKEN"):
            runs = json.loads(subprocess.check_output(["gh", "api", url]))["workflow_runs"]
        else:
            with urlopen(url, timeout=20) as response:
                runs = json.load(response)["workflow_runs"]
        run = next((r for r in runs if r["head_branch"] == branch and r["head_sha"] == head
                    and r["event"] == "push"), None)
        link = run["html_url"] if run else f"{WEB}/actions/workflows/{name}.yml"
        if run and run["status"] == "completed":
            if run["conclusion"] == "success":
                return
            sys.exit(f"{branch} did not pass. Check the original run and rerun failed jobs: {link}")
        if not wait or attempt == 24 or (not run and attempt >= 4):
            sys.exit(f"No completed verification for {branch} at {head}. Check {link}")
        if attempt == 0:
            print("Waiting for", branch, link, flush=True)
        time.sleep(10)


def remote(track, head, tag, expected=None):
    prefix = "refs/tags/"
    main = "refs/heads/" + track
    refs = dict(line.split("\t")[::-1] for line in
                git("ls-remote", WEB + ".git", main, prefix + track + "/snapshot-*").splitlines())
    if refs.get(main) != head:
        sys.exit(f"HEAD must match the current remote {track} tip.")
    if expected is not None:
        if refs.get(prefix + tag) != expected or refs.get(prefix + tag + "^{}") != head:
            sys.exit("Snapshot tag changed or disappeared.")
        return
    snapshots = {ref[len(prefix):].removesuffix("^{}") for ref, oid in refs.items()
                 if ref.startswith(prefix) and oid == head}
    if snapshots:
        return max(snapshots, key=lambda s: s.rsplit("-", 1)[-1])
    if prefix + tag in refs:
        sys.exit("Remote tag already exists: " + tag)


def local(mode, tag, base):
    track = tag.split("/")[0]
    head = git("rev-parse", "HEAD")
    text = notes(Path("temp/snapshot.md").read_text(encoding="utf-8-sig"))
    if mode == "offline":
        print("Local preview only:", tag, head, body(tag, head, base, text), sep="\n")
        return
    if git("branch", "--show-current") != track or git("status", "--porcelain"):
        sys.exit("Use a clean " + track + " worktree.")
    if git("remote", "get-url", "--push", "--all", "origin").removesuffix(".git") not in (
            WEB, f"git@{HOST}:{REPO}", f"ssh://git@{HOST}/{REPO}"):
        sys.exit("Expected a single origin push URL for " + REPO)
    publish = mode == "publish"
    existing = remote(track, head, tag)
    if existing:
        print("Snapshot already pushed. No new tag:", existing, flush=True)
        workflow(head, existing, "release-tags", publish)
        print(f"{WEB}/releases/tag/{existing}")
        return
    pending = git("tag", "--points-at", head, "--list", track + "/snapshot-*").splitlines()
    if pending:
        if len(pending) != 1 or pending[0].rsplit("-", 1)[0] != tag.rsplit("-", 1)[0]:
            sys.exit("Review the existing local snapshot tag before retrying.")
        tag = pending[0]
        oid = git("rev-parse", "refs/tags/" + tag)
        if annotation(tag, head, oid) != text:
            sys.exit("Local snapshot notes differ. Review temp/snapshot.md.")
    elif git("tag", "--list", tag):
        sys.exit("Local tag already exists: " + tag)
    workflow(head, track, "build-and-test", publish)
    print(tag, head, body(tag, head, base, text), sep="\n", flush=True)
    if not publish:
        return
    if git("rev-parse", "HEAD") != head or git("branch", "--show-current") != track or git("status", "--porcelain"):
        sys.exit("Mainline checkout changed during verification.")
    if remote(track, head, tag):
        sys.exit("A snapshot was pushed during verification. Recheck before retrying.")
    ref = "refs/tags/" + tag
    if not pending:
        git("tag", "--no-sign", "-a", "--cleanup=verbatim", "-F", "-", tag, head, data=(text + "\n").encode())
        oid = git("rev-parse", ref)
        if annotation(tag, head, oid) != text:
            sys.exit("Snapshot notes changed.")
    git("push", "--no-follow-tags", "origin", oid + ":" + ref)
    workflow(head, tag, "release-tags", True)
    print(f"{WEB}/releases/tag/{tag}")


if __name__ == "__main__":
    try:
        if sys.argv[1:] == ["stage"]:
            stage(os.environ["GITHUB_REF_NAME"])
        else:
            local(*sys.argv[1:])
    except (OSError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
