"""Local privacy checks. Diagnostics never print matched values."""
import argparse
import hashlib
import stat
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BLOCKED = re.compile(
    r"(?i)(?:^|/)(?:\.env(?:\..*)?|build\.local\.json|id_(?:rsa|ed25519)|"
    r"servers\.dat.*|options.*\.txt|launcher_accounts.*\.json|usercache\.json|"
    r"server\.properties|ops\.json|whitelist\.json|credentials\.json|secrets\.json|"
    r".*\.(?:key|pem|pfx|p12|jks|keystore|log|mca|dat|jar|zip|7z|bundle))$"
    r"|(?:^|/)(?:saves|playerdata|logs|backups|journeymap/data|visualprospecting/client|"
    r"gtnh-migration-(?:exports|backups)|crash-reports)/"
)
RULES = {
    "credential": re.compile(
        r"gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[\w]{30,}|AKIA[A-Z0-9]{16}|"
        r"sk-[\w-]{24,}|xox[baprs]-[\w-]{15,}|-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|"
        r"(?i:discord(?:app)?\.com/api/webhooks/|bearer\s+[\w.-]{15,}|"
        r"(?:password|passwd|api[_-]?key|access[_-]?token|client[_-]?secret|secret|token)"
        r"""["']?\s*[:=]\s*["']?[^\s"'<>]{8,})"""
    ),
    "local path": re.compile(r"(?i)(?<![\w])(?:[a-z]:[\\/]+(?!/)[\w.]|/(?:users|home|root)/[\w.-]+/)"),
    "email": re.compile(r"(?i)[\w.+-]+@(?!example\.(?:com|org|invalid)\b)[\w.-]+\.[a-z]{2,}"),
    "server": re.compile(
        r"(?i)(?:https?://|(?<![\w.-])(?=[\w.-]+:\d{2,5}\b))"
        r"(?!(?:github\.com|embrise\.github\.io|localhost|(?:[\w-]+\.)*example\.(?:com|net|org))(?=[:/?#\s]|$))"
        r"(?:[\w-]+\.)+[a-z]{2,}\b"
    ),
}
IP = re.compile(r"(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])")
UUID = re.compile(r"(?i)(?<![a-f0-9])[a-f0-9]{8}(?:[-~]?[a-f0-9]{4}){3}[-~]?[a-f0-9]{12}(?![a-f0-9])")
EXAMPLES = {c*12 + "4" + c*3 + "8" + c*15 for c in "123"}


# Gradle wrapper audit: exact root path, a regular file/blob, and the SHA-256
# independently reproduced from the verified 9.7.1 distribution's embedded JAR.
WRAPPER_JAR = "gradle/wrapper/gradle-wrapper.jar"
WRAPPER_SHA = "7a9ce74cff467ca1bf60a4fcd9f05185acceda4d0f382434d393e17864262c5d"
DISTRIBUTION_SHA = "acd53f1edaf02f1a8ff99879f8a34b302661a057d9b063ae9e35b552f804d20a"
_SCHEME = "https://"  # These are exact source-line exceptions, not global host allowances.
_FORGE = _SCHEME + "maven.minecraftforge.net/"
_LIBRARIES = _SCHEME + "libraries.minecraft.net/"
_GTNH = _SCHEME + "nexus.gtnewhorizons.com/repository/public/"
_APACHE = _SCHEME + "www.apache.org/licenses/LICENSE-2.0"
_DIST = r"https\://" + "services.gradle.org/distributions/gradle-9.7.1-bin.zip"
WRAPPER_PROPERTIES = "gradle/wrapper/gradle-wrapper.properties"
_WRAPPER_VALUES = {
    "distributionBase": "GRADLE_USER_HOME",
    "distributionPath": "wrapper/dists",
    "distributionSha256Sum": DISTRIBUTION_SHA,
    "distributionUrl": _DIST,
    "networkTimeout": "10000",
    "retries": "0",
    "retryBackOffMs": "500",
    "validateDistributionUrl": "true",
    "zipStoreBase": "GRADLE_USER_HOME",
    "zipStorePath": "wrapper/dists",
}


