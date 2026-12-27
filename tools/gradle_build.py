"""Local Gradle build entry: isolated dependencies, verified output, no install or publication."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ROOT_BUILD = ROOT / "build"
OWNED = ROOT_BUILD / "gradle"
MARKER = b"GTNH-ClientTweaks Gradle output v1\n"
WRAPPER_SHA = "7a9ce74cff467ca1bf60a4fcd9f05185acceda4d0f382434d393e17864262c5d"
# The checked-in Wrapper properties pin this URL and therefore this cache key.
DISTRIBUTION = "gradle-9.7.1"
DISTRIBUTION_KEY = "1w1c7tv4s851m17nbqdsro2tv"
# Deliberately do not inherit JAVA/GRADLE/project/launcher/credential variables.
SYSTEM_ENV = ("SYSTEMROOT", "WINDIR", "COMSPEC", "PATHEXT", "PATH", "OS",
              "PROCESSOR_ARCHITECTURE", "NUMBER_OF_PROCESSORS", "LANG", "LC_ALL",
              "JAVA_HOME", "JDK8_HOME")


def plain(path, directory):
    s = path.lstat()
    return (stat.S_ISDIR(s.st_mode) if directory else stat.S_ISREG(s.st_mode)) and not (
        getattr(s, "st_file_attributes", 0) & 0x400) and path.resolve() == path


def require_plain(path, directory):
    if not plain(path, directory):
        raise ValueError("Non-plain path in Gradle workspace: " + path.name)


def owned_dir(path, marker_name=None):
    """Create only absent directories. Never claim an existing nonempty directory."""
    if path.exists() or path.is_symlink():
        require_plain(path, True)
        if marker_name:
            marker = path / marker_name
            if not marker.exists():
                if any(path.iterdir()):
                    raise ValueError("Unowned Gradle directory: " + path.name)
                marker.write_bytes(MARKER)
            require_plain(marker, False)
            if marker.read_bytes() != MARKER:
                raise ValueError("Incorrect Gradle ownership marker")
    else:
        path.mkdir()
        if marker_name:
            (path / marker_name).write_bytes(MARKER)


def workspace():
    require_plain(ROOT, True)
    owned_dir(ROOT_BUILD)
    owned_dir(OWNED, "owner")
    for name in ("project", "user-home", "project-cache", "home", "tmp"):
        owned_dir(OWNED / name, ".owner")
    return OWNED


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest() if hasattr(hashlib, "file_digest") else hashlib.sha256(f.read()).hexdigest()


def verify_distribution(directory):
    manifest = json.loads((ROOT / "gradle" / "distribution-files.json").read_text(encoding="utf8"))
    entries = {}
    size = 0
    require_plain(directory, True)
    for current, dirs, files in os.walk(directory, followlinks=False):
        here = Path(current)
        for name in dirs:
            require_plain(here / name, True)
        for name in files:
            p = here / name
            require_plain(p, False)
            key = p.relative_to(directory).as_posix()
            entries[key] = digest(p)
            size += p.stat().st_size
    tree = hashlib.sha256()
    for key, value in sorted(entries.items()):
        tree.update((key + "\0" + value + "\n").encode("utf8"))
    if (len(entries), size, tree.hexdigest()) != (manifest["fileCount"], manifest["totalBytes"], manifest["treeSha256"]):
        raise ValueError("Unverified Gradle distribution tree")


def verify_persistent_preview(result, jar):
    """Reopen the two durable copies after the verification process exited."""
    pages = result / "pages"
    require_plain(result, True)
    require_plain(pages, True)
    preview = result / (jar.stem + "-preview.html")
    index = pages / "index.html"
    require_plain(preview, False)
    require_plain(index, False)
    original = preview.read_bytes()
    if not original or original != index.read_bytes():
        raise ValueError("Persistent verified station preview is missing, empty or differs")


def write_status(base, receipt, summary):
    if receipt.exists() or receipt.is_symlink():
        require_plain(receipt, False)
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf8", dir=base,
                                     prefix="status-", suffix=".tmp", delete=False) as out:
        path = Path(out.name)
        json.dump(summary, out, indent=2)
    # This is the intentionally mutable status receipt, not a candidate or approval.
    if receipt.exists() or receipt.is_symlink():
        require_plain(receipt, False)
    os.replace(path, receipt)


def run(args, result=None):
    base = workspace()
    receipt = base / "last-run.json"
    summary = {"tasks": args.task, "status": "running"}
    write_status(base, receipt, summary)
    try:
        code = execute(args, base, receipt, summary)
        if result is not None and code == 0:
            result.update(summary)
        return code
    except (Exception, KeyboardInterrupt):
        summary.pop("artifact", None)
        summary.pop("sha256", None)
        summary.pop("size", None)
        summary.pop("result", None)
        summary.update(status="failed", exit=1)
        write_status(base, receipt, summary)
        raise


def execute(args, base, receipt, summary):
    preparing = getattr(args, "prepare", False)
    public_candidate = getattr(args, "candidate", False)
    full = args.task == ["fullVerification"]
    if "fullVerification" in args.task and not full:
        raise ValueError("Run fullVerification as its own task")
    if full != bool(args.pack_dir):
        raise ValueError("fullVerification requires --pack-dir; other tasks must not use it")
    if public_candidate and (not full or preparing):
        raise ValueError("Public candidate mode requires fullVerification with all four static packs, offline")
    pack_dir = None
    if full:
        pack_dir = Path(os.path.abspath(args.pack_dir))
        require_plain(pack_dir, True)

    if str(ROOT) not in sys.path:
        sys.path.insert(0, str(ROOT))
    from tools import privacy_check
    wrapper = ROOT / "gradle" / "wrapper" / "gradle-wrapper.jar"
    require_plain(wrapper, False)
    if digest(wrapper) != WRAPPER_SHA:
        raise ValueError("Gradle Wrapper JAR checksum mismatch")
    # Wrapper precedes Gradle's --offline handling; an alternate URL/key could
    # initiate a download before the offline guard. Validate on every invocation.
    properties = wrapper.with_name("gradle-wrapper.properties")
    require_plain(properties, False)
    if not privacy_check.wrapper_properties_ok(properties.read_bytes()):
        raise ValueError("Unverified Wrapper distribution configuration")
    if not all(os.environ.get(k) for k in ("JAVA_HOME", "JDK8_HOME")):
        raise ValueError("Set JAVA_HOME (JDK25) and JDK8_HOME")
    env = {k: os.environ[k] for k in SYSTEM_ENV if k in os.environ}
    for key in ("HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "XDG_DATA_HOME"):
        env[key] = str(base / "home")
    for key in ("TEMP", "TMP", "TMPDIR"):
        env[key] = str(base / "tmp")
    env["GRADLE_USER_HOME"] = str(base / "user-home")
    env["CLIENTTWEAKS_TEST_SANDBOX"] = str(base / "project" / "sandbox")
    env["PYTHONDONTWRITEBYTECODE"] = "1"
    env["PATH"] = str(Path(env["JAVA_HOME"]) / "bin") + os.pathsep + env.get("PATH", "")
    executable = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    if preparing:
        from tools import gradle_bootstrap
        # This is the only online mode. Explicitly start with an empty task cache.
        if args.task != ["assemble"] or args.pack_dir:
            raise ValueError("First preparation only supports assemble")
        if any(p.name != ".owner" for p in (base / "user-home").iterdir()):
            raise ValueError("Preparation requires an empty build/gradle/user-home. "
                             "For an interrupted preparation, stop all project builds and rename "
                             "only user-home to an unused sibling name before retrying --prepare. "
                             "Existing files have not been changed; see CONTRIBUTING.md.")
        env["CLIENTTWEAKS_GRADLE_PREPARE"] = "1"
        # Standard Wrapper downloads and verifies the pinned distribution, without evaluating the project.
        subprocess.run([str(executable), "--version", "--no-scan"], cwd=ROOT, env=env, check=True)
    wrapper_root = base / "user-home" / "wrapper"
    dists = wrapper_root / "dists"
    distribution_root = dists / (DISTRIBUTION + "-bin")
    cache = distribution_root / DISTRIBUTION_KEY
    distribution = cache / DISTRIBUTION
    marker = cache / (DISTRIBUTION + "-bin.zip.ok")
    if not distribution.is_dir() or not marker.is_file():
        raise ValueError("Expected verified offline Gradle distribution unavailable; use --prepare with an empty isolated cache")
    for path in (wrapper_root, dists, distribution_root, cache, distribution):
        require_plain(path, True)
    require_plain(marker, False)
    verify_distribution(distribution)
    for init in ("init.gradle", "init.gradle.kts", "init.d", "gradle.properties"):
        if (base/"user-home"/init).exists() or (base/"user-home"/init).is_symlink():
            raise ValueError("Unexpected Gradle user configuration: " + init)
    if preparing:
        # Verify all direct raw RFG inputs before executing the plugin. The online
        # Gradle invocation below only resolves fixed Maven/plugin dependencies.
        gradle_bootstrap.prepare_direct(ROOT, base / "user-home")
    if public_candidate:
        env["CLIENTTWEAKS_RELEASE_CANDIDATE"] = "1"
    result = None
    if full:
        results = base / "results"
        owned_dir(results, ".owner")
        result = Path(tempfile.mkdtemp(prefix="verified-", dir=results))
        env["CLIENTTWEAKS_GRADLE_RESULT"] = str(result)
        env["CLIENTTWEAKS_OFFICIAL_PACKS"] = str(pack_dir)
    # Python and Java subprocesses inherit this allowlisted environment.
    command = [str(executable), *([] if preparing else ["--offline"]), "--no-daemon", "--no-scan",
               "--no-configuration-cache", "--console=plain",
               "--project-cache-dir", str(base/"project-cache"),
               "-Duser.home="+str(base/"home"), "-Djava.io.tmpdir="+str(base/"tmp"),
               *args.task]
    from tools import provenance
    needs_artifact = any(t not in ("clean", "tasks", "help") for t in args.task)
    before = provenance.snapshot(ROOT, public_candidate=public_candidate) if needs_artifact else None
    if before:
        # Feed our existing production snapshot to Gradle once. A changed recipe
        # must actually execute the packaging task, not relabel an up-to-date JAR.
        command.insert(1, "-PclientTweaksProductionInputs=" + before["production"]["sha256"])
    code = subprocess.run(command,cwd=ROOT,env=env,check=False).returncode
    if preparing and code == 0:
        gradle_bootstrap.verify_direct(ROOT, base / "user-home")
        verify_distribution(distribution)
    summary["status"] = "completed" if code == 0 else "failed"
    summary["exit"] = code
    if code == 0 and needs_artifact:
        input_report = base / "project" / "product-inputs.json"
        require_plain(input_report, False)
        info = json.loads(input_report.read_text(encoding="utf8"))
        produced = info.get("producedThisRun")
        if type(produced) is not bool:
            raise ValueError("No evidence of artifact execution; clean/rebuild")
        # Reuse independently re-observes the current source before accepting its receipt.
        after = provenance.snapshot(ROOT, public_candidate=public_candidate) if public_candidate or produced else before
        if before != after:
            raise ValueError("Observed source inputs changed while building")
        expected_name = "GTNH-ClientTweaks-" + after["machineVersion"] + ".jar"
        if (info.get("sourceVersion") != after["sourceVersion"]
                or info.get("effectiveVersion") != after["machineVersion"]
                or info.get("candidate") is not public_candidate
                or info.get("artifact") != "product/" + expected_name):
            raise ValueError("Build did not identify the expected artifact and source version")
        jar = base / "project" / "product" / expected_name
        require_plain(jar, False)
        if public_candidate:
            actual = provenance.validate_candidate(ROOT, jar, after)
            evidence = provenance.actual_input_evidence(info["actualInputs"])
            if not evidence["complete"]:
                raise ValueError("Missing complete actual compiler inputs")
            summary.update(artifact=(result / expected_name).relative_to(ROOT).as_posix(), **actual)
        else:
            if produced:
                record, data = provenance.record_artifact(ROOT, base/"receipts", jar, before, after, info["actualInputs"])
            else:
                record, data = provenance.reuse_candidate(ROOT, jar, after, info["actualInputs"])
            actual = {key: data["artifact"][key] for key in ("sha256", "size")}
            evidence = data["actualCompilerInputs"]
            summary.update(artifact=data["artifact"]["path"], sha256=data["artifact"]["sha256"],
                           size=data["artifact"]["size"], provenance=record.relative_to(ROOT).as_posix(),
                           provenanceKind="built" if produced else "reused")
        if result is not None:
            persistent = result / expected_name
            if provenance.validate_candidate(ROOT, persistent, after) != actual:
                raise ValueError("Persistent full-verification result differs from the tested package")
            verify_persistent_preview(result, persistent)
            # Preserve the existing release contract: exactly the real compiler and ordered classpath.
            rows = evidence["files"]
            fields = lambda items: [{key: row[key] for key in ("name", "size", "sha256")} for row in items]
            inputs = {"target": 8, "javacVersion": evidence["compilerRuntime"] + " " + evidence["compilerVendor"],
                      "compiler": fields(row for row in rows if row["role"].startswith("jdk:")),
                      "classpath": fields(row for row in rows if not row["role"].startswith("jdk:"))}
            with (result / (persistent.stem + "-inputs.json")).open("x", encoding="utf8", newline="\n") as out:
                json.dump({"artifactSha256": actual["sha256"], "inputs": inputs}, out, indent=2, sort_keys=True)
                out.write("\n")
            summary["result"] = result.relative_to(ROOT).as_posix()
        summary["machineVersion"] = after["machineVersion"]
    write_status(base, receipt, summary)
    return code


def build_result(*, full=False, candidate=False, pack_dir=None):
    """Run once and return this call's verified result, never a stale last-run file."""
    result = {}
    args = argparse.Namespace(task=["fullVerification" if full else "assemble"],
                              pack_dir=pack_dir, candidate=candidate, prepare=False)
    code = run(args, result)
    if code != 0 or result.get("status") != "completed" or not result.get("artifact"):
        raise ValueError("Gradle did not produce a successful artifact for this call")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("task", nargs="*")
    parser.add_argument("--prepare", action="store_true", help="Explicit first preparation from pinned public sources (online, fresh cache)")
    parser.add_argument("--pack-dir", type=Path)
    args = parser.parse_args()
    try:
        if args.prepare:
            if args.task or args.pack_dir:
                raise ValueError("--prepare does not accept tasks or official packs")
            args.task = ["assemble"]
            return run(args)
        # Only pass task names, never user-supplied Gradle options or paths.
        # settings.gradle owns the actual list of supported project tasks.
        if not args.task or any(not t.isascii() or not t.isalpha() for t in args.task):
            raise ValueError("Specify project task names (for example assemble, check, fullVerification or clean)")
        return run(args)
    except (OSError, ValueError, subprocess.CalledProcessError) as ex:
        print("Gradle stopped: " + str(ex), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
