"""Local internal-build provenance. No network, Git writes, installation or publication."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import zipfile

from tools.version import parse_version
from tools.test_environment import windows_io_path as _io

SCHEMA = 2
MARKER = b"GTNH-ClientTweaks Gradle output v1\n"
HEX = re.compile("[0-9a-f]{64}")
OID = re.compile("(?:[0-9a-f]{40}|[0-9a-f]{64})")
NAME = re.compile("[A-Za-z0-9_.:+/-]{1,240}")
# Production recipe, not tests, README or docs.
RECIPE = (
    "mcmod.info", "LICENSE", "build.gradle", "settings.gradle", "gradle.properties",
    "gradlew", "gradlew.bat", "tools/gradle_build.py", "tools/gradle_bootstrap.py", "template/CraftingStationGui.java",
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


def _unique_json(raw):
    def pairs(items):
        result = {}
        for key, value in items:
            if key in result:
                raise ValueError("Duplicate JSON key in candidate metadata")
            result[key] = value
        return result
    def invalid_constant(value):
        raise ValueError("Non-finite JSON in candidate metadata")
    return json.loads(raw, object_pairs_hook=pairs, parse_constant=invalid_constant)


def _mcmod(raw):
    data = _unique_json(raw)
    if (not isinstance(data, list) or len(data) != 1 or not isinstance(data[0], dict)
            or parse_version(data[0].get("version")) is None):
        raise ValueError("Invalid mcmod.info version or structure")
    return data


def effective_version(source_version, public_candidate=False):
    parsed = parse_version(source_version)
    if parsed is None:
        raise ValueError("Invalid source machine version")
    if public_candidate:
        if parsed[2] == "dev":
            raise ValueError("Explicit release candidate requires a public source version")
        return source_version
    effective = source_version if parsed[2] == "dev" else source_version + "-dev1"
    if parse_version(effective) is None:
        raise ValueError("Derived internal machine version is invalid")
    return effective


def snapshot(root, public_candidate=False):
    root = _plain(root, True)
    source_version = _mcmod(_io(_plain(root / "mcmod.info")).read_bytes())[0]["version"]
    version = effective_version(source_version, public_candidate)
    source = {"kind": "unknown", "reason": "no local Git root"}
    top = _git(root, "rev-parse", "--show-toplevel", optional=True)
    if top is not None:
        reported = _io(Path(os.fsdecode(top).strip())).resolve()
        if _io(reported) == _io(root):
            head = _oid(root, "HEAD^{commit}")
            tree = _oid(root, "HEAD^{tree}")
            shallow_raw = _git(root, "rev-parse", "--is-shallow-repository", optional=True)
            status = _git(root, "status", "--porcelain=v1", "-z", "--untracked-files=all", optional=True)
            if head and tree and shallow_raw is not None and status is not None:
                source = {"kind": "git", "commit": head, "tree": tree, "dirty": bool(status),
                          "statusSha256": sha_bytes(status), "shallow": shallow_raw.strip() == b"true"}
            else:
                source["reason"] = "local Git source evidence incomplete"
    return {"schemaVersion": SCHEMA, "mode": "public-candidate" if public_candidate else "internal",
            "sourceVersion": source_version, "machineVersion": version,
            "source": source, "production": production_snapshot(root)}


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
    # Preserve the actual compiler classpath's order. Only the two leading
    # mapped inputs and the four toolchain evidence roles are prescribed.
    complete = (roles[:2] == ["srg", "patched"]
                and roles[2:-4] == ["dep"] * len(roles[2:-4])
                and sorted(roles[-4:]) == ["jdk:ctsym", "jdk:javac", "jdk:modules", "jdk:release"]
                and len(roles) >= 7)
    exact = {"compilerRuntime": runtime, "compilerVendor": vendor, "files": result}
    return {"complete": complete, "sha256": sha_bytes(canonical(exact)), **exact}


def _directory(path):
    if os.path.lexists(_io(path)):
        return _plain(path, True)
    _io(path).mkdir()
    return _plain(path, True)


def _owned_base(root):
    root = _plain(root, True)
    base = _plain(root / "build/gradle", True)
    marker = _plain(base / "owner")
    if _io(marker).read_bytes() != MARKER:
        raise ValueError("Unexpected Gradle workspace owner")
    return base


def _manifest(raw):
    # Java Manifest main-section fields use continuation lines beginning with a space.
    # Reject duplicate entries (header names are case-insensitive).
    fields = {}
    last = None
    for line in raw.decode("utf-8").splitlines():
        if line == "":
            break
        if line.startswith(" "):
            if last is None:
                raise ValueError("Invalid Manifest continuation")
            fields[last] += line[1:]
            continue
        key, sep, value = line.partition(": ")
        key = key.lower()
        if not sep or not key or key in fields:
            raise ValueError("Invalid or duplicate Manifest header")
        fields[key] = value
        last = key
    return fields


def _jar_metadata(artifact, version, check_entries=None):
    if artifact.name != "GTNH-ClientTweaks-" + version + ".jar":
        raise ValueError("Candidate must use its actual machine version file name")
    with zipfile.ZipFile(_io(artifact)) as z:
        names = z.namelist()
        if (len(names) != len(set(names)) or names.count("mcmod.info") != 1
                or names.count("META-INF/MANIFEST.MF") != 1 or z.testzip() is not None):
            raise ValueError("Candidate JAR is invalid")
        raw = z.read("mcmod.info")
        if _mcmod(raw)[0]["version"] != version:
            raise ValueError("Actual JAR machine version differs")
        manifest = _manifest(z.read("META-INF/MANIFEST.MF"))
        required = {"manifest-version": "1.0", "implementation-version": version,
                    "fmlcoreplugin": "gtnhclienttweaks.Plugin", "fmlcoreplugincontainsfmlmod": "true"}
        if any(manifest.get(key) != value for key, value in required.items()):
            raise ValueError("Actual JAR Manifest identity differs")
        if check_entries is not None:
            check_entries(z)
    return raw


def validate_candidate(root, artifact, observation, *, check_entries=None):
    """Check actual file identity and metadata against the observed source and explicit mode."""
    root = _plain(root, True)
    artifact = _plain(artifact)
    if observation.get("schemaVersion") != SCHEMA or observation.get("mode") not in ("internal", "public-candidate"):
        raise ValueError("Invalid build observation")
    source_raw = _io(_plain(root / "mcmod.info")).read_bytes()
    expected = _mcmod(source_raw)
    source_version = expected[0]["version"]
    version = effective_version(source_version, observation["mode"] == "public-candidate")
    if observation.get("sourceVersion") != source_version or observation.get("machineVersion") != version:
        raise ValueError("Observed source machine version is stale")
    before = file_info(artifact)
    raw = _jar_metadata(artifact, version, check_entries)
    if version == source_version:
        if raw != source_raw:
            raise ValueError("Unchanged machine version requires original mcmod.info bytes")
    else:
        expected[0]["version"] = version
        # Derived internal metadata may be serialized differently, but no other
        # field or type may change. Canonical JSON distinguishes true from 1, etc.
        if canonical(_mcmod(raw)) != canonical(expected):
            raise ValueError("Derived internal mcmod.info changed fields other than version")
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
    receipt_id = sha_bytes(canonical(value))
    value = {**value, "receiptId": receipt_id}
    path = directory / (receipt_id + ".json")
    if os.path.lexists(_io(path)):
        if _io(_plain(path)).stat().st_nlink != 1 or canonical(_unique_json(_io(path).read_bytes())) != canonical(value):
            raise ValueError("Receipt identity is occupied by different or linked bytes")
    else:
        with _io(path).open("x", encoding="utf-8", newline="\n") as out:
            json.dump(value, out, indent=2, sort_keys=True)
            out.write("\n")
            out.flush()
            os.fsync(out.fileno())
    return path, value


def _internal_observation(observation):
    parsed = parse_version(observation.get("machineVersion"))
    if (observation.get("schemaVersion") != SCHEMA or observation.get("mode") != "internal"
            or parsed is None or parsed[2] != "dev"):
        raise ValueError("Only an internal development artifact can have an internal receipt")


def record_artifact(root, receipt_dir, artifact, before, after, actual_inputs=None):
    """Keep immutable real artifact bytes and an internal build observation."""
    root = _plain(root, True)
    _internal_observation(after)
    base = _owned_base(root)
    if Path(os.path.abspath(receipt_dir)) != base / "receipts":
        raise ValueError("Receipt output must be in the dedicated workspace")
    artifact = _plain(artifact)
    if not artifact.is_relative_to(base / "project") or artifact.suffix != ".jar":
        raise ValueError("Only a Gradle project output can be recorded")
    if before != after:
        raise ValueError("Observed source or production inputs changed during the build")
    if not after["production"]["complete"]:
        raise ValueError("Production input observation is incomplete")
    captured = actual_input_evidence(actual_inputs)
    if not captured["complete"]:
        raise ValueError("Actual compiler input observation is incomplete")
    observed = validate_candidate(root, artifact, after)
    retained = _keep_artifact(root, base, artifact, observed)
    return _save_receipt(base, {"schemaVersion": SCHEMA, "kind": "built",
                              "source": after, "actualCompilerInputs": captured, "artifact": retained})


def verify_receipt(root, receipt):
    root = _plain(root, True)
    base = _owned_base(root)
    receipt = _plain(receipt)
    if receipt.parent != base / "receipts" or receipt.suffix != ".json" or _io(receipt).stat().st_nlink != 1:
        raise ValueError("Receipt is not from this dedicated workspace")
    data = _unique_json(_io(receipt).read_bytes())
    if not isinstance(data, dict) or data.get("schemaVersion") != SCHEMA or data.get("kind") != "built":
        raise ValueError("Unrecognized receipt")
    if data.get("receiptId") != receipt.stem or sha_bytes(canonical(
            {k: v for k, v in data.items() if k != "receiptId"})) != receipt.stem:
        raise ValueError("Receipt contents differ from its identity")
    _internal_observation(data["source"])
    artifact = data["artifact"]
    digest = artifact["sha256"]
    if not isinstance(digest, str) or not HEX.fullmatch(digest):
        raise ValueError("Invalid receipt artifact digest")
    location = Path(os.path.abspath(root / artifact["path"]))
    if location.parent != base / "artifacts" / digest:
        raise ValueError("Receipt artifact location/identity is invalid")
    expected = {"sha256": digest, "size": artifact["size"]}
    if _io(_plain(location)).stat().st_nlink != 1 or file_info(location) != expected:
        raise ValueError("Retained artifact differs from receipt")
    _jar_metadata(location, data["source"]["machineVersion"])
    if file_info(location) != expected:
        raise ValueError("Retained artifact changed during verification")
    return data


def reuse_candidate(root, candidate, current, actual_inputs):
    """Return the original receipt for verified identical bytes; never create a review receipt."""
    root = _plain(root, True)
    _internal_observation(current)
    if current != snapshot(root):
        raise ValueError("Current reuse observation is stale")
    base = _owned_base(root)
    candidate = _plain(candidate)
    if not candidate.is_relative_to(base / "project"):
        raise ValueError("Unexpected up-to-date candidate path")
    artifact = validate_candidate(root, candidate, current)
    receipts = base / "receipts"
    if not _io(receipts).exists():
        raise ValueError("No prior artifact receipt; clean/rebuild before recording provenance")
    receipts = _plain(receipts, True)
    captured = actual_input_evidence(actual_inputs)
    if not current["production"]["complete"] or not captured["complete"]:
        raise ValueError("No proof of complete production or compiler inputs")
    # Only browse this task's own receipts. Older workspaces remain untouched.
    for entry in sorted(_io(receipts).glob("*.json")):
        path = receipts / entry.name
        try:
            data = _unique_json(_io(_plain(path)).read_bytes())
            if (data.get("kind") != "built" or data.get("artifact", {}).get("sha256") != artifact["sha256"]
                    or data.get("artifact", {}).get("size") != artifact["size"]
                    or data.get("source", {}).get("machineVersion") != current["machineVersion"]
                    or data.get("source", {}).get("production") != current["production"]
                    or data.get("actualCompilerInputs") != captured):
                continue
            return path, verify_receipt(root, path)
        except (ValueError, OSError, KeyError, TypeError, AttributeError, zipfile.BadZipFile):
            continue
    raise ValueError("No matching complete retained artifact receipt; clean/rebuild instead of relabeling")
