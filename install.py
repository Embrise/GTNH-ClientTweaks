"""Fast local installer for GTNH-ClientTweaks into PrismLauncher / MultiMC instances."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent


def load_local_settings(root=ROOT):
    local = Path(root) / "build.local.json"
    if not local.is_file():
        return {}
    return json.loads(local.read_text(encoding="utf-8-sig"))


def _resolve_path(raw, root):
    path = Path(raw).expanduser()
    return path if path.is_absolute() else Path(root) / path


def resolve_instances_dir(cli_dir=None, root=ROOT, env=None, settings=None):
    env = os.environ if env is None else env
    settings = load_local_settings(root) if settings is None else settings

    if cli_dir:
        path = _resolve_path(cli_dir, root)
        if not path.is_dir():
            raise ValueError(f"Instances directory does not exist: {path}")
        return path

    direct = env.get("GTNH_INSTANCES") or settings.get("GTNH_INSTANCES")
    if direct:
        path = _resolve_path(direct, root)
        if not path.is_dir():
            raise ValueError(f"Configured GTNH_INSTANCES directory does not exist: {path}")
        return path

    raise ValueError(
        "Set GTNH_INSTANCES in build.local.json or environment, or pass --instances-dir."
    )


def read_instance_name(instance_dir):
    cfg = Path(instance_dir) / "instance.cfg"
    if cfg.is_file():
        for raw in cfg.read_text(encoding="utf-8", errors="replace").splitlines():
            if raw.startswith("name="):
                name = raw.split("=", 1)[1].strip()
                if name:
                    return name
    return Path(instance_dir).name


# Game-internal updater backups are kept for manual recovery, never loaded as mods.
_UPDATER_BACKUP = re.compile(r"GTNH-ClientTweaks-[^/\\]+\.jar(?:\.old|\.[0-9a-f]{64}\.rollback)", re.IGNORECASE)


def _find_clienttweaks_files(mods_dir):
    return sorted(
        (Path(mods_dir) / p.name for p in _backup_io_path(Path(mods_dir)).iterdir() if p.is_file() and "clienttweaks" in p.name.lower()
         and not _UPDATER_BACKUP.fullmatch(p.name)),
        key=lambda p: p.name.lower(),
    )


def discover_instances(instances_dir):
    base = Path(instances_dir)
    if not base.is_dir():
        raise ValueError(f"Instances directory does not exist: {base}")
    instances = []
    for entry in sorted(base.iterdir(), key=lambda p: p.name.lower()):
        if not entry.is_dir():
            continue
        mods_dir = next(
            (d for d in (entry / ".minecraft" / "mods", entry / "minecraft" / "mods") if d.is_dir()),
            None,
        )
        if mods_dir is None:
            continue
        instances.append(
            {
                "name": read_instance_name(entry),
                "dir_name": entry.name,
                "dir": entry,
                "mods_dir": mods_dir,
                "existing": [p.name for p in _find_clienttweaks_files(mods_dir)],
            }
        )
    return instances


def normalize_key(text):
    return re.sub(r"[^a-z0-9]+", "", text.lower())


def match_instance(instances, query):
    q_raw = query.strip()
    if not q_raw:
        raise ValueError("Empty instance target.")
    q_lower = q_raw.lower()
    q_norm = normalize_key(q_raw)

    tiers = [
        [i for i in instances if i["name"].lower() == q_lower or i["dir_name"].lower() == q_lower],
    ]
    if q_norm:
        tiers.extend(
            [
                [i for i in instances if normalize_key(i["name"]) == q_norm or normalize_key(i["dir_name"]) == q_norm],
                [i for i in instances if normalize_key(i["name"]).endswith(q_norm)],
                [i for i in instances if q_norm in normalize_key(i["name"]) or q_norm in normalize_key(i["dir_name"])],
            ]
        )

    for matches in tiers:
        if len(matches) == 1:
            return matches[0]
        if len(matches) > 1:
            labels = ", ".join(f"{m['name']} ({m['dir_name']})" for m in matches)
            raise ValueError(f"Ambiguous instance target {query!r}: {labels}")

    available = ", ".join(f"{i['name']} ({i['dir_name']})" for i in instances) or "(none)"
    raise ValueError(f"No instance matching {query!r}. Available: {available}")


def list_java_processes():
    if os.name == "nt":
        ps_script = (
            'Get-CimInstance Win32_Process -Filter "Name like \'java%\'" '
            '| Where-Object { $_.CommandLine } '
            '| ForEach-Object { "$($_.ProcessId)|$($_.CommandLine)" }'
        )
        result = subprocess.run(
            ["powershell", "-NoProfile", "-NonInteractive", "-Command", ps_script],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        if result.returncode != 0:
            detail = (result.stderr or result.stdout or "").strip()
            raise RuntimeError(
                "Failed to inspect running Java processes (retry outside sandbox if CIM access is blocked): "
                + detail
            )
        processes = []
        for line in result.stdout.splitlines():
            if "|" not in line:
                continue
            pid_text, cmdline = line.split("|", 1)
            pid_text = pid_text.strip()
            if pid_text.isdigit():
                processes.append((int(pid_text), cmdline))
        return processes

    result = subprocess.run(
        ["ps", "-eo", "pid=,args="],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if result.returncode != 0:
        detail = (result.stderr or result.stdout or "").strip()
        raise RuntimeError("Failed to inspect running Java processes: " + detail)
    processes = []
    for line in result.stdout.splitlines():
        parts = line.strip().split(None, 1)
        if len(parts) == 2 and parts[0].isdigit() and "java" in parts[1].lower():
            processes.append((int(parts[0]), parts[1]))
    return processes


def find_running_pids(instances, processes):
    running = {}
    normalized_procs = [(pid, cmd.replace("\\", "/").lower()) for pid, cmd in processes]
    for inst in instances:
        prefix = str(inst["dir"]).replace("\\", "/").lower().rstrip("/") + "/"
        pids = [pid for pid, cmd in normalized_procs if prefix in cmd]
        if pids:
            running[inst["dir"]] = pids
    return running


def require_machine_version(path, version, require_manifest=False):
    try:
        with zipfile.ZipFile(_backup_io_path(Path(path))) as jar:
            actual = json.loads(jar.read("mcmod.info"))[0]["version"]
            manifest = jar.read("META-INF/MANIFEST.MF").splitlines() if require_manifest else []
    except (zipfile.BadZipFile, KeyError, TypeError, IndexError, ValueError) as error:
        raise ValueError("Selected JAR has invalid version metadata; choose an explicit --jar if inspecting an old file") from error
    if actual != version or (require_manifest and ("Implementation-Version: " + version).encode("utf8") not in manifest):
        raise ValueError("Selected JAR machine version does not match the requested identity")


def _build_source(root):
    # This is an observation of the checkout, not a promise a dirty build can
    # be reconstructed from HEAD. Do not enumerate unrelated untracked files.
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("GIT_")}
    env.update(GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0",
               GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
    def git(*args):
        return subprocess.check_output(["git", "-c", "core.fsmonitor=false", "-C", str(root), *args],
                                       env=env, stderr=subprocess.DEVNULL)
    try:
        commit = git("rev-parse", "HEAD").decode("ascii").strip()
        diff = git("diff", "--binary", "--no-ext-diff", "--no-textconv", "HEAD", "--")
        untracked = git("ls-files", "--others", "--exclude-standard", "-z", "--", "src", "assets", "template", "gradle")
        return {"commit": commit, "dirty": bool(diff or untracked),
                "trackedDiffSha256": hashlib.sha256(diff).hexdigest()}
    except (OSError, subprocess.CalledProcessError):
        return {"commit": None, "dirty": None}


def _build_artifact(root):
    from tools import gradle_bootstrap
    from tools.version import internal_version
    root = Path(root).resolve()
    base = gradle_bootstrap.workspace(root)
    result = Path(tempfile.mkdtemp(prefix="built-", dir=base / "results"))
    source = json.loads((root / "mcmod.info").read_bytes())
    version = internal_version(source[0]["version"])
    before = _build_source(root)
    gradle_bootstrap.local_gradle(root, "assemble", result=result)
    path = result / ("GTNH-ClientTweaks-" + version + ".jar")
    digest_path = result / (path.stem + ".sha256")
    for p in (path, digest_path):
        if not _plain_entry(_backup_io_path(p), stat.S_ISREG) or p.resolve() != p or _backup_io_path(p).stat().st_nlink != 1:
            raise ValueError("Unexpected linked or replaced explicit build output")
    validate_jar(path)
    require_machine_version(path, version, require_manifest=True)
    source[0]["version"] = version
    with zipfile.ZipFile(_backup_io_path(path)) as jar:
        actual = json.loads(jar.read("mcmod.info"))
        if json.dumps(source, sort_keys=True) != json.dumps(actual, sort_keys=True):
            raise ValueError("Package metadata differs from the expected source")
    size, sha = sha256_file(path)
    if digest_path.read_text("ascii").strip().upper() != sha:
        raise ValueError("Retained test package differs from its Gradle output")
    if before != _build_source(root):
        raise ValueError("Checkout changed during explicit build")
    with (result / (path.stem + "-source.json")).open("x", encoding="utf8") as out:
        json.dump({"source": before, "artifact": path.name, "sha256": sha, "size": size}, out, indent=2)
        out.write("\n")
    # The verified SHA is the expected install digest even if the file later changes.
    return path, size, sha


def resolve_jar(root=ROOT, jar_arg=None, version_arg=None, run_build=False):
    root = Path(root)
    if sum(bool(x) for x in (jar_arg, version_arg, run_build)) != 1:
        raise ValueError("Choose exactly one of --build, --jar or --version; no implicit old JAR selection")
    if run_build:
        return _build_artifact(root)[0]
    if jar_arg:
        jar_path = _resolve_path(jar_arg, root)
        if not _backup_io_path(jar_path).is_file():
            raise ValueError(f"JAR file does not exist: {jar_path}")
        return jar_path
    from tools.version import parse_version
    version = version_arg
    parsed = parse_version(version, allow_dev=False)
    if parsed is None and not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Development or ambiguous JAR aliases require an explicit --jar path")
    jar_path = root / "build" / f"GTNH-ClientTweaks-{version}.jar"
    if not _backup_io_path(jar_path).is_file():
        raise ValueError(f"Built JAR not found: {jar_path} (choose an exact --jar or --build)")
    require_machine_version(jar_path, version)
    return jar_path


def sha256_file(path):
    digest = hashlib.sha256()
    size = 0
    with _backup_io_path(Path(path)).open("rb") as handle:
        while True:
            chunk = handle.read(65536)
            if not chunk:
                break
            digest.update(chunk)
            size += len(chunk)
    return size, digest.hexdigest().upper()


def validate_jar(path, check_name=True):
    path = Path(path)
    if check_name and not re.fullmatch(r"GTNH-ClientTweaks-[^/\\\\]+\.jar", path.name, re.IGNORECASE):
        raise ValueError(f"Expected a GTNH-ClientTweaks versioned JAR: {path}")
    try:
        with zipfile.ZipFile(_backup_io_path(path)) as jar:
            manifest = jar.read("META-INF/MANIFEST.MF").splitlines()
            metadata = json.loads(jar.read("mcmod.info"))
            if (b"FMLCorePlugin: gtnhclienttweaks.Plugin" not in manifest
                    or not isinstance(metadata, list)
                    or not any(isinstance(mod, dict) and mod.get("modid") == "gtnhclienttweaks"
                               for mod in metadata)
                    or any(jar.read(name)[:4] != bytes.fromhex("cafebabe") for name in
                           ("gtnhclienttweaks/Plugin.class", "gtnhclienttweaks/ClientTweaks.class"))
                    or jar.testzip() is not None):
                raise ValueError("Unexpected ClientTweaks metadata or damaged ZIP contents")
    except (KeyError, ValueError, OSError, RuntimeError, zipfile.BadZipFile) as exc:
        raise ValueError(f"Invalid ClientTweaks JAR {path}: {exc}") from exc


def ensure_stopped(instance):
    pids = find_running_pids([instance], list_java_processes()).get(instance["dir"])
    if pids:
        raise RuntimeError(f"Target instance {instance['name']} is running "
                           f"(PID {', '.join(map(str, pids))}). Close the game before installing.")


def _plain_entry(path, kind):
    info = path.lstat()
    reparse = getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
    return kind(info.st_mode) and not reparse


def _backup_io_path(path):
    from tools.test_environment import windows_io_path
    return windows_io_path(path)


def _retain_install_backups(backup, digest):
    # Only successful installs publish a digest. Leave interrupted and older recovery folders alone.
    backup = _backup_io_path(backup)
    verified = backup.with_suffix("." + digest + ".bak")
    if os.path.lexists(verified):
        return
    backup.rename(verified)
    mods = verified.parent.parent
    now = verified.parent.stat().st_mtime_ns
    candidates = []
    for folder in mods.glob(".clienttweaks-install-*"):
        if not re.fullmatch(r"\.clienttweaks-install-[a-z0-9_]{8}", folder.name):
            continue
        if not _plain_entry(folder, stat.S_ISDIR):
            continue
        entries = list(folder.iterdir())
        if len(entries) != 1:
            continue
        path = entries[0]
        match = re.fullmatch(r"GTNH-ClientTweaks-[\w.-]+\.jar\.([A-F0-9]{64})\.bak", path.name)
        stamp = folder.stat().st_mtime_ns
        if not match or stamp > now or not _plain_entry(path, stat.S_ISREG):
            continue
        if sha256_file(path)[1] != match[1]:
            continue
        try:
            validate_jar(path, check_name=False)
        except ValueError:
            continue
        candidates.append((stamp, path, match[1]))
    candidates.sort(reverse=True)
    for stamp, path, expected in candidates[3:]:
        if stamp >= candidates[2][0]:
            continue
        folder = path.parent
        if (_plain_entry(folder, stat.S_ISDIR) and folder.stat().st_mtime_ns == stamp
                and list(folder.iterdir()) == [path] and _plain_entry(path, stat.S_ISREG)
                and sha256_file(path)[1] == expected):
            path.unlink()
            folder.rmdir()


def install_to_instance(jar_path, jar_size, jar_sha256, instance, before_replace=None):
    jar_path = Path(jar_path)
    validate_jar(jar_path)
    mods_dir = Path(instance["mods_dir"])
    existing = _find_clienttweaks_files(mods_dir)
    unexpected = [p for p in existing
                  if not (p.name.lower().startswith("gtnh-clienttweaks-") and p.suffix.lower() == ".jar")]
    if unexpected:
        names = ", ".join(p.name for p in unexpected)
        raise ValueError(
            f"Unexpected ClientTweaks file(s) in {mods_dir}: {names}. Remove or inspect manually before installing."
        )

    dest = mods_dir / jar_path.name
    expected = (jar_size, jar_sha256)
    result = {"instance": instance, "dest": dest, "removed": [], "size": jar_size,
              "sha256": jar_sha256, "backup": None, "unchanged": False}
    if len(existing) > 1:
        raise ValueError(f"Multiple ClientTweaks JARs in {mods_dir}; keep only the active version before installing.")
    if existing == [dest] and sha256_file(dest) == expected:
        return dict(result, unchanged=True)
    if _backup_io_path(_backup_io_path(jar_path).resolve()) == _backup_io_path(_backup_io_path(dest).resolve()):
        raise RuntimeError(f"Cannot confirm unique, unchanged JAR at {dest}")
    old = existing[0] if existing else None
    # A hard-link anchor identifies the actual file, not just its name or hash.
    # Public names are never overwritten. Acquiring a file into our private
    # directory lets us check what was actually moved before removing it.
    recovery = mods_dir / Path(tempfile.mkdtemp(prefix=".clienttweaks-install-", dir=_backup_io_path(mods_dir))).name
    staged = _backup_io_path(recovery / "incoming.tmp")
    anchor = _backup_io_path(recovery / "original.anchor")
    held = _backup_io_path(recovery / "original.held")
    rejected = _backup_io_path(recovery / "rejected.held")
    backup = recovery / (old.name + ".bak") if old is not None else None
    target = _backup_io_path(dest)
    original = _backup_io_path(old) if old is not None else None
    keep_recovery = False
    acquired = published = False

    def owned(path, proof):
        try:
            return _plain_entry(path, stat.S_ISREG) and path.samefile(proof)
        except FileNotFoundError:
            return False

    def put_back(path, name, *, retire):
        # If the name is occupied, retain the acquired file for manual recovery.
        # Never retire a foreign private link: even a successfully restored
        # public name can be replaced again before private cleanup.
        if not _plain_entry(path, stat.S_ISREG):
            raise RuntimeError(f"Unexpected file retained at {path}")
        os.link(path, name)
        if retire:
            path.unlink()

    try:
        if old is not None:
            original_info = original.lstat()
            if not _plain_entry(original, stat.S_ISREG):
                raise RuntimeError(f"Not a regular ClientTweaks JAR: {old}")
            os.link(original, anchor)
            if not os.path.samestat(original_info, anchor.stat()) or not owned(original, anchor):
                raise RuntimeError(f"ClientTweaks files changed during staging in {mods_dir}")
            shutil.copy2(anchor, _backup_io_path(backup))
            prior = sha256_file(backup)
            if not owned(original, anchor) or prior != sha256_file(original):
                raise RuntimeError(f"Backup SHA-256 mismatch: {old}")
        shutil.copy2(_backup_io_path(jar_path), staged)
        if sha256_file(staged) != expected:
            raise RuntimeError(f"Staged JAR SHA-256 mismatch: {jar_path}")
        validate_jar(staged, check_name=False)
        if before_replace:
            before_replace(instance)
        if (_find_clienttweaks_files(mods_dir) != existing
                or (old is not None and (not owned(original, anchor) or sha256_file(original) != prior))):
            raise RuntimeError(f"ClientTweaks files changed during staging in {mods_dir}")

        # From this point an interruption can leave a brief gap with no active
        # JAR; keep the verified backup and the actual original until success.
        keep_recovery = backup is not None
        if old is not None:
            os.rename(original, held)
            acquired = True
            if not owned(held, anchor) or sha256_file(held) != prior:
                raise RuntimeError("Original JAR changed during acquisition")

        # Same-volume hard-link publication fails atomically if target exists,
        # including on POSIX; do not fall back to replace or copy-over.
        os.link(staged, target)
        published = True
        if (_find_clienttweaks_files(mods_dir) != [dest]
                or not owned(target, staged) or sha256_file(dest) != expected):
            raise RuntimeError(f"Installed JAR verification failed in {mods_dir}")
    except BaseException as error:
        if acquired or published:
            keep_recovery = True
            try:
                if published:
                    # The public name may now refer to a different file. Move
                    # into the private directory, then compare actual identity.
                    try:
                        os.rename(target, rejected)
                    except FileNotFoundError:
                        pass
                    else:
                        if not owned(rejected, staged) or sha256_file(rejected) != expected:
                            put_back(rejected, target, retire=False)
                            raise RuntimeError("A different file occupies the installed name")
                        rejected.unlink()
                if acquired:
                    if not owned(held, anchor) or sha256_file(held) != prior:
                        put_back(held, original, retire=False)
                        raise RuntimeError("A different or modified file was acquired; inspect recovery materials")
                    if _find_clienttweaks_files(mods_dir):
                        raise RuntimeError("ClientTweaks names are occupied; automatic recovery stopped")
                    put_back(held, original, retire=True)
                keep_recovery = backup is not None
                if keep_recovery:
                    anchor.unlink()
                    staged.unlink()
            except (OSError, RuntimeError) as rollback_error:
                raise RuntimeError(f"Install failed ({error}); automatic recovery stopped ({rollback_error}). "
                                   f"Inspect active files and recovery directory before manually restoring: {recovery}") from error
        if keep_recovery:
            print(f"Install failed; retained recovery files: {recovery}", file=sys.stderr)
        raise
    finally:
        # Do not remove a recovery directory after an unresolved conflict.
        # Only the private known transaction paths are cleaned on success.
        if not keep_recovery:
            shutil.rmtree(_backup_io_path(recovery), ignore_errors=True)

    if backup is not None:
        try:
            held.unlink()
            anchor.unlink()
            staged.unlink()
            _retain_install_backups(backup, prior[1])
        except (OSError, ValueError) as error:
            print(f"Installed successfully, backup cleanup skipped: {error}", file=sys.stderr)
    return dict(result, removed=[old.name] if old is not None else [],
                backup=recovery if keep_recovery else None)


def _print_instance_list(instances, running):
    if not instances:
        print("No PrismLauncher / MultiMC instances found.")
        return
    for inst in instances:
        pids = running.get(inst["dir"])
        state = f"RUNNING pid={','.join(map(str, pids))}" if pids else "stopped"
        mods = ", ".join(inst["existing"]) if inst["existing"] else "(not installed)"
        print(f"{inst['name']:10s} | {inst['dir_name']} | {state} | {mods}")


def build_parser():
    parser = argparse.ArgumentParser(
        description="Install built GTNH-ClientTweaks JAR into local PrismLauncher / MultiMC instance(s)."
    )
    parser.add_argument(
        "targets",
        nargs="*",
        help="Target instance selector(s), e.g. 293, GTNH293, 2.9.3, or instance folder name",
    )
    parser.add_argument("--list", action="store_true", help="List discovered instances, running status, and installed JARs")
    artifact = parser.add_mutually_exclusive_group()
    artifact.add_argument("--build", action="store_true", help="Build with Gradle and install only this call's verified artifact")
    artifact.add_argument("--jar", help="Explicit exact JAR path (including Gradle candidates and historical dev JARs)")
    artifact.add_argument("--version", help="Explicit non-dev version in the historical build directory")
    parser.add_argument("--instances-dir", help="Override instances directory (defaults to GTNH_INSTANCES)")
    return parser


def main(argv=None):
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.list and not args.targets:
        parser.error("Provide at least one target instance (e.g. 293) or --list.")

    if not args.list and not (args.build or args.jar or args.version):
        parser.error("Choose --build or --jar (or an explicit non-dev --version) before selecting instances.")

    instances_dir = resolve_instances_dir(args.instances_dir, root=ROOT)
    instances = discover_instances(instances_dir)

    if args.list:
        running = find_running_pids(instances, list_java_processes())
        _print_instance_list(instances, running)
        return 0

    selected = []
    seen_dirs = set()
    for query in args.targets:
        inst = match_instance(instances, query)
        if inst["dir"] not in seen_dirs:
            seen_dirs.add(inst["dir"])
            selected.append(inst)

    running = find_running_pids(selected, list_java_processes())
    if running:
        for inst in selected:
            pids = running.get(inst["dir"])
            if pids:
                print(
                    f"ERROR: Target instance {inst['name']} ({inst['dir_name']}) is running "
                    f"(PID {', '.join(map(str, pids))}). Close the game before installing.",
                    file=sys.stderr,
                )
        return 1

    if args.build:
        jar_path, jar_size, jar_sha256 = _build_artifact(ROOT)
    else:
        jar_path = resolve_jar(root=ROOT, jar_arg=args.jar, version_arg=args.version)
        jar_size, jar_sha256 = sha256_file(jar_path)
    for inst in selected:
        result = install_to_instance(jar_path, jar_size, jar_sha256, inst, ensure_stopped)
        if result["unchanged"]:
            print(f"Already installed: {result['dest'].name} -> {inst['name']}")
            continue
        replaced = ", ".join(result["removed"]) if result["removed"] else "(fresh install)"
        print(
            f"Installed {result['dest'].name} -> {inst['name']} ({inst['dir_name']})\n"
            f"  mods: {inst['mods_dir']}\n"
            f"  replaced: {replaced}\n"
            f"  size: {result['size']} B | sha256: {result['sha256']} (unique)"
        )
        if result["backup"]:
            print(f"  recovery backups: {result['backup']}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, RuntimeError, OSError, subprocess.CalledProcessError) as err:
        print(f"ERROR: {err}", file=sys.stderr)
        raise SystemExit(1)
