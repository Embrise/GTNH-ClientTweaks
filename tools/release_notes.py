"""Render the in-game summary and GitHub body from one release entry."""
import io
import json
import re

from tools.privacy_check import require_complete_history
from tools.version import parse_version

STABLE_WINDOW = 5  # Includes the current release in summary.


def legacy_release_history(root, version):
    """Verify snapshots made before approval was tied to a public Pages baseline."""
    track, base, *stage = version.split("-")
    if stage:
        return _preview_history(root, f"{track}-{base}-", stage[0])

    target = tuple(map(int, base.split(".")))
    entries = {}
    changelog = (root / "CHANGELOG.md").read_text(encoding="utf-8")
    for section in re.split(r"(?m)(?=^##[ \t]+)", changelog):
        match = re.match(r"##[ \t]+" + re.escape(track) + r"-(\d+\.\d+\.\d+)\s", section)
        if not match:
            continue
        prior = tuple(map(int, match[1].split(".")))
        if prior < target:
            entries[prior] = (track + "-" + match[1], section)
    recent = sorted(entries.items(), reverse=True)[:STABLE_WINDOW - 1]
    return {key: release_notes(section, key)[0] for _, (key, section) in recent}


def _preview_history(root, prefix, stage):
    def rank(label):
        match = re.fullmatch(r"(beta|rc)([1-9]\d*)", label)
        return (match[1] == "rc", int(match[2])) if match else None

    target = rank(stage)
    entries = {}
    for path in (root / "releases").glob(prefix + "*.md"):
        prior = rank(path.stem[len(prefix):])
        if prior and prior < target:
            entries[prior] = path
    return {path.stem: release_notes(path.read_text(encoding="utf-8-sig"))[0]
            for _, path in sorted(entries.items(), reverse=True)}


def published_notes(version, manifests):
    """History from actual published nodes, newest snapshot first.

    An older nested history map is not evidence of publication. The latest
    actual occurrence of each version is authoritative, including withdrawn
    previews from the same cycle (history text, never download metadata).
    """
    parsed_target = parse_version(version, allow_dev=False)
    if not parsed_target:
        raise ValueError("Expected a non-dev version for published history")
    track, _, channel, target = parsed_target
    stable, previews = {}, {}
    seen = set()
    for manifest in manifests:
        if not isinstance(manifest, dict):
            raise ValueError("Invalid published history manifest")
        for entry, root in ((manifest, True), (manifest.get("prerelease"), False)):
            if not isinstance(entry, dict):
                continue
            key = entry.get("version")
            parsed = parse_version(key, allow_dev=False)
            if not parsed:
                continue
            line, _, stage, order = parsed
            if (line != track or entry.get("track", track) != track
                    or (root != (stage == "stable"))):
                continue
            if not root and (channel == "stable" or order[:3] != target[:3]):
                continue
            if order >= target:
                if not root:
                    raise ValueError("Preview must advance beyond previously published same-cycle history")
                continue
            if order in seen:
                continue
            seen.add(order)
            summary = entry.get("summary")
            if isinstance(summary, str) and summary.strip():
                (stable if root else previews)[order] = (key, summary)
    window = STABLE_WINDOW - (channel == "stable")
    return dict([previews[k] for k in sorted(previews, reverse=True)]
                + [stable[k] for k in sorted(stable, reverse=True)[:window]])


def published_history(version, pages_base, read_git, decode_json=json.loads):
    """Read only the track's manifest history at one immutable local Pages commit.

    Batch immutable blobs in a single Git process; do not inspect source
    drafts, local tags, unrelated tracks or any network endpoint.
    """
    parsed = parse_version(version, allow_dev=False)
    if not parsed:
        raise ValueError("Expected a non-dev version for published history")
    if not isinstance(pages_base, str) or not re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", pages_base):
        raise ValueError("Invalid public history baseline commit")
    require_complete_history(read_git)
    if read_git("rev-parse", "--verify", "--end-of-options", pages_base + "^{commit}").decode().strip() != pages_base:
        raise ValueError("Public history baseline must be an exact commit")
    path = "update/" + parsed[0] + "/v1.json"
    revisions = read_git("log", "--first-parent", "--format=%H", "--diff-filter=AM",
                         pages_base, "--", path).decode("ascii").splitlines()
    commits = list(dict.fromkeys([pages_base, *revisions]))
    if any(not re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", commit) for commit in commits):
        raise ValueError("Invalid commit in published history")
    requests = "".join(commit + ":" + path + "\n" for commit in commits).encode("ascii")
    stream = io.BytesIO(read_git("cat-file", "--batch", data=requests))
    manifests = []
    for _ in commits:
        header = stream.readline().split()
        if len(header) != 3 or header[1] != b"blob" or not header[2].isdigit():
            raise ValueError("Missing manifest in published history")
        size = int(header[2])
        if size > 2097152:
            raise ValueError("Published history manifest exceeds client limit")
        raw = stream.read(size)
        if len(raw) != size or stream.read(1) != b"\n":
            raise ValueError("Truncated published history manifest")
        manifests.append(decode_json(raw))
    if stream.read(1):
        raise ValueError("Unexpected published history data")
    return manifests[0], published_notes(version, manifests)


def release_notes(text, stable_version=None):
    if stable_version:
        sections = re.split(r"^##[ \t]+(.+)$", text, flags=re.M)
        titles = sections[1::2]
        if any(re.search(r"-(dev|pre|preview|beta|rc)\d+", title) for title in titles):
            raise ValueError("CHANGELOG.md must contain releases only")
        if not titles or not titles[0].startswith(stable_version + " "):
            raise ValueError(f"Add the {stable_version} entry at the top of CHANGELOG.md")
        text = sections[2]

    body = text.strip()
    # Keep supporting plain --notes files from previous preview builds.
    headings = re.split(r"^#{1,6}[ \t]+(.+)$", body, flags=re.M)
    if len(headings) == 1 and not stable_version:
        summary = body
    else:
        lines = []
        for title, content in zip(headings[1::2], headings[2::2]):
            section = title.strip()
            if section in ("更新内容", "新增", "优化", "修复"):
                for raw in content.splitlines():
                    stripped = raw.strip()
                    if not stripped:
                        continue
                    if section == "更新内容":
                        lines.append(stripped)
                    else:
                        item = re.sub(r"^[-*]\s+", "", stripped)
                        if not item.startswith("【"):
                            item = f"【{section}】{item}"
                        lines.append("- " + item)
        summary = "\n".join(lines)
    if not summary:
        raise ValueError("Missing release notes: add a non-empty 更新内容 / 新增 / 优化 / 修复 section")

    # Minecraft displays plain text, without Markdown links, inline code, or bold markers.
    summary = re.sub(r"\[([^\]\n]+)\]\([^)]+\)", r"\1", summary)
    summary = re.sub(r"`([^`\n]+)`", r"\1", summary)
    summary = re.sub(r"\*\*([^*\n]+)\*\*", r"\1", summary)
    return summary, body + "\n"