def wrapper_properties_ok(raw):
    # Require the audited, unambiguous properties. Escaped/duplicate keys, alternate
    # sources, unknown options and continuation tricks must not override the pin.
    try:
        values = {}
        for line in raw.decode("utf-8").splitlines():
            if not line:
                continue
            key, value = line.split("=", 1)
            if key in values:
                return False
            values[key] = value
        return values == _WRAPPER_VALUES
    except ValueError:
        return False


_SCHEMA = _SCHEME + "schema.gradle.org/dependency-verification"
_XSI = "http:" + "//www.w3.org/2001/XMLSchema-instance"
_SCHEMA_DOC = _SCHEMA + "/dependency-verification-1.3.xsd"
_XML_LINE = ('<verification-metadata xmlns="' + _SCHEMA + '" xmlns:xsi="' + _XSI +
             '" xsi:schemaLocation="' + _SCHEMA + ' ' + _SCHEMA_DOC + '">')

_RFG_PREPARE = {
    "VERSION_URL": _SCHEME + "piston-meta.mojang.com/v1/packages/ed5d8789ed29872ea2ef1c348302b0c55e3f3468/1.7.10.json",
    "CLIENT_URL": _SCHEME + "launcher.mojang.com/v1/objects/e80d9b3bf5085002218d4be59e668bac718abbc6/client.jar",
    "SERVER_URL": _SCHEME + "launcher.mojang.com/v1/objects/952438ac4e01b4d115c5fc38f891710c4941df29/server.jar",
    "FERNFLOWER_URL": _SCHEME + "files.minecraftforge.net/fernflower-fix-1.0.zip",
    "MCP_SRG_URL": _SCHEME + "maven.minecraftforge.net/de/oceanlabs/mcp/mcp/1.7.10/mcp-1.7.10-srg.zip",
    "MCP_STABLE_URL": _SCHEME + "maven.minecraftforge.net/de/oceanlabs/mcp/mcp_stable/12-1.7.10/mcp_stable-12-1.7.10.zip",
    "FORGE_URL": _SCHEME + "maven.minecraftforge.net/net/minecraftforge/forge/1.7.10-10.13.4.1614-1.7.10/forge-1.7.10-10.13.4.1614-1.7.10-userdev.jar",
}
_SHIELDS = _SCHEME + "img.shields.io/"
_PUBLIC_LINES = {
    "README.md": {
        f"[![{label}]({_SHIELDS}{path})]({target})": _SHIELDS + path
        for label, path, target in (
            ("Release", "github/v/release/Embrise/GTNH-ClientTweaks?label=Release&color=2ea44f",
             "https://github.com/Embrise/GTNH-ClientTweaks/releases/latest"),
            ("Downloads", "github/downloads/Embrise/GTNH-ClientTweaks/total?label=Downloads&color=007ec6",
             "https://github.com/Embrise/GTNH-ClientTweaks/releases"),
            ("GTNH 2.9.0–2.9.3", "badge/GTNH-2.9.0--2.9.3-8a6e38", "docs/user-guide.md"),
        )
    },
    "tools/gradle_bootstrap.py": {name + ' = "' + url + '"': url for name, url in _RFG_PREPARE.items()},
    "build.gradle": {
        "maven { url = uri('" + u + "'); metadataSources { mavenPom(); artifact() } }": u
        for u in (_FORGE, _LIBRARIES)
    } | {"maven { url = uri('" + _GTNH + "') }": _GTNH},
    "settings.gradle": {'maven { name = "GTNH"; url = uri("' + _GTNH + '") }': _GTNH},
    "gradlew": {"#      " + _APACHE: _APACHE},
    "gradlew.bat": {"@rem      " + _APACHE: _APACHE},
    "gradle/verification-metadata.xml": {_XML_LINE: (_SCHEMA_DOC, _SCHEMA, _SCHEMA, _XSI)},
    WRAPPER_PROPERTIES: {"distributionUrl=" + _DIST: _DIST},
}


