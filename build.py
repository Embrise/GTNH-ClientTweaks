from pathlib import Path
import csv, json, os, re, subprocess, tempfile, zipfile, io

root = Path(__file__).resolve().parent
version = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["version"]
if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-dev[1-9][0-9]*)?", version):
    raise SystemExit("Expected X.Y.Z or X.Y.Z-devN in mcmod.info")
if "-dev" not in version:
    changes = (root / "CHANGELOG.md").read_text(encoding="utf-8")
    headings = [line for line in changes.splitlines() if line.startswith("## ")]
    if any("-dev" in line for line in headings):
        raise SystemExit("CHANGELOG.md must contain releases only")
    if not headings or not headings[0].startswith(f"## {version} "):
        raise SystemExit(f"Add the {version} entry at the top of CHANGELOG.md")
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
out.parent.mkdir(exist_ok=True)
deps = [next(server.glob("forge-*-universal.jar")),
        server / "libraries/net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar",
        *asm.rglob("*-9.9.1.jar")]
cp = os.pathsep.join(map(str, reversed(deps)))

def compile_sources(folder, dest, path, *extra):
    subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-proc:none", "-encoding", "UTF-8",
                    "-cp", path, "-d", dest, *sorted((root/folder).glob("*.java")), *extra], check=True)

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
    classes = work / "classes"
    generated = work / "BuildVersion.java"
    generated.write_text('package gtnhclienttweaks; final class BuildVersion { '
                         f'static final String VALUE = "{version}"; }}\n', encoding="utf-8")
    compile_sources("src", classes, os.pathsep.join((str(srg),str(srg.with_name("recompiled_minecraft-1.7.10.jar")),cp)), generated)
    compile_sources("template", work/"template", os.pathsep.join((cp,str(classes),str(srg))))
    jar = work / out.name
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("META-INF/MANIFEST.MF", f"Manifest-Version: 1.0\r\nImplementation-Version: {version}\r\n"
                   "FMLCorePlugin: gtnhclienttweaks.Plugin\r\nFMLCorePluginContainsFMLMod: true\r\n\r\n")
        z.write(work/"template/tconstruct/tools/gui/CraftingStationGui.class", "station.bin")
        z.write(root/"mcmod.info", "mcmod.info")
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
    def verify(*args):
        subprocess.run(["java", "-Xverify:all", "-cp", cp, *args], cwd=work, check=True)

    verify("VerifyPlugin", "11")
    verify("VerifyScale", "test")
    verify("VerifyScale", "restart")
    verify("VerifyStation")
    verify("VerifyMigration")
    for scale, station in [(0,0), (1,0), (0,1), (1,1)]:
        config = work / "config/GTNH-ClientTweaks.properties"
        config.write_text(f"fractionalGuiScale={str(bool(scale)).lower()}\n"
                          f"balancedStorage={str(bool(station)).lower()}\n")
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
    (work / preview.name).write_text(html, encoding="utf-8")
    (work / preview.name).replace(preview)
    (root / "docs/index.html").write_bytes(preview.read_bytes())
    print(preview, len(metrics) * 2 * 1024, "layouts")
    jar.replace(out)
print(out)
