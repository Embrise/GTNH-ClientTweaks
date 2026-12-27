"""Static checks shared by development and release builds."""
import os
from pathlib import PurePosixPath
import posixpath
import re
import subprocess
import sys
from urllib.parse import unquote


def check_reviews(root, mod_version, channel, file, declaration, label):
    source = (root / "src/gtnhclienttweaks" / file).read_text(encoding="utf-8")
    lines = source.splitlines()
    release = tuple(map(int, mod_version.split(".")))
    for i, line in enumerate(lines):
        method = re.search(declaration, line)
        if not method:
            continue
        marker = re.fullmatch(r"// " + label + r" (\d+\.\d+\.\d+)", lines[i-1].strip()) if i else None
        if not marker:
            raise SystemExit(f"{method[1]} needs // {label} X.Y.Z immediately above its declaration")
        if release >= tuple(map(int, marker[1].split("."))):
            message = (f"Review {file}:{method[1]} before {marker[1]} (docs/development.md 3.2): "
                       "retire it or document and reschedule it")
            if channel == "stable":
                raise SystemExit(message)
            print(message, file=sys.stderr)

def check_lang_files(root):
    def load_lang(path):
        entries = {}
        for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            if not raw or raw.startswith("#"):
                continue
            if "=" not in raw:
                raise SystemExit(f"{path.name}:{lineno} invalid lang line")
            k, v = raw.split("=", 1)
            if not k or not v:
                raise SystemExit(f"{path.name}:{lineno} empty key or value")
            if k in entries:
                raise SystemExit(f"{path.name}:{lineno} duplicate key: {k}")
            entries[k] = v
        return entries

    en = load_lang(root / "assets/gtnhclienttweaks/lang/en_US.lang")
    zh = load_lang(root / "assets/gtnhclienttweaks/lang/zh_CN.lang")
    missing_zh = sorted(set(en) - set(zh))
    missing_en = sorted(set(zh) - set(en))
    if missing_zh or missing_en:
        raise SystemExit(f"Lang key mismatch: missing zh={missing_zh}, missing en={missing_en}")
    fmt_re = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*(?:\d+)?(?:\.\d+)?[a-zA-Z%]")
    for k in en:
        if fmt_re.findall(en[k]) != fmt_re.findall(zh[k]):
            raise SystemExit(f"Format specifier mismatch for lang key {k}")
    str_re = re.compile(r'/\*.*?\*/|//[^\n]*|"((?:\\.|[^"\\])*)"', re.S)
    class_literals = {
        "gtnhclienttweaks.scale.ScalePatch",
        "gtnhclienttweaks.station.StationPatch",
        "gtnhclienttweaks.ui.SettingsFactory",
        "gtnhclienttweaks.update.UpdateApplier",
    }
    for java in sorted((root / "src").rglob("*.java")):
        text = java.read_text(encoding="utf-8")
        for m in str_re.finditer(text):
            lit = m.group(1)
            if lit is None:
                continue
            if re.search(r"[\u4e00-\u9fff]", lit):
                raise SystemExit(f"Hardcoded Chinese string in {java.relative_to(root)}: {lit}")
            if re.fullmatch(r"(?:key\.)?gtnhclienttweaks\.[A-Za-z0-9_.]+[A-Za-z0-9_]", lit):
                if lit not in class_literals and lit not in en:
                    raise SystemExit(f"Missing lang key in {java.relative_to(root)}: {lit}")



# Deliberately limited to the inline links and ATX headings used in this project.
_DOC_LINK = re.compile(r"(?<!\\)\[[^\]\n]+\]\(([^<>()\s]+)\)")
_DOC_CODE = re.compile(r"(\x60+)(?!\x60)[^\n]*?(?<!\x60)\1(?!\x60)")


def markdown_lines(text):
    fence = None
    for lineno, line in enumerate(text.splitlines(), 1):
        marker = re.match(r"^ {0,3}(\x60{3,}|~{3,})(.*)$", line)
        if fence:
            if marker and marker[1][0] == fence[0] and len(marker[1]) >= len(fence) and not marker[2].strip():
                fence = None
            continue
        if marker:
            fence = marker[1]
            continue
        yield lineno, line