def text_issues(name, line):
    """Restrict the harmless URL exception to exactly its audited file and source line."""
    approved = _PUBLIC_LINES.get(name, {}).get(line.strip())
    # Only the server-pattern check needs an exception. Preserve every other rule,
    # and decode the Gradle properties escape so extra hosts do not bypass detection.
    server_text = line
    for address in ((approved,) if isinstance(approved, str) else (approved or ())):
        server_text = server_text.replace(address, "", 1)
    server_text = server_text.replace(r"https\://", "https://").replace(r"http\://", "http://")
    found = list(issues(line))
    if "server" in found and not RULES["server"].search(server_text):
        found.remove("server")
    if RULES["server"].search(server_text) and "server" not in found:
        found.append("server")
    return found


def regular_wrapper_path(path):
    """Do not read through a symlink or reparse point, including ancestors."""
    try:
        current = path
        while True:
            info = current.lstat()
            if stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400):
                return False
            if current == path and not stat.S_ISREG(info.st_mode):
                return False
            if current == ROOT:
                return True
            current = current.parent
    except OSError:
        return False


def issues(text):
    for label, pattern in RULES.items():
        if pattern.search(text):
            yield label
    for address in IP.findall(text):
        if any(int(part) > 255 for part in address.split(".")):
            continue
        if address not in ("127.0.0.1", "0.0.0.0") and not address.startswith(
                ("192.0.2.", "198.51.100.", "203.0.113.")):
            yield "IPv4"
            break
    for value in UUID.findall(text):
        if value.replace("-", "").replace("~", "") not in EXAMPLES:
            yield "UUID"
            break


def git_env():
    return dict(os.environ, GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0")


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, env=git_env())


def require_complete_history(read_git=git):
    """Fail closed before a history traversal could silently stop at a shallow boundary."""
    message = "History check requires a complete local Git repository; shallow or unknown history is not sufficient."
    try:
        state = read_git("rev-parse", "--is-shallow-repository").strip()
    except (OSError, subprocess.CalledProcessError) as error:
        raise ValueError(message) from error
    if state != b"false":
        raise ValueError(message)


def resolve_commit(ref, read_git=git):
    """Resolve a literal ref or unique object prefix, not a revision expression."""
    if ref == "HEAD":
        oid = read_git("rev-parse", "--verify", "--end-of-options", "HEAD^{commit}").strip()
    elif re.fullmatch(r"[a-fA-F0-9]{7,64}", ref):
        matches = read_git("rev-parse", "--disambiguate=" + ref.lower()).splitlines()
        if len(matches) != 1:
            raise ValueError("Missing or ambiguous Git object")
        oid = read_git("rev-parse", "--verify", "--end-of-options", matches[0].decode() + "^{commit}").strip()
    elif ref.startswith(("refs/heads/", "refs/tags/", "refs/remotes/")):
        read_git("check-ref-format", ref)
        obj = read_git("show-ref", "--verify", "--hash", ref).strip()
        oid = read_git("rev-parse", "--verify", "--end-of-options", obj.decode() + "^{commit}").strip()
    else:
        raise ValueError("Use a unique Git object ID or a full refs/heads/, refs/tags/, refs/remotes/ reference")
    if not re.fullmatch(rb"[a-f0-9]{40}|[a-f0-9]{64}", oid):
        raise ValueError("Invalid resolved commit ID")
    return oid.decode("ascii")


