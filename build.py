from pathlib import Path
from tools import packs
import sys
from release_notes import release_history, release_notes
import argparse
import csv, hashlib, json, os, re, subprocess, tempfile, zipfile, io

root = Path(__file__).resolve().parent
subprocess.run([sys.executable, str(root / "privacy_check.py"), "worktree"], check=True)
version = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["version"]

def parse_version(value):
    match = re.fullmatch(r"(\d+\.\d+(?:\.\d+)?)-(\d+\.\d+\.\d+)(?:-(beta|rc)([1-9]\d*))?(-dev[1-9]\d*)?", value)
    if not match:
        raise SystemExit(f"Invalid version {value!r}, expected <track>-X.Y.Z[-betaN|-rcN][-devN]")
    line, base, stage, number, dev = match.groups()
    rank = {None: 3, "beta": 1, "rc": 2}[stage]
    return line, base, "dev" if dev else stage or "stable", (*map(int, base.split(".")), rank, int(number or 0))

track, mod_version, channel, order = parse_version(version)
parser = argparse.ArgumentParser()
parser.add_argument("--stable-manifest", type=Path, help="Published v1.json to preserve when staging a Beta or RC")
parser.add_argument("--notes", type=Path, help="UTF-8 Beta/RC release notes (Markdown or plain text)")
args = parser.parse_args()
baseline = None
if channel in ("beta", "rc"):
    if args.stable_manifest:
        baseline = json.loads(args.stable_manifest.read_text(encoding="utf-8"))
        line, _, kind, prior = parse_version(baseline["version"])
        if (kind != "stable" or line != track or baseline.get("track") != track
                or baseline.get("schemaVersion") != 1 or prior >= order
                or not re.fullmatch("[0-9a-fA-F]{64}", baseline.get("sha256", ""))
                or not all(baseline.get(k) for k in ("fileName", "downloadUrl", "size"))):
            raise SystemExit("Expected the published stable v1 manifest for this track, older than the preview")
        if baseline.get("prerelease"):
            previous = parse_version(baseline["prerelease"]["version"])
            if previous[0] != track or previous[2] not in ("beta", "rc") or previous[3] >= order:
                raise SystemExit("Preview must advance beyond the published preview on this track")
        if not args.notes:
            raise SystemExit("Provide --notes with the pre-release notes when staging")
elif args.stable_manifest or args.notes:
    raise SystemExit("--stable-manifest and --notes only apply to Beta and RC builds")

def check_reviews(file, declaration, label):
    source = (root / "src/gtnhclienttweaks" / file).read_text(encoding="utf-8")
    lines = source.splitlines()
    release = tuple(map(int, mod_version.split(".")))
    for i, line in enumerate(lines):
        method = re.search(declaration, line)
        if not method:
            continue
        marker = re.fullmatch(r"// " + label + r" (\d+\.\d+\.\d+)", lines[i-1].strip()) if i else None
        if not marker:
            raise SystemExit(f"{method[1]} needs // {label} X.Y.Z immediately above its declaration")
        if release >= tuple(map(int, marker[1].split("."))):
            message = f"Review {method[1]} before {marker[1]}: retire it or document and reschedule it"
            if channel == "stable":
                raise SystemExit(message)
            print(message, file=sys.stderr)

check_reviews("config/ConfigStore.java", r"\bstatic\s+void\s+(migrate\w*)\s*\(", "CONFIG_REVIEW")
check_reviews("migration/ClientTweaksPaths.java", r"\bstatic\s+Path\s+(legacy\w*)\s*\(", "STORAGE_REVIEW")

def check_lang_files():
    def load_lang(path):
        entries = {}
        for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            if not raw or raw.startswith("#"):
                continue
            if "=" not in raw:
                raise SystemExit(f"{path.name}:{lineno} invalid lang line")
            k, v = raw.split("=", 1)
            if not k or not v:
                raise SystemExit(f"{path.name}:{lineno} empty key or value")
            if k in entries:
                raise SystemExit(f"{path.name}:{lineno} duplicate key: {k}")
            entries[k] = v
        return entries

    en = load_lang(root / "assets/gtnhclienttweaks/lang/en_US.lang")
    zh = load_lang(root / "assets/gtnhclienttweaks/lang/zh_CN.lang")
    missing_zh = sorted(set(en) - set(zh))
    missing_en = sorted(set(zh) - set(en))
    if missing_zh or missing_en:
        raise SystemExit(f"Lang key mismatch: missing zh={missing_zh}, missing en={missing_en}")
    fmt_re = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*(?:\d+)?(?:\.\d+)?[a-zA-Z%]")
    for k in en:
        if fmt_re.findall(en[k]) != fmt_re.findall(zh[k]):
            raise SystemExit(f"Format specifier mismatch for lang key {k}")
    str_re = re.compile(r'/\*.*?\*/|//[^\n]*|"((?:\\.|[^"\\])*)"', re.S)
    class_literals = {
        "gtnhclienttweaks.scale.ScalePatch",
        "gtnhclienttweaks.station.StationPatch",
        "gtnhclienttweaks.ui.SettingsFactory",
        "gtnhclienttweaks.update.UpdateApplier",
    }
    for java in sorted((root / "src").rglob("*.java")):
        text = java.read_text(encoding="utf-8")
        for m in str_re.finditer(text):
            lit = m.group(1)
            if lit is None:
                continue
            if re.search(r"[\u4e00-\u9fff]", lit):
                raise SystemExit(f"Hardcoded Chinese string in {java.relative_to(root)}: {lit}")
            if re.fullmatch(r"(?:key\.)?gtnhclienttweaks\.[A-Za-z0-9_.]+[A-Za-z0-9_]", lit):
                if lit not in class_literals and lit not in en:
                    raise SystemExit(f"Missing lang key in {java.relative_to(root)}: {lit}")