def heading_anchors(lines):
    anchors = set()
    for _, line in lines:
        heading = re.match(r"^ {0,3}#{1,6}\s+(.+?)\s*#*\s*$", line)
        if heading:
            slug = "".join(c for c in heading[1].lower() if c.isalnum() or c in "_- " or c.isspace())
            slug = re.sub(r"\s", "-", slug)
            anchor = slug
            n = 0
            while anchor in anchors:
                n += 1
                anchor = f"{slug}-{n}"
            anchors.add(anchor)
    return anchors


def check_docs(root):
    """Check tracked local paths and simple Markdown heading anchors, not external URLs."""
    if not (root / ".git").exists():
        return  # A source export has no authoritative tracked-path list.
    root = root.resolve()
    env = dict(os.environ, GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0")
    names = subprocess.check_output(["git", "ls-files", "-z"], cwd=root, env=env).decode("utf-8").split("\0")
    files = set(filter(None, names))
    dirs = {parent.as_posix() for name in files for parent in PurePosixPath(name).parents}
    docs = {}

    def ordinary(name):
        path = root / name
        try:
            return path.resolve(strict=True) == path
        except (OSError, RuntimeError):
            return False

    for name in sorted(files):
        if not name.lower().endswith(".md"):
            continue
        if not ordinary(name) or not (root / name).is_file():
            raise SystemExit(f"Missing or redirected tracked Markdown: {name}")
        lines = list(markdown_lines((root / name).read_text(encoding="utf-8")))
        docs[name] = (lines, heading_anchors(lines))

    for name, (lines, _) in docs.items():
        for lineno, line in lines:
            code_spans = [(m.start(), m.end()) for m in _DOC_CODE.finditer(line)]
            for match in _DOC_LINK.finditer(line):
                if any(start <= match.start() < end for start, end in code_spans):
                    continue
                url = match[1]
                if re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*:", url) or url.startswith("//"):
                    continue
                path, _, fragment = url.partition("#")
                if "?" in path:
                    continue  # Not a simple local path.
                path = unquote(path)
                target = posixpath.normpath(posixpath.join(posixpath.dirname(name), path)) if path else name
                if (target not in files and target not in dirs) or not ordinary(target):
                    raise SystemExit(f"Invalid local Markdown path: {name}:{lineno}")
                if fragment and target in docs and unquote(fragment) not in docs[target][1]:
                    raise SystemExit(f"Invalid local Markdown heading anchor: {name}:{lineno}")

def check_test_packages(root):
    """The single test source root follows actual Java package declarations."""
    test_root = root / "test"
    for source in sorted(test_root.rglob("*.java")):
        code = re.sub(r'/\*.*?\*/|//[^\n]*', "", source.read_text(encoding="utf-8"), flags=re.S)
        declaration = re.search(r"(?m)^\s*package\s+([\w.]+)\s*;", code)
        expected = test_root.joinpath(*(declaration[1].split(".") if declaration else []), source.name)
        if source != expected:
            raise SystemExit(f"Java test package path mismatch: {source.relative_to(root)}; expected {expected.relative_to(root)}")


def check_sources(root, mod_version, channel):
    check_lang_files(root)
    check_docs(root)
    check_test_packages(root)
    check_reviews(root, mod_version, channel, "config/ConfigStore.java", r"\bstatic\s+void\s+(migrate\w*)\s*\(", "CONFIG_REVIEW")
    check_reviews(root, mod_version, channel, "migration/ClientTweaksPaths.java", r"\bstatic\s+Path\s+(legacy\w*)\s*\(", "STORAGE_REVIEW")
    check_reviews(root, mod_version, channel, "migration/transfer/BackupTransaction.java",
                  r"\bstatic\s+boolean\s+(isLegacy\w*)\s*\(", "STORAGE_REVIEW")

def checked_version(root):
    """Validate the actual source version, source files and pack catalog."""
    import json
    from tools import packs
    from tools.version import parse_version

    version = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["version"]
    parsed = parse_version(version)
    if parsed is None:
        raise SystemExit(f"Invalid version {version!r}")
    _, mod_version, channel, _ = parsed
    check_sources(root, mod_version, channel)
    packs.validate(json.loads((root / packs.OUTPUT.relative_to(packs.ROOT)).read_text(encoding="utf8")))
    return version


if __name__ == "__main__":
    from pathlib import Path

    root = Path(__file__).resolve().parents[1]
    print(f"Source checks passed for {checked_version(root)}")
