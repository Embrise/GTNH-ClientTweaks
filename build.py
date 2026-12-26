from pathlib import Path
from tools import checks, packs, preview, java_checks, test_environment
import sys
from tools.release_notes import published_history, release_notes
from tools.privacy_check import git_env
from tools.version import PREVIEW_CHANNELS, parse_version
from tools.release_identity import ORIGIN, release_identity
import argparse
import hashlib, json, os, re, subprocess, tempfile, zipfile, io, time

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
        raise SystemExit(f"Invalid version {value!r}, expected <track>-X.Y.Z[-preN|-betaN|-rcN][-devN]")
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
parser.add_argument("--layered-tag", action="store_true", help="Use the local layered release identity for review")
args = parser.parse_args()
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
out = root / "build" / (identity.file_name if identity else f"GTNH-ClientTweaks-{version}.jar")
pages = out.parent / "pages"
out.parent.mkdir(exist_ok=True)
deps = [next(server.glob("forge-*-universal.jar")),
        server / "libraries/net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar",
        *asm.rglob("*-9.9.1.jar")]
cp = os.pathsep.join(map(str, reversed(deps)))

def compile_sources(folder, dest, path, *extra):
    subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-proc:none", "-encoding", "UTF-8",
                    "-cp", path, "-d", dest, *sorted((root/folder).rglob("*.java")), *extra], env=test_env, check=True)

def pack_mods(prefixes):
    if pack.is_dir():
        mods_dir = next((d for d in (pack / ".minecraft/mods", pack / "mods", pack) if d.is_dir()), pack)
        for p in sorted(mods_dir.glob("*.jar")):
            if p.name.startswith(prefixes):
                yield p.name, p.read_bytes()
    else:
        with zipfile.ZipFile(pack) as z:
            for n in sorted(z.namelist()):
                name = n.split("/")[-1]
                if (n.startswith("mods/") or "/mods/" in n) and name.startswith(prefixes) and name.endswith(".jar"):
                    yield name, z.read(n)

with test_environment.sandbox(root, "full") as work:
    java_tmp = work / "tmp"
    java_tmp.mkdir()
    test_env = test_environment.isolated_env(java_tmp)
    tc_name, tc_bytes = next(pack_mods(("TConstruct-",)))
    tc = work / tc_name
    tc.write_bytes(tc_bytes)
    cp += os.pathsep + str(tc)
    mouse_name, mouse_bytes = next(pack_mods(("lwjgl3ify-",)))
    mouse = work / mouse_name
    mouse.write_bytes(mouse_bytes)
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
    mark_phase("dependencies, production compile and package")
    cp = os.pathsep.join((str(work), str(jar), cp))
    compile_sources("test", work, cp)
    with zipfile.ZipFile(srg) as z:
        for path in ("gui/ScaledResolution", "LoadingScreenRenderer", "renderer/EntityRenderer"):
            (work/(Path(path).name+".class")).write_bytes(z.read("net/minecraft/client/"+path+".class"))
    for _, mod_bytes in pack_mods(("bogosorter-", "angelica-", "NotEnoughItems-", "BetterQuesting-", "modularui-1.")):
        with zipfile.ZipFile(io.BytesIO(mod_bytes)) as mod:
            for file in mod.namelist():
                if file.split("/")[-1] in ("GuiHelper.class", "RenderUtils.class", "AbstractFrame.class", "HUDCaching.class",
                                           "SodiumGameOptionPages.class", "ControlValueFormatter.class", "GuiUtil.class", "SlicedTexture.class","DefaultCompat.class"):
                    (work/file.replace("/", "_")).write_bytes(mod.read(file))
    clips = work / "clips"
    clips.mkdir()
    for _, mod_bytes in pack_mods(("ServerUtilities-", "appliedenergistics2-", "endercore-", "structurelib-",
                                   "littletiles-", "UniLib-", "gregtech-", "journeymap-", "RandomThings-",
                                   "Opis-", "Waila-", "MrTJPCore-", "malisisdoors-", "IC2NuclearControl-", "guidenh-")):
        with zipfile.ZipFile(io.BytesIO(mod_bytes)) as mod:
            for file in mod.namelist():
                if not file.endswith(".class") or "/shadow/" in file:
                    continue
                data = mod.read(file)
                if b"glScissor" in data or file.endswith("/DisplayScale.class"):
                    (clips / (hashlib.sha256(data).hexdigest() + ".class")).write_bytes(data)
    mark_phase("test compile and official class fixtures")
    def verify(*args):
        subprocess.run(["java", "-Xverify:all", "-Duser.home=" + str(work),
                        "-Djava.io.tmpdir=" + str(java_tmp), "-cp", cp, *args],
                       cwd=work, env=test_env, check=True)

    verify("VerifyPlugin", "01")
    verify("VerifyScale", "test")
    verify("VerifyScale", "restart")
    verify("VerifyStation")
    mark_phase("plugin, scaling and station tests")
    # Exercise unlaunched, renamed clients without requiring every archive on all builders.
    fresh_packs = []
    if pack.is_file():
        for label in packs.versions():
            archive = pack.with_name(f"GT_New_Horizons_{label}_Java_17-26.zip")
            if not archive.is_file():
                continue
            with zipfile.ZipFile(archive) as z:
                prefix = f"GT New Horizons {label}/.minecraft/"
                game = Path(tempfile.mkdtemp(prefix="新客户端 ", dir=work)) / ".minecraft"
                sample = next(n for n in z.namelist() if n.startswith(prefix + "mods/AFSU-") and n.endswith(".jar"))
                for rel in ("config/GTNewHorizons/dreamcraft.cfg", "config/DreamCoreMod.properties", "mods/sample.jar"):
                    dest = game / rel
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(z.read(sample if rel.startswith("mods/") else prefix + rel))
                fresh_packs.extend((label, str(game)))
    verify("VerifyMigration", *fresh_packs)
    mark_phase("migration tests including available official pack samples")
    verify("VerifyUpdater", str(root / "test/version-cases.tsv"))
    mark_phase("updater tests")
    for scale, station in [(0,0), (1,0), (0,1), (1,1)]:
        config = work / "config/GTNH-ClientTweaks.properties"
        config.write_text(f"fractionalGuiScale={str(bool(scale)).lower()}\n"
                          f"storageLayoutEnabled={str(bool(station)).lower()}\n")
        verify("VerifyPlugin", f"{scale}{station}")
    preview.generate(root, work, out, pages, version)
    jar.replace(out)
mark_phase("plugin configurations, preview and local artifact")

jar_bytes = out.read_bytes()
sha256_hex = hashlib.sha256(jar_bytes).hexdigest()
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
