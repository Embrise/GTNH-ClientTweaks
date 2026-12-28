"""Public release ordering and Git-derived internal builds."""

import json
from pathlib import Path
import re
import subprocess
import sys

_MAX_COMPONENT = 2**31 - 1
_TASK = r"[a-z][a-z0-9]*(?:-[a-z0-9]+)*"
_DEV = rf"dev(?:\.{_TASK}\.)?(?:0|[1-9]\d*)\.[0-9a-f]{{7,64}}(?:\.dirty)?"
_VERSION = re.compile(
    r"(\d+\.\d+(?:\.\d+)?)-(\d+\.\d+\.\d+)(?:-(preview|beta|rc)([1-9]\d*))?"
    rf"(?:\+({_DEV}|stage[1-9]\d*(?:\+{_DEV})?))?", re.ASCII,
)


def parse_version(value, *, allow_dev=True):
    """Return track, base, channel and ordering. Parallel snapshots of one public baseline tie."""
    if not isinstance(value, str) or len(value) > 100:
        return None
    match = _VERSION.fullmatch(value)
    if not match:
        return None
    track, base, phase, number, internal = match.groups()
    if internal and not allow_dev:
        return None
    parts = tuple(map(int, base.split(".")))
    number = int(number or 0)
    if any(part > _MAX_COMPONENT for part in (*map(int, track.split(".")), *parts, number)):
        return None
    rank = {"preview": 1, "beta": 2, "rc": 3}.get(phase, 4)
    return track, base, "dev" if internal else phase or "stable", (*parts, rank, number, int(bool(internal)))


def full_display_version(version):
    """Display a recognized machine version without altering its identity."""
    return version.replace("-", "-v", 1) if parse_version(version) else version


def release_tag(version):
    """The sole tag format for new public releases and their internal stages."""
    if not parse_version(version, allow_dev=False):
        raise ValueError("Expected a non-dev version for release identity")
    return full_display_version(version)


def release_version_from_tag(tag):
    """Read actual public tag identities, including the frozen old naming."""
    if tag.startswith("v"):
        version = tag[1:]
    else:
        track, sep, mod = tag.partition("-v")
        if not sep:
            return None
        version = track + "-" + mod
    return version if parse_version(version, allow_dev=False) else None


def internal_version(version, root):
    """Use reachable release tags, not a possibly untagged release preparation in mcmod.info."""
    source = parse_version(version, allow_dev=False)
    if not source:
        raise ValueError("Expected a public source version in mcmod.info")
    track = source[0]

    def git(*args):
        return subprocess.check_output(["git", *args], cwd=root).decode("utf8", "replace").strip()

    def describe(tags):
        # Match only validated tag names, excluding archives and other compatibility lines.
        match = [arg for tag in tags for arg in ("--match", tag)]
        return git("describe", "--tags", "--long", "--abbrev=7", f"--candidates={len(tags)}",
                   *match, "HEAD").rsplit("-", 2)

    if git("rev-parse", "--is-shallow-repository") != "false":
        raise ValueError("Internal builds require full Git history and release tags")
    tags = git("tag", "--merged=HEAD", "--list", f"v{track}-*", f"{track}-v*").splitlines()
    releases = {tag: base for tag in tags if (base := release_version_from_tag(tag))
                and parse_version(base, allow_dev=False)[0] == track}
    if not releases:
        raise ValueError(f"No reachable public release tag for {track}")
    release, count, commit = describe(releases)
    base = releases[release]
    prefix = release_tag(base) + "+stage"
    stages = git("tag", "--merged=HEAD", "--contains=" + release, "--list", prefix + "*").splitlines()
    stages = [tag for tag in stages if re.fullmatch("[1-9][0-9]*", tag[len(prefix):])]
    stage = ""
    if stages:
        tag, count, commit = describe(stages)
        stage = "stage" + tag[len(prefix):]

    branch = git("branch", "--show-current")
    task = ""
    if branch.startswith(f"dev/{track}-"):
        name = branch[len(f"dev/{track}-"):]
        if not re.fullmatch(_TASK, name):
            raise ValueError("Use a lowercase task name such as dev/" + track + "-config-editor")
        task = f".{name}."
    dirty = git("status", "--porcelain", "--untracked-files=normal")
    suffix = stage
    if not stage or count != "0" or dirty or task:
        suffix += ("+" if stage else "") + f"dev{task}{count}.{commit[1:]}"
        if dirty:
            suffix += ".dirty"
    result = base + "+" + suffix
    if not parse_version(result):
        raise ValueError("Invalid or oversized Git version; check the task name and tags")
    return result


if __name__ == "__main__":
    root = Path(__file__).resolve().parents[1]
    version = json.loads((root / "mcmod.info").read_bytes())[0]["version"]
    if sys.argv[1:] == ["candidate"]:
        if not parse_version(version, allow_dev=False):
            raise ValueError("Invalid public candidate version")
        print(version)
    else:
        print(internal_version(version, root))