check_lang_files()
packs.validate(json.loads(packs.OUTPUT.read_text(encoding="utf8")))
subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "test", "-p", "test_release_notes.py"],
               cwd=root, check=True)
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
out = root / f"build/GTNH-ClientTweaks-{version}.jar"
pages = out.parent / "pages"
out.parent.mkdir(exist_ok=True)
deps = [next(server.glob("forge-*-universal.jar")),
        server / "libraries/net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar",
        *asm.rglob("*-9.9.1.jar")]
cp = os.pathsep.join(map(str, reversed(deps)))

def compile_sources(folder, dest, path, *extra):
    subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-proc:none", "-encoding", "UTF-8",
                    "-cp", path, "-d", dest, *sorted((root/folder).rglob("*.java")), *extra], check=True)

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

with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
    work = Path(tmp)
    tc_name, tc_bytes = next(pack_mods(("TConstruct-",)))
    tc = work / tc_name
    tc.write_bytes(tc_bytes)
    cp += os.pathsep + str(tc)
    mouse_name, mouse_bytes = next(pack_mods(("lwjgl3ify-",)))
    mouse = work / mouse_name
    mouse.write_bytes(mouse_bytes)
    classes = work / "classes"
    generated = work / "BuildVersion.java"
    generated.write_text('package gtnhclienttweaks; public final class BuildVersion { '
                         f'public static final String VALUE = "{version}"; }}\n', encoding="utf-8")
    # The game supplies LWJGL at runtime. Keep the compile-only API outside the mod jar.
    gl_api = work / "gl-api"
    subprocess.run(["javac", "--release", "8", "-d", gl_api, root / "test/stubs/GL11.java"], check=True)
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
    def verify(*args):
        subprocess.run(["java", "-Xverify:all", "-cp", cp, *args], cwd=work, check=True)

    verify("VerifyPlugin", "01")
    verify("VerifyScale", "test")
    verify("VerifyScale", "restart")
    verify("VerifyStation")
    verify(f"-Duser.home={work}", "VerifyMigration")
    verify("VerifyUpdater")
    for scale, station in [(0,0), (1,0), (0,1), (1,1)]:
        config = work / "config/GTNH-ClientTweaks.properties"
        config.write_text(f"fractionalGuiScale={str(bool(scale)).lower()}\n"
                          f"storageLayoutEnabled={str(bool(station)).lower()}\n")
        verify("VerifyPlugin", f"{scale}{station}")
    # Generate the offline viewer from the same transformed selector tested above.
    layouts, pool, ids = {}, [], {}
    with (work / "layouts.csv").open() as rows:
        for key, count, *values in csv.reader(rows):
            size, scale, header = key.split("/")
            runs = layouts.setdefault(size, {}).setdefault(scale, {}).setdefault(header, [])
            entry = tuple(map(int, values))
            if entry not in ids:
                ids[entry] = len(pool)
                pool.append(entry)
            if runs and runs[-1][1] == ids[entry]:
                runs[-1][0] = int(count)
            else:
                runs.append([int(count), ids[entry]])
    with (work / "metrics.csv").open() as rows:
        metrics = {key: list(map(int, values)) for key, *values in csv.reader(rows)}
    if not metrics or any(layouts[size][scale][h][-1][0] != 1024
                          for size in layouts for scale in layouts[size] for h in ("0", "10")):
        raise ValueError("Incomplete preview data")
    html = (root / "preview.html").read_text(encoding="utf-8").replace("@VERSION@", version)
    for token, payload in (("@DATA@", layouts), ("@POOL@", pool), ("@METRICS@", metrics)):
        html = html.replace(token, json.dumps(payload, separators=(",", ":")))
    preview = out.with_name(out.stem + "-preview.html")
    (work / preview.name).write_bytes(html.replace("\r\n", "\n").encode("utf-8"))
    (work / preview.name).replace(preview)
    pages.mkdir(parents=True, exist_ok=True)
    (pages / "index.html").write_bytes(preview.read_bytes())
    print(preview, len(metrics) * 2 * 1024, "layouts")
    jar.replace(out)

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
    "releaseUrl": f"https://github.com/Embrise/GTNH-ClientTweaks/releases/tag/v{version}" if channel != "dev" else "https://github.com/Embrise/GTNH-ClientTweaks/releases/latest",
    "downloadUrl": f"https://github.com/Embrise/GTNH-ClientTweaks/releases/download/v{version}/{out.name}",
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
    update_payload["history"] = release_history(root, version)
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
elif channel in ("beta", "rc"):
    print("Local preview only. Pages manifest unchanged. Stage with --stable-manifest and --notes.")
print(out)