def files(mode, ref=None):
    if mode == "worktree":
        if (ROOT / ".git").exists():
            names = git("ls-files", "-z", "--cached", "--others", "--exclude-standard").split(b"\0")
            paths = (ROOT / n.decode() for n in names if n)
        else:
            paths = ROOT.rglob("*")
        for p in paths:
            name = p.relative_to(ROOT).as_posix()
            if name.startswith(("build/", "deps/", "out/", ".git/", "__pycache__/")) or name == "build.local.json":
                continue
            if name in (WRAPPER_JAR, WRAPPER_PROPERTIES):
                regular = regular_wrapper_path(p)
                yield name, p.read_bytes() if regular else b"", "", regular
            elif p.is_file() and not p.is_symlink():
                yield name, p.read_bytes(), "", True
        return
    revisions = git("rev-list", ref or "HEAD").splitlines() if mode == "history" else [None]
    seen = set()
    for rev in revisions:
        listing = git("ls-tree", "-rz", rev.decode()) if rev else git("ls-files", "-sz")
        pending = []
        for entry in listing.split(b"\0"):
            if not entry:
                continue
            meta, name = entry.split(b"\t", 1)
            mode = meta.split()[0]
            if mode == b"160000" and name not in (WRAPPER_JAR.encode(), WRAPPER_PROPERTIES.encode()):
                continue
            oid = meta.split()[2 if rev else 1]
            if (name, oid, mode) not in seen:
                seen.add((name, oid, mode))
                # Do not ask cat-file for a non-file object's payload under the
                # wrapper exception. A crafted Git symlink/gitlink must fail.
                if name in (WRAPPER_JAR.encode(), WRAPPER_PROPERTIES.encode()) and mode not in (b"100644", b"100755"):
                    yield name.decode(), b"", rev[:8].decode() if rev else "", False
                else:
                    pending.append((name, oid, mode))
        if pending:
            data = subprocess.check_output(["git", "cat-file", "--batch"], cwd=ROOT,
                                           input=b"".join(oid+b"\n" for _, oid, _ in pending), env=git_env())
            pos = 0
            for name, oid, mode in pending:
                end = data.index(b"\n", pos)
                size = int(data[pos:end].split()[-1])
                yield name.decode(), data[end+1:end+1+size], rev[:8].decode() if rev else "", mode in (b"100644", b"100755")
                pos = end + size + 2


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["index", "worktree", "history"])
    parser.add_argument("--ref", help="history mode: unique commit/object ID or full ref; defaults to HEAD")
    args = parser.parse_args()
    if args.ref is not None and args.mode != "history":
        parser.error("--ref requires history mode")
    if args.mode == "history":
        try:
            require_complete_history()
        except ValueError as error:
            sys.exit(str(error))
    try:
        ref = resolve_commit(args.ref) if args.ref is not None else None
    except (ValueError, OSError, subprocess.CalledProcessError):
        sys.exit("Cannot resolve the specified history ref to a local commit.")
    if ref is not None:
        print("Scanning file content and paths reachable from", ref,
              "(not a full author/committer, binary or submodule privacy review).")
    failed = False
    for name, raw, rev, regular in files(args.mode, ref):
        if name == WRAPPER_JAR:
            if not regular or hashlib.sha256(raw).hexdigest() != WRAPPER_SHA:
                print(f"{rev} [restricted wrapper] requires audited SHA-256 and regular file", file=sys.stderr)
                failed = True
            # Exact trusted binary was independently reviewed, not a textual source.
            continue
        if name == WRAPPER_PROPERTIES and (not regular or not wrapper_properties_ok(raw)):
            print(f"{rev} [restricted wrapper configuration] requires audited distribution and regular file", file=sys.stderr)
            failed = True
        unsafe = list(issues(name))
        if unsafe or BLOCKED.search(name):
            print(f"{rev} [restricted filename] {unsafe or 'private file'}", file=sys.stderr)
            failed = True
            continue
        if raw.startswith((b"\xff\xfe", b"\xfe\xff")):
            raw = raw.decode("utf-16", "replace").encode()
        elif b"\0" in raw:
            continue
        for n, line in enumerate(raw.decode("utf-8", "replace").splitlines(), 1):
            found = text_issues(name, line)
            if found:
                print(f"{rev} {name}:{n} {', '.join(found)}", file=sys.stderr)
                failed = True
    if failed:
        sys.exit("Privacy check failed. Replace private data with synthetic fixtures.")
    print("Privacy check passed.")


if __name__ == "__main__":
    main()
