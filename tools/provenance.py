"""Local internal-build provenance. No network, Git writes, installation or publication."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import uuid
import zipfile

from tools.release_identity import identity_from_item
from tools.version import parse_version
from tools.test_environment import windows_io_path as _io

SCHEMA = 1
MARKER = b"GTNH-ClientTweaks Gradle 4A output v1\n"
HEX = re.compile("[0-9a-f]{64}")
OID = re.compile("(?:[0-9a-f]{40}|[0-9a-f]{64})")
NAME = re.compile("[A-Za-z0-9_.:+/-]{1,240}")
# Exactly the production B recipe at this stage, not tests, README or docs.
RECIPE = (
    "mcmod.info", "LICENSE", "build.gradle", "settings.gradle", "gradle.properties",
    "gradlew", "gradlew.bat", "tools/gradle4a.py", "template/CraftingStationGui.java",
    "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties", "gradle.lockfile",
)


def canonical(value):
    return json.dumps(value, ensure_ascii=True, separators=(",", ":"), sort_keys=True).encode("utf-8")


def sha_bytes(raw):
    return hashlib.sha256(raw).hexdigest()


def _plain(path, directory=False):
    path = Path(os.path.abspath(path))
    physical = _io(path)
    s = physical.lstat()
    if ((not (stat.S_ISDIR(s.st_mode) if directory else stat.S_ISREG(s.st_mode)))
            or getattr(s, "st_file_attributes", 0) & 0x400 or _io(physical.resolve(strict=True)) != physical):
        raise ValueError("Not a plain local file/directory")
    return path


def file_info(path):
    path = _plain(path)
    physical = _io(path)
    first = physical.stat()
    h = hashlib.sha256()
    with physical.open("rb") as f:
        for block in iter(lambda: f.read(1024 * 1024), b""):
            h.update(block)
    second = physical.stat()
    if (first.st_dev, first.st_ino, first.st_size, first.st_mtime_ns) != (
            second.st_dev, second.st_ino, second.st_size, second.st_mtime_ns):
        raise ValueError("Input file changed while being hashed")
    return {"sha256": h.hexdigest(), "size": second.st_size}


def _walk(base, suffixes):
    # A dedicated source/configuration tree only; never enumerate build/deps/instances.
    base = _plain(base, True)
    physical = _io(base)
    for current, dirs, files in os.walk(physical, followlinks=False):
        here = base / Path(current).relative_to(physical)
        for name in dirs:
            _plain(here / name, True)
        for name in files:
            path = here / name
            if suffixes is None or path.suffix in suffixes:
                yield _plain(path)


def production_snapshot(root):
    root = _plain(root, True)
    files, missing = set(), []
    for name in RECIPE:
        p = root / name
        if os.path.lexists(_io(p)):
            files.add(_plain(p))
        else:
            missing.append(name)
    for name, suffixes in (("src", {".java"}), ("assets", {".json", ".lang", ".properties"}),
                           ("gradle", None)):
        directory = root / name
        if not _io(directory).exists():
            missing.append(name)
            continue
        selected = list(_walk(directory, suffixes))
        if not selected:
            missing.append(name)
        files.update(selected)
    rows = [{"path": p.relative_to(root).as_posix(), **file_info(p)} for p in sorted(files)]
    return {"sha256": sha_bytes(canonical(rows)), "count": len(rows),
            "complete": not missing, "missing": sorted(missing)}


def _git(root, *args, optional=False):
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("GIT_")}
    env.update(GIT_OPTIONAL_LOCKS="0", GIT_NO_LAZY_FETCH="1", GIT_NO_REPLACE_OBJECTS="1",
               GIT_TERMINAL_PROMPT="0", GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
    try:
        r = subprocess.run(["git", "-c", "core.longpaths=true", "-c", "core.fsmonitor=false", "-c", "core.untrackedCache=false",
                            "-C", str(root), *args], env=env, capture_output=True, check=False)
    except OSError:
        if optional:
            return None
        raise
    if r.returncode:
        if optional:
            return None
        raise ValueError("Local Git source evidence unavailable")
    return r.stdout


def _oid(root, ref):
    raw = _git(root, "rev-parse", "--verify", ref, optional=True)
    val = raw.decode("ascii", errors="replace").strip() if raw is not None else ""
    return val if OID.fullmatch(val) else None


def _ancestor(root, parent, child):
    return _git(root, "merge-base", "--is-ancestor", parent, child, optional=True) is not None


def _cached_base(root, head, track, shallow):
    if shallow:
        return {"status": "unknown", "reason": "shallow local Git history"}
    pages = _oid(root, "refs/remotes/origin/gh-pages^{commit}")
    public_source = _oid(root, f"refs/remotes/origin/{track}^{{commit}}")
    if not pages or not public_source:
        return {"status": "unknown", "reason": "cached publication refs unavailable"}
    raw = _git(root, "show", f"{pages}:update/{track}/v1.json", optional=True)
    if raw is None:
        return {"status": "unknown", "reason": "cached publication manifest unavailable"}
    try:
        manifest = json.loads(raw)
        stable = parse_version(manifest.get("version"), allow_dev=False)
        if (type(manifest.get("schemaVersion")) is not int or manifest["schemaVersion"] != 1
                or stable is None or stable[0] != track or stable[2] != "stable"
                or manifest.get("track") != track):
            raise ValueError("invalid stable publication")
        item = manifest
        if manifest.get("prerelease") is not None:
            item = manifest["prerelease"]
            parsed = parse_version(item.get("version"), allow_dev=False)
            if (type(item.get("schemaVersion")) is not int or item["schemaVersion"] != 1
                    or item.get("track") != track or parsed is None or parsed[0] != track
                    or parsed[2] == "stable" or parsed[3] <= stable[3]):
                raise ValueError("invalid preview publication")
        identity = identity_from_item(item)
        if (not isinstance(item.get("sha256"), str) or not HEX.fullmatch(item["sha256"].lower())
                or type(item.get("size")) is not int or item["size"] <= 0):
            raise ValueError("invalid artifact identity")
        tag = "refs/tags/" + identity.tag
        commit = _oid(root, tag + "^{commit}")
        if not commit or not _ancestor(root, commit, head) or not _ancestor(root, commit, public_source):
            return {"status": "unknown", "reason": "cached publication tag unavailable or not ancestral"}
        mcmod = _git(root, "show", commit + ":mcmod.info", optional=True)
        if mcmod is None or json.loads(mcmod)[0]["version"] != item["version"]:
            raise ValueError("tag machine version mismatch")
        counts = _git(root, "rev-list", "--count", commit + ".." + head, optional=True)
        distance = int(counts.strip()) if counts is not None else None
        return {"status": "cached-local-evidence", "version": item["version"],
                "tag": identity.tag, "commit": commit, "pagesCommit": pages,
                "artifactSha256": item["sha256"].lower(), "distance": distance}
    except (ValueError, TypeError, KeyError, AttributeError, IndexError):
        return {"status": "unknown", "reason": "cached publication evidence is inconsistent"}


def snapshot(root):
    root = _plain(root, True)
    version = json.loads(_io(_plain(root / "mcmod.info")).read_bytes())[0]["version"]
    parsed = parse_version(version)
    if parsed is None or parsed[2] != "dev":
        raise ValueError("Internal candidate requires a valid dev machine version")
    track = parsed[0]
    source = {"kind": "unknown", "reason": "no local Git root"}
    base = {"status": "unknown", "reason": "no local Git root"}
    top = _git(root, "rev-parse", "--show-toplevel", optional=True)
    if top is not None:
        reported = _io(Path(os.fsdecode(top).strip())).resolve()
        if _io(reported) == _io(root):
            head = _oid(root, "HEAD^{commit}")
            tree = _oid(root, "HEAD^{tree}")
            shallow_raw = _git(root, "rev-parse", "--is-shallow-repository", optional=True)
            status = _git(root, "status", "--porcelain=v1", "-z", "--untracked-files=all", optional=True)
            if head and tree and shallow_raw is not None and status is not None:
                shallow = shallow_raw.strip() == b"true"
                source = {"kind": "git", "commit": head, "tree": tree, "dirty": bool(status),
                          "statusSha256": sha_bytes(status), "shallow": shallow}
                base = _cached_base(root, head, track, shallow)
            else:
                source["reason"] = "local Git source evidence incomplete"
                base["reason"] = source["reason"]
    display = track + "-dev-" + ("g" + source["commit"][:12] if source["kind"] == "git" else "unknown")
    if source.get("dirty"):
        display += "+dirty"
    shown_base = base.get("version", "unknown")
    if shown_base.startswith(track + "-"):
        shown_base = shown_base[len(track) + 1:]
    display += " (base " + shown_base + ")"
    return {"schemaVersion": SCHEMA, "track": track, "machineVersion": version,
            "display": display, "source": source, "base": base, "production": production_snapshot(root)}


def actual_input_evidence(value):
    """Normalize compiler evidence emitted by the actual Gradle production tasks.

    Schema: {compilerRuntime, compilerVendor, files:[{role,name,sha256,size},...]};
    file names are semantic identities, not filesystem paths. List order is
    retained because actual classpath precedence is part of production input.
    """
    if value is None:
        return {"complete": False, "reason": "actual compiler/dependency evidence unavailable"}
    if not isinstance(value, dict) or set(value) != {"compilerRuntime", "compilerVendor", "files"}:
        raise ValueError("Unexpected actual compiler input evidence fields")
    runtime, vendor = value["compilerRuntime"], value["compilerVendor"]
    text = re.compile("[A-Za-z0-9_.+ ()-]{1,100}")
    if not isinstance(runtime, str) or not text.fullmatch(runtime) or not isinstance(vendor, str) or not text.fullmatch(vendor):
        raise ValueError("Invalid compiler runtime/vendor evidence")
    files = value["files"]
    if not isinstance(files, list):
        raise ValueError("Expected compiler evidence file list")
    result, ids = [], set()
    for item in files:
        if not isinstance(item, dict) or set(item) != {"role", "name", "sha256", "size"}:
            raise ValueError("Invalid compiler input row")
        role, name, digest, size = item["role"], item["name"], item["sha256"], item["size"]
        if (role not in ("srg", "patched", "dep", "jdk:javac", "jdk:release", "jdk:modules", "jdk:ctsym")
                or not isinstance(name, str) or not NAME.fullmatch(name)
                or "/" in name or chr(92) in name or (role, name) in ids
                or not isinstance(digest, str) or not HEX.fullmatch(digest.lower())
                or type(size) is not int or size <= 0):
            raise ValueError("Invalid/duplicate compiler input identity")
        ids.add((role, name))
        result.append({"role": role, "name": name, "sha256": digest.lower(), "size": size})
    roles = [item["role"] for item in result]
    # This version of route B has exactly ten explicitly declared production dependencies.
    # A future dependency-layout change must update the evidence contract alongside the recipe.
    complete = (roles[:2] == ["srg", "patched"] and roles[2:12] == ["dep"] * 10
                and sorted(roles[12:]) == ["jdk:ctsym", "jdk:javac", "jdk:modules", "jdk:release"])
    exact = {"compilerRuntime": runtime, "compilerVendor": vendor, "files": result}
    return {"complete": complete, "sha256": sha_bytes(canonical(exact)), **exact}


def _directory(path):
    if os.path.lexists(_io(path)):
        return _plain(path, True)
    _io(path).mkdir()
    return _plain(path, True)


def _owned_base(root):
    root = _plain(root, True)
    base = _plain(root / "build/gradle-4a", True)
    marker = _plain(base / "owner")
    if _io(marker).read_bytes() != MARKER:
        raise ValueError("Unexpected Gradle workspace owner")
    return base


def _validate_candidate(artifact, version, root):
    parsed = parse_version(version)
    if parsed is None or parsed[2] != "dev":
        raise ValueError("Internal candidate requires a valid dev machine version")
    before = file_info(artifact)
    with zipfile.ZipFile(_io(artifact)) as z:
        if z.namelist().count("mcmod.info") != 1 or z.testzip() is not None:
            raise ValueError("Candidate JAR is invalid")
        raw = z.read("mcmod.info")
        if raw != _io(_plain(root / "mcmod.info")).read_bytes() or json.loads(raw)[0]["version"] != version:
            raise ValueError("Actual JAR metadata is not the observed source machine version")
    if before != file_info(artifact):
        raise ValueError("Candidate changed during verification")
    return before


def _keep_artifact(root, base, artifact, actual):
    # Immutable-by-convention, content-addressed local copies; never overwrite or link a mutable output.
    store = _directory(base / "artifacts")
    folder = _directory(store / actual["sha256"])
    destination = folder / artifact.name
    if os.path.lexists(_io(destination)):
        if _io(_plain(destination)).stat().st_nlink != 1 or file_info(destination) != actual:
            raise ValueError("Content-addressed artifact path is occupied by different or linked bytes")
    else:
        # Exclusive creation is the cross-platform no-overwrite guard. A failed partial write is rejected
        # on the next run, not silently replaced. No receipt will be created until its bytes verify.
        with _io(artifact).open("rb") as inp, _io(destination).open("xb") as out:
            shutil.copyfileobj(inp, out)
            out.flush()
            os.fsync(out.fileno())
        if file_info(destination) != actual:
            raise ValueError("Retained artifact copy failed SHA-256 verification")
    return {"path": destination.relative_to(root).as_posix(), **actual}


def _save_receipt(base, value):
    directory = _directory(base / "receipts")
    run_id = uuid.uuid4().hex
    value = {**value, "runId": run_id}
    path = directory / (run_id + ".json")
    with _io(path).open("x", encoding="utf-8", newline="\n") as out:
        json.dump(value, out, indent=2, sort_keys=True)
        out.write("\n")
        out.flush()
        os.fsync(out.fileno())
    return path, value


def record_artifact(root, receipt_dir, artifact, before, after, actual_inputs=None):
    """Return (immutable receipt path, receipt); the source/recipe must be observed stable."""
    root = _plain(root, True)
    base = _owned_base(root)
    if Path(os.path.abspath(receipt_dir)) != base / "receipts":
        raise ValueError("Receipt output must be in the dedicated workspace")
    artifact = _plain(artifact)
    if not artifact.is_relative_to(base / "project") or artifact.suffix != ".jar":
        raise ValueError("Only a B project output can be recorded")
    if before != after:
        raise ValueError("Observed source or production inputs changed during the build")
    if after.get("schemaVersion") != SCHEMA:
        raise ValueError("Unsupported provenance schema")
    if artifact.name != "GTNH-ClientTweaks-" + after["machineVersion"] + ".jar":
        raise ValueError("Candidate must use its actual machine version file name")
    observed = _validate_candidate(artifact, after["machineVersion"], root)
    captured = actual_input_evidence(actual_inputs)
    retained = _keep_artifact(root, base, artifact, observed)
    return _save_receipt(base, {"schemaVersion": SCHEMA, "kind": "built",
                              "source": after, "actualCompilerInputs": captured, "artifact": retained})


def verify_receipt(root, receipt):
    root = _plain(root, True)
    base = _owned_base(root)
    receipt = _plain(receipt)
    if receipt.parent != base / "receipts" or receipt.suffix != ".json" or _io(receipt).stat().st_nlink != 1:
        raise ValueError("Receipt is not from this dedicated workspace")
    data = json.loads(_io(receipt).read_bytes())
    if data.get("schemaVersion") != SCHEMA or data.get("runId") != receipt.stem:
        raise ValueError("Unrecognized receipt")
    if data.get("kind") not in ("built", "reused"):
        raise ValueError("Unrecognized receipt kind")
    parsed = parse_version(data["source"]["machineVersion"])
    if parsed is None or parsed[2] != "dev":
        raise ValueError("Receipt is not for an internal development version")
    artifact = data["artifact"]
    digest = artifact["sha256"]
    if not isinstance(digest, str) or not HEX.fullmatch(digest):
        raise ValueError("Invalid receipt artifact digest")
    location = Path(os.path.abspath(root / artifact["path"]))
    if location.parent != base / "artifacts" / digest:
        raise ValueError("Receipt artifact location/identity is invalid")
    if _io(_plain(location)).stat().st_nlink != 1 or file_info(location) != {"sha256": digest, "size": artifact["size"]}:
        raise ValueError("Retained artifact differs from receipt")
    return data


def record_reuse(root, original_receipt, current, actual_inputs):
    """Explicit reuse only: never rename a previous artifact as a new-source build."""
    root = _plain(root, True)
    base = _owned_base(root)
    previous = verify_receipt(root, original_receipt)
    source = previous["source"]
    captured = actual_input_evidence(actual_inputs)
    if current != snapshot(root):
        raise ValueError("Current reuse observation is stale")
    # Reuse is an internal observation of the same verified bytes, not a fresh
    # release candidate. Keep the original identity even if Git is dirty or absent.
    if (not source["production"]["complete"] or not current["production"]["complete"]
            or source["production"] != current["production"]
            or not captured["complete"] or captured != previous["actualCompilerInputs"]):
        raise ValueError("No proof of equal complete production and compiler inputs; rebuild or retain old identity")
    # Identical observed source/input/artifact already has evidence. The caller's
    # current run status records reuse; do not manufacture another immutable file.
    if previous.get("currentReview", source) == current:
        return Path(original_receipt), previous
    # Preserve source and actual bytes. The new observation is only a review/reuse point.
    return _save_receipt(base, {"schemaVersion": SCHEMA, "kind": "reused", "source": source,
                  "currentReview": current, "originalReceipt": previous.get("originalReceipt", previous["runId"]),
                  "actualCompilerInputs": captured, "artifact": previous["artifact"]})



def reuse_candidate(root, candidate, current, actual_inputs):
    """If Gradle did not produce an artifact this run, return only a verified retained copy.

    Match the scratch file bytes, complete production/actual inputs, and any prior
    receipt which explicitly binds those same bytes to an observed build. Never
    infer that the current commit produced a file just because its task succeeded.
    """
    root = _plain(root, True)
    base = _owned_base(root)
    candidate = _plain(candidate)
    if (not candidate.is_relative_to(base / "project")
            or candidate.name != "GTNH-ClientTweaks-" + current["machineVersion"] + ".jar"):
        raise ValueError("Unexpected up-to-date candidate path")
    artifact = _validate_candidate(candidate, current["machineVersion"], root)
    receipts = base / "receipts"
    if not _io(receipts).exists():
        raise ValueError("No prior artifact receipt; clean/rebuild B before recording provenance")
    receipts = _plain(receipts, True)
    captured = actual_input_evidence(actual_inputs)
    # Only browse this task's receipt directory; never search for old jars elsewhere.
    for entry in sorted(_io(receipts).glob("*.json")):
        path = receipts / entry.name
        try:
            data = json.loads(_io(_plain(path)).read_bytes())
            if (data.get("kind") != "built" or data.get("artifact", {}).get("sha256") != artifact["sha256"]
                    or data.get("source", {}).get("production") != current["production"]
                    or data.get("actualCompilerInputs") != captured):
                continue
            return record_reuse(root, path, current, actual_inputs)
        except (ValueError, OSError, KeyError, TypeError, AttributeError):
            continue
    raise ValueError("No matching complete retained artifact receipt; clean/rebuild B instead of relabeling")
