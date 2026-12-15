"""Fast local installer for GTNH-ClientTweaks into PrismLauncher / MultiMC instances."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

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

    asm = env.get("GTNH_ASM") or settings.get("GTNH_ASM")
    if asm:
        asm_path = _resolve_path(asm, root)
        for parent in (asm_path, *asm_path.parents):
            candidate = parent / "instances"
            if candidate.is_dir():
                return candidate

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


def _find_clienttweaks_files(mods_dir):
    return sorted(
        (p for p in Path(mods_dir).iterdir() if p.is_file() and "clienttweaks" in p.name.lower()),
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


def resolve_jar(root=ROOT, jar_arg=None, version_arg=None, run_build=False):
    root = Path(root)
    if run_build:
        subprocess.run([sys.executable, str(root / "build.py")], cwd=root, check=True)
    if jar_arg:
        jar_path = _resolve_path(jar_arg, root)
        if not jar_path.is_file():
            raise ValueError(f"JAR file does not exist: {jar_path}")
        return jar_path
    version = version_arg or json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["version"]
    jar_path = root / "build" / f"GTNH-ClientTweaks-{version}.jar"
    if not jar_path.is_file():
        raise ValueError(f"Built JAR not found: {jar_path} (run with --build first)")
    return jar_path


def find_newer_sources(root, jar_path):
    root = Path(root)
    jar_mtime = Path(jar_path).stat().st_mtime
    candidates = [root / "mcmod.info"]
    for folder, pattern in (("src", "*.java"), ("template", "*.java"), ("assets", "*")):
        base = root / folder
        if base.is_dir():
            candidates.extend(p for p in base.rglob(pattern) if p.is_file())
    newer = []
    for path in candidates:
        if path.is_file() and path.stat().st_mtime > jar_mtime:
            newer.append(path.relative_to(root).as_posix())
    return sorted(newer)


def sha256_file(path):
    digest = hashlib.sha256()
    size = 0
    with Path(path).open("rb") as handle:
        while True:
            chunk = handle.read(65536)
            if not chunk:
                break
            digest.update(chunk)
            size += len(chunk)
    return size, digest.hexdigest().upper()


def install_to_instance(jar_path, jar_size, jar_sha256, instance):
    mods_dir = Path(instance["mods_dir"])
    existing = _find_clienttweaks_files(mods_dir)
    removable = [
        p for p in existing
        if p.name.lower().startswith("gtnh-clienttweaks-") and p.name.lower().endswith(".jar")
    ]
    unexpected = [p for p in existing if p not in removable]
    if unexpected:
        names = ", ".join(p.name for p in unexpected)
        raise ValueError(
            f"Unexpected ClientTweaks file(s) in {mods_dir}: {names}. Remove or inspect manually before installing."
        )

    removed = []
    for old in removable:
        try:
            old.unlink()
        except OSError as exc:
            raise RuntimeError(f"Cannot remove {old} (is the game still running?): {exc}") from exc
        removed.append(old.name)

    dest = mods_dir / Path(jar_path).name
    try:
        shutil.copy2(jar_path, dest)
    except OSError as exc:
        raise RuntimeError(f"Failed to copy JAR to {dest}: {exc}") from exc

    after = _find_clienttweaks_files(mods_dir)
    if [p.name for p in after] != [dest.name]:
        names = ", ".join(p.name for p in after)
        raise RuntimeError(f"Unique JAR check failed in {mods_dir}: {names}")

    actual_size, actual_sha256 = sha256_file(dest)
    if (actual_size, actual_sha256) != (jar_size, jar_sha256):
        raise RuntimeError(
            f"SHA-256 mismatch for {dest}: expected {jar_sha256} ({jar_size} B), got {actual_sha256} ({actual_size} B)"
        )

    return {
        "instance": instance,
        "dest": dest,
        "removed": removed,
        "size": actual_size,
        "sha256": actual_sha256,
    }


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
    parser.add_argument("--build", action="store_true", help="Run python build.py before installing")
    parser.add_argument("--jar", help="Explicit JAR path to install (defaults to latest mcmod.info version in build/)")
    parser.add_argument("--version", help="Specific build version in build/GTNH-ClientTweaks-<version>.jar")
    parser.add_argument("--instances-dir", help="Override instances directory (defaults to GTNH_INSTANCES)")
    return parser


def main(argv=None):
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.list and not args.targets:
        parser.error("Provide at least one target instance (e.g. 293) or --list.")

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

    jar_path = resolve_jar(root=ROOT, jar_arg=args.jar, version_arg=args.version, run_build=args.build)
    if not args.build and not args.jar and not args.version:
        newer = find_newer_sources(ROOT, jar_path)
        if newer:
            sample = ", ".join(newer[:3]) + (f" (+{len(newer) - 3} more)" if len(newer) > 3 else "")
            print(f"[WARN] Sources newer than {jar_path.name}: {sample}. Pass --build to rebuild first.")

    jar_size, jar_sha256 = sha256_file(jar_path)
    for inst in selected:
        result = install_to_instance(jar_path, jar_size, jar_sha256, inst)
        replaced = ", ".join(result["removed"]) if result["removed"] else "(fresh install)"
        print(
            f"Installed {result['dest'].name} -> {inst['name']} ({inst['dir_name']})\n"
            f"  mods: {inst['mods_dir']}\n"
            f"  replaced: {replaced}\n"
            f"  size: {result['size']} B | sha256: {result['sha256']} (unique)"
        )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, RuntimeError, subprocess.CalledProcessError) as err:
        print(f"ERROR: {err}", file=sys.stderr)
        raise SystemExit(1)
