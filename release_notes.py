"""Render the in-game summary and GitHub body from one release entry."""
import re


def release_notes(text, stable_version=None):
    if stable_version:
        sections = re.split(r"^##[ \t]+(.+)$", text, flags=re.M)
        titles = sections[1::2]
        if any(re.search(r"-(dev|beta|rc)\d+", title) for title in titles):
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
