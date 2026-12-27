from pathlib import Path
from tools import checks, packs, preview, java_checks, test_environment, product_checks
import sys
from tools.release_notes import published_history, release_notes
from tools.privacy_check import git_env
from tools.version import PREVIEW_CHANNELS, parse_version
from tools.release_identity import ORIGIN, release_identity
import argparse
import hashlib, json, os, re, subprocess, zipfile, time, shutil

started = previous_phase = time.monotonic()


def mark_phase(label):
    global previous_phase
    now = time.monotonic()
    print(f"Timing {label}: {now - previous_phase:.3f}s", flush=True)
    previous_phase = now


root = Path(__file__).resolve().parent
version = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["version"]

def require_version(value):
    parsed = parse_version(value)
    if parsed is None:
        raise SystemExit(f"Invalid version {value!r}, expected <track>-X.Y.Z[-previewN|-betaN|-rcN][-devN]")
    return parsed


track, mod_version, channel, order = require_version(version)
parser = argparse.ArgumentParser()
check_mode = parser.add_mutually_exclusive_group()
check_mode.add_argument("--check-sources", action="store_true", help="Validate version, sources and pack data without building")
check_mode.add_argument("--check-java", action="store_true", help="Verify selected actual Java core without game dependencies or building a JAR")
parser.add_argument("--quick", action="store_true", help="Only with --check-java: skip the two explicit large filesystem budget groups")
history_input = parser.add_mutually_exclusive_group()
history_input.add_argument("--pages-base", help="Exact local published Pages commit for release staging")
history_input.add_argument("--stable-manifest", type=Path, help="Local Pre/Beta/RC preview input (no verified public history)")
parser.add_argument("--notes", type=Path, help="UTF-8 Pre/Beta/RC release notes (Markdown or plain text)")
parser.add_argument("--output-dir", type=Path, help="Fresh local-build directory under build (not release staging)")
parser.add_argument("--layered-tag", action="store_true", help="Use the local layered release identity for review")
args = parser.parse_args()
if args.output_dir and (args.pages_base or args.check_sources or args.check_java):
    parser.error("--output-dir only applies to a local full build")
if not (args.check_sources or args.check_java or args.pages_base or args.stable_manifest) and channel != "dev":
    parser.error("Local internal builds require a dev machine version; use the explicit release preparation flow for public versions")
if args.quick and not args.check_java:
    parser.error("--quick requires --check-java")
if args.check_sources or args.check_java:
    if args.pages_base or args.stable_manifest or args.notes or args.layered_tag:
        parser.error("Source/Java core checks cannot be combined with release options")
else:
    subprocess.run([sys.executable, str(root / "tools/privacy_check.py"), "worktree"], check=True)
if args.layered_tag and channel == "dev":
    parser.error("--layered-tag requires a non-dev release")
identity = None if channel == "dev" else release_identity(version, layered=args.layered_tag)
baseline = None
history = {}
if args.pages_base:
    if channel == "dev":
        parser.error("--pages-base requires a non-dev release")
    def read_git(*args, data=None):
        return subprocess.check_output(["git", *args], cwd=root, input=data, env=git_env())
    public, history = published_history(version, args.pages_base, read_git)
    line, _, kind, prior = require_version(public["version"])
    if (kind != "stable" or line != track or public.get("track") != track
            or type(public.get("schemaVersion")) is not int or public["schemaVersion"] != 1
            or prior >= order):
        raise SystemExit("Expected an older published stable v1 manifest for this track")
    if channel in PREVIEW_CHANNELS:
        baseline = public
elif args.stable_manifest:
    baseline = json.loads(args.stable_manifest.read_text(encoding="utf-8"))
if channel in PREVIEW_CHANNELS:
    if baseline is not None:
        line, _, kind, prior = require_version(baseline["version"])
        if (kind != "stable" or line != track or baseline.get("track") != track
                or baseline.get("schemaVersion") != 1 or prior >= order
                or not re.fullmatch("[0-9a-fA-F]{64}", baseline.get("sha256", ""))
                or not all(baseline.get(k) for k in ("fileName", "downloadUrl", "size"))):
            raise SystemExit("Expected the published stable v1 manifest for this track, older than the preview")
        if baseline.get("prerelease"):
            previous = require_version(baseline["prerelease"]["version"])
            if previous[0] != track or previous[2] not in PREVIEW_CHANNELS or previous[3] >= order:
                raise SystemExit("Preview must advance beyond the published preview on this track")
        if not args.notes:
            raise SystemExit("Provide --notes with the pre-release notes when staging")
