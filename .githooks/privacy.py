"""Check outgoing Git objects before a push and in CI. Never echo matched data."""
import re
import subprocess
import sys


PRIVATE_FILE = re.compile(
    rb"(?i)(?:^|/)(?:\.env(?:\..*)?|build\.local\.json|id_(?:rsa|ed25519)|"
    rb"servers\.dat.*|options.*\.txt|(?:launcher_)?accounts.*\.json|launcher_profiles.*\.json|"
    rb"usercache\.json|server\.properties|ops\.json|whitelist\.json|credentials\.json|secrets\.json|"
    rb".*\.(?:key|pem|pfx|p12|jks|keystore|log(?:\..*)?|mca|dat|jar|zip|7z|bundle))$"
    rb"|^(?:config|clienttweaks|screenshots|journeymap|visualprospecting|TCNodeTracker)/"
    rb"|(?:^|/)(?:test-client|\.minecraft|saves|playerdata|logs|backups|journeymap/data|"
    rb"visualprospecting/client|clienttweaks/(?:exports|restore-points)|gtnh-migration-(?:exports|backups)|crash-reports)/"
)
RULES = {
    "credential": re.compile(
        rb"gh[pousr]_[A-Za-z0-9]{30,}|github_pat_\w{30,}|AKIA[A-Z0-9]{16}|sk-[\w-]{24,}|"
        rb"xox[baprs]-[\w-]{15,}|-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|"
        rb"(?i:discord(?:app)?\.com/api/webhooks/|bearer[ \t]+[\w.-]{15,}|"
        rb"""\b(?:password|passwd|api[_-]?key|access[_-]?token|client[_-]?secret|secret|token)["']?[ \t]*[:=][ \t]*["']?[^\s"'<>]{8,})"""
    ),
    "local path": re.compile(
        rb"(?i)(?<![\w.-])(?:[a-z]:[\\/]+(?:users|documents and settings|dev)[\\/]+|/(?:users|home|root)/[^/\s]+/)"
    ),
    "email": re.compile(rb"(?i)\w@(?!example\.(?:com|org|invalid)\b)[\w.-]+\.[a-z]{2,}"),
    "player ID": re.compile(
        rb"(?i)\b(?!(?:1{8}-1{4}-41{3}-81{3}-1{12}|3{8}-3{4}-43{3}-83{3}-3{12})\b)"
        rb"[a-f0-9]{8}-[a-f0-9]{4}-[34][a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}\b"
    ),
    "server address": re.compile(
        rb"(?i)(?<![\w.-])(?!(?:[\w-]+\.)*example\.(?:com|net|org):)(?:[a-z0-9-]+\.)+[a-z]{2,}:\d{2,5}\b"
        rb"|(?<![\d.])(?!(?:127\.|192\.0\.2\.|198\.51\.100\.|203\.0\.113\.|0\.0\.0\.0))"
        rb"(?:\d{1,3}\.){3}\d{1,3}:\d{2,5}\b"
    ),
    "private IP": re.compile(
        rb"(?<![\d.])(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01]))(?:\.\d{1,3}){2}(?![\d.])"
    ),
}


def check(data, location):
    for rule, pattern in RULES.items():
        if rule == "email" and b"@" not in data:
            continue
        if rule == "server address" and not re.search(rb":\d\d", data):
            continue
        if rule == "player ID" and not re.search(rb"-[34][a-fA-F0-9]{3}-", data):
            continue
        match = pattern.search(data)
        if match:
            line = data.count(b"\n", 0, match.start()) + 1
            sys.exit(f"Privacy check blocked {location}, line {line} ({rule}).")


def git(*args):
    return subprocess.check_output(["git", "--no-replace-objects", *args], stderr=subprocess.DEVNULL)


def revisions():
    if sys.argv[1] != "--pre-push":
        base, tip = sys.argv[1:]
        yield base, git("rev-parse", "--verify", "--end-of-options", tip).strip().decode()
        return
    for line in sys.stdin.buffer:
        _, tip, remote_ref, base = line.split()
        if tip.strip(b"0"):  # Deletions send no objects.
            check(remote_ref, "ref name")
            yield base.decode(), tip.decode()


def read_object(batch, oid):
    batch.stdin.write(oid + b"\n")
    batch.stdin.flush()
    _, kind, size = batch.stdout.readline().split()
    data = batch.stdout.read(int(size))
    if batch.stdout.read(1) != b"\n":
        raise ValueError()
    return kind, data


def scan(batch):
    tips, exclude = set(), set()
    known_branches = []
    for base, tip in revisions():
        kind, data = read_object(batch, tip.encode())
        while kind == b"tag":
            header, _, message = data.partition(b"\n\n")
            check(header.splitlines()[2], f"{tip[:10]} tag name")
            check(message, f"{tip[:10]} tag message")
            tip = header.splitlines()[0].split()[1].decode()
            kind, data = read_object(batch, tip.encode())
        if kind != b"commit":
            sys.exit("Privacy check only supports refs pointing to commits.")
        tips.add(tip)
        if base.strip("0"):
            exclude.add("^" + base)
        elif sys.argv[1:] == ["--pre-push", "origin"] or sys.argv[-1].startswith("refs/tags/"):
            # New origin refs have no previous tip. Skip commits already on its branches.
            known_branches = ["--not", "--remotes=origin"]
    if not tips:
        return
    if git("rev-parse", "--is-shallow-repository").strip() != b"false":
        sys.exit("Privacy check requires full Git history.")

    # NUL-separated pairs: commit ID + message, then raw change header + path.
    # Disable rename detection so even a rename of a known blob checks its new path.
    records = git("log", "--root", "--diff-merges=first-parent", "--no-renames", "--no-abbrev",
                  "--no-notes", "--format=%H%x00%B", "--raw", "-z", *tips, *exclude, *known_branches, "--").split(b"\0")
    seen = set()
    fields = iter(records[:-1])
    for header in fields:
        value = next(fields)
        header = header.lstrip(b"\n")
        if not header.startswith(b":"):
            commit = header[:10].decode()
            check(value, f"{commit} commit message")
            continue
        _, mode, _, oid, status = header.split()
        if status == b"D":
            continue
        check(value, f"{commit} path")
        if PRIVATE_FILE.search(value) and value != b"gradle/wrapper/gradle-wrapper.jar":
            sys.exit(f"Privacy check blocked {commit} (private file). Review git show --stat {commit}.")
        if mode == b"160000" or oid in seen:
            continue
        seen.add(oid)
        kind, data = read_object(batch, oid)
        if kind != b"blob":
            raise ValueError()
        if data.startswith((b"\xff\xfe", b"\xfe\xff")):
            data = data.decode("utf-16", "replace").encode()
        if b"\0" not in data:
            check(data, f"{commit} blob {oid[:10].decode()}")


if __name__ == "__main__":
    try:
        with subprocess.Popen(["git", "--no-replace-objects", "cat-file", "--batch"],
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as batch:
            scan(batch)
        if batch.returncode:
            raise ValueError()
    except (OSError, subprocess.CalledProcessError, ValueError, IndexError, StopIteration):
        sys.exit("Privacy check could not read the complete outgoing history.")
