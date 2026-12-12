from pathlib import Path
import json, os, re, subprocess, tempfile, zipfile, io

root = Path(__file__).resolve().parent
version = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]["version"]
if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
    raise SystemExit("Expected X.Y.Z in mcmod.info")
changes = (root / "CHANGELOG.md").read_text(encoding="utf-8")
if not next((line for line in changes.splitlines() if line.startswith("## ")), "").startswith(f"## {version} "):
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

with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
    work = Path(tmp)
    tc = work / "TConstruct-1.14.123-GTNH.jar"
    with zipfile.ZipFile(pack) as z:
        tc.write_bytes(z.read(next(n for n in z.namelist() if n.endswith("/mods/" + tc.name))))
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
        (work/"ScaledResolution.class").write_bytes(z.read("net/minecraft/client/gui/ScaledResolution.class"))
    with zipfile.ZipFile(pack) as z:
        for n in z.namelist():
            if n.split("/")[-1].startswith(("bogosorter-1.3.55-", "angelica-2.2.43.", "NotEnoughItems-", "BetterQuesting-", "modularui-1.")) and n.endswith(".jar"):
                with zipfile.ZipFile(io.BytesIO(z.read(n))) as mod:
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
    for scale, station in [(0,0), (1,0), (0,1), (1,1)]:
        config = work / "config/GTNH-ClientTweaks.properties"
        config.write_text(f"fractionalGuiScale={str(bool(scale)).lower()}\n"
                          f"balancedStorage={str(bool(station)).lower()}\n")
        verify("VerifyPlugin", f"{scale}{station}")
    jar.replace(out)
print(out)
