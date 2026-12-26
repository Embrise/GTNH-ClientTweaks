"""Local privacy checks. Diagnostics never print matched values."""
import argparse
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
            if p.is_file() and not p.is_symlink():
                yield name, p.read_bytes(), ""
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
            if meta.startswith(b"160000 "):
                continue
            oid = meta.split()[2 if rev else 1]
            if (name, oid) not in seen:
                seen.add((name, oid))
                pending.append((name, oid))
        if pending:
            data = subprocess.check_output(["git", "cat-file", "--batch"], cwd=ROOT,
                                           input=b"".join(oid+b"\n" for _, oid in pending), env=git_env())
            pos = 0
            for name, oid in pending:
                end = data.index(b"\n", pos)
                size = int(data[pos:end].split()[-1])
                yield name.decode(), data[end+1:end+1+size], rev[:8].decode() if rev else ""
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
    for name, raw, rev in files(args.mode, ref):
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
            found = list(issues(line))
            if found:
                print(f"{rev} {name}:{n} {', '.join(found)}", file=sys.stderr)
                failed = True
    if failed:
        sys.exit("Privacy check failed. Replace private data with synthetic fixtures.")
    print("Privacy check passed.")


if __name__ == "__main__":
    main()
