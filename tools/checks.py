"""Static checks shared by development and release builds."""
import re
import sys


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


def check_sources(root, mod_version, channel):
    check_lang_files(root)
    check_reviews(root, mod_version, channel, "config/ConfigStore.java", r"\bstatic\s+void\s+(migrate\w*)\s*\(", "CONFIG_REVIEW")
    check_reviews(root, mod_version, channel, "migration/ClientTweaksPaths.java", r"\bstatic\s+Path\s+(legacy\w*)\s*\(", "STORAGE_REVIEW")
    check_reviews(root, mod_version, channel, "migration/transfer/BackupTransaction.java",
                  r"\bstatic\s+boolean\s+(isLegacy\w*)\s*\(", "STORAGE_REVIEW")