elif args.stable_manifest or args.notes:
    raise SystemExit("--stable-manifest and --notes only apply to Pre, Beta and RC builds")
if channel != "dev" and not args.pages_base and not (args.check_sources or args.check_java):
    print("Local build only: no verified public update history. Use release.py --prepare for a reviewed candidate.")

checks.check_sources(root, mod_version, channel)
packs.validate(json.loads(packs.OUTPUT.read_text(encoding="utf8")))
mark_phase("source checks")
if args.check_sources:
    print(f"Source checks passed for {version}")
    sys.exit(0)
if args.check_java:
    java_checks.check_java(root, version, quick=args.quick)
    print(f"Portable Java core checks passed for {version}; total {time.monotonic() - started:.3f}s")
    sys.exit(0)
with test_environment.sandbox(root, "python") as test_work:
    subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "test", "-p", "test_*.py"],
                   cwd=root, env=test_environment.isolated_env(test_work), check=True)
mark_phase("Python tests")
release_body = None
try:
    if channel == "stable":
        summary_text, release_body = release_notes((root / "CHANGELOG.md").read_text(encoding="utf-8"), version)
    elif args.notes:
        summary_text, release_body = release_notes(args.notes.read_text(encoding="utf-8-sig"))
    else:
        summary_text = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["description"]
except ValueError as error:
    raise SystemExit(str(error)) from error

local = root / "build.local.json"
settings = json.loads(local.read_text(encoding="utf-8-sig")) if local.exists() else {}

def dependency(key):
    value = os.environ.get(key) or settings.get(key)
    if not value:
        raise SystemExit(f"Set {key} or copy build.example.json to build.local.json and edit the paths.")
    path = root / Path(value).expanduser()
    if not path.exists():
        raise SystemExit(f"Missing dependency {key}: {path}")
    return path

server = dependency("GTNH_SERVER")
asm = dependency("GTNH_ASM")
srg = dependency("GTNH_SRG_DIR") / "srg_merged_minecraft.jar"
pack = dependency("GTNH_PACK")
output_dir = root / "build" if args.pages_base else test_environment.local_build_directory(root, args.output_dir)
out = output_dir / (identity.file_name if identity else f"GTNH-ClientTweaks-{version}.jar")
pages = out.parent / "pages"
out.parent.mkdir(exist_ok=True)
deps = [next(server.glob("forge-*-universal.jar")),
        server / "libraries/net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar",
        *asm.rglob("*-9.9.1.jar")]
cp = os.pathsep.join(map(str, reversed(deps)))

def compile_sources(folder, dest, path, *extra):
    subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-proc:none", "-encoding", "UTF-8",
                    "-cp", path, "-d", dest, *sorted((root/folder).rglob("*.java")), *extra], env=test_env, check=True)

with test_environment.sandbox(root, "full") as work:
    java_tmp = work / "tmp"
    java_tmp.mkdir()
    test_env = test_environment.isolated_env(java_tmp)
    tc_name, tc_bytes = next(product_checks.pack_mods(pack, ("TConstruct-",)))
    tc = work / tc_name
    tc.write_bytes(tc_bytes)
    cp += os.pathsep + str(tc)
    mouse_name, mouse_bytes = next(product_checks.pack_mods(pack, ("lwjgl3ify-",)))
    mouse = work / mouse_name
    mouse.write_bytes(mouse_bytes)
    # Bind physical compiler and production classpath bytes to release review,
    # not private machine paths. Snapshot before/after the production compile;
    # the clean source tree is separately bound by release.py.
    def release_inputs():
        javac = Path(shutil.which("javac", path=test_env.get("PATH"))).resolve(strict=True)
        java_home = javac.parent.parent
        compiler_files = [javac, java_home / "lib/modules", java_home / "lib/ct.sym", java_home / "release"]
        classpath = [mouse, srg, srg.with_name("recompiled_minecraft-1.7.10.jar"), *reversed(deps), tc]
        def entry(path):
            with path.open("rb") as stream:
                sha = hashlib.sha256()
                while block := stream.read(1024 * 1024):
                    sha.update(block)
            return {"name": path.name, "size": path.stat().st_size, "sha256": sha.hexdigest()}
        return {"compiler": [entry(p) for p in compiler_files],
                "javacVersion": subprocess.check_output([javac, "-version"], env=test_env,
                    stderr=subprocess.STDOUT).decode().strip(),
                "classpath": [entry(p) for p in classpath], "target": 8}
    bound_inputs = release_inputs() if args.pages_base else None
    classes = work / "classes"
    generated = work / "BuildVersion.java"
    java_checks.write_build_version(generated, version)
    # The game supplies LWJGL at runtime. Keep the compile-only API outside the mod jar.
    gl_api = work / "gl-api"
    subprocess.run(["javac", "--release", "8", "-d", gl_api, root / "test/org/lwjgl/opengl/GL11.java"], env=test_env, check=True)
    compile_sources("src", classes, os.pathsep.join((str(gl_api),str(mouse),str(srg),str(srg.with_name("recompiled_minecraft-1.7.10.jar")),cp)), generated)
    compile_sources("template", work/"template", os.pathsep.join((cp,str(classes),str(srg))))
    jar = work / out.name
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("META-INF/MANIFEST.MF", f"Manifest-Version: 1.0\r\nImplementation-Version: {version}\r\n"
                   "FMLCorePlugin: gtnhclienttweaks.Plugin\r\nFMLCorePluginContainsFMLMod: true\r\n\r\n")
        z.write(work/"template/tconstruct/tools/gui/CraftingStationGui.class", "station.bin")
        z.write(root/"mcmod.info", "mcmod.info")
        for asset in sorted((root / "assets").rglob("*")):
            if asset.is_file() and asset.suffix in (".json", ".lang", ".properties"):
                z.write(asset, asset.relative_to(root).as_posix())
        z.write(root/"LICENSE", "META-INF/LICENSE")
        for f in classes.rglob("*.class"):
            z.write(f, f.relative_to(classes).as_posix())
    if bound_inputs is not None and release_inputs() != bound_inputs:
        raise SystemExit("Release production inputs changed during build")
    mark_phase("dependencies, production compile and package")
    cp = os.pathsep.join((str(work), str(jar), cp))
    compile_sources("test", work, cp)
    product_checks.run_product_checks(root, work, java_tmp, test_env, cp, pack, srg, mark_phase)
    preview.generate(root, work, out, pages, version)
    if args.pages_base:
        jar.replace(out)
    else:
        # Local builds never replace an existing artifact, even at a fresh output path.
        with jar.open("rb") as source, out.open("xb") as target:
            shutil.copyfileobj(source, target)
mark_phase("plugin configurations, preview and local artifact")

jar_bytes = out.read_bytes()
sha256_hex = hashlib.sha256(jar_bytes).hexdigest()
if bound_inputs is not None:
    out.with_name(out.stem + "-inputs.json").write_bytes((json.dumps(
        {"inputs": bound_inputs, "artifactSha256": sha256_hex}, sort_keys=True, indent=2) + "\n").encode("utf8"))
if release_body:
    release_out = out.with_name(out.stem + "-release.md")
    release_out.write_bytes(release_body.encode("utf-8"))
    print("GitHub release notes:", release_out)

update_schema_version = 1
update_payload = {
    "schemaVersion": update_schema_version,
    "track": track,
    "version": version,
    "releaseUrl": identity.release_url if identity else ORIGIN + "/releases/latest",
    "downloadUrl": identity.download_url if identity else f"{ORIGIN}/releases/download/v{version}/{out.name}",
    "fileName": out.name,
    "sha256": sha256_hex,
    "size": len(jar_bytes),
    "mcVersion": "1.7.10",
    "gtnhRange": "–".join((packs.versions()[0], packs.versions()[-1])),
    "summary": summary_text,
    "requiredMods": {
        "TConstruct": {"min": "1.14.123"},
        "angelica": {"min": "2.2.43"},
        "betterquesting": {"min": "3.8.92"},
        "bogosorter": {"min": "1.3.55"}
    }
}
if channel != "dev":
    update_payload["history"] = history
update_json_text = json.dumps(update_payload, ensure_ascii=False, indent=2) + "\n"
update_out = out.with_name(out.stem + "-update.json")
update_out.write_bytes(update_json_text.replace("\r\n", "\n").encode("utf-8"))
if channel == "stable" or baseline is not None:
    if baseline is not None:
        baseline["prerelease"] = update_payload
        update_json_text = json.dumps(baseline, ensure_ascii=False, indent=2) + "\n"
    track_update = pages / "update" / track / f"v{update_schema_version}.json"
    track_update.parent.mkdir(parents=True, exist_ok=True)
    track_update.write_bytes(update_json_text.replace("\r\n", "\n").encode("utf-8"))
elif channel in PREVIEW_CHANNELS:
    print("Local preview only. Pages manifest unchanged. Use release.py --prepare to stage.")
print(out)
mark_phase("manifest and release notes")
print(f"Timing complete build: {time.monotonic() - started:.3f}s", flush=True)
