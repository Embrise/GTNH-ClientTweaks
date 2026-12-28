"""Verify real official pack fixtures and generate the tested station page."""
import argparse
import hashlib
import io
import os
from pathlib import Path
import stat
import subprocess
import tempfile
import time
import zipfile
from tools import packs, preview, test_environment

def pack_mods(pack, prefixes):
    with zipfile.ZipFile(pack) as z:
        for n in sorted(z.namelist()):
            name = n.split("/")[-1]
            if (n.startswith("mods/") or "/mods/" in n) and name.startswith(prefixes) and name.endswith(".jar"):
                yield name, z.read(n)


def collect_class_fixtures(pack, srg, work):
    with zipfile.ZipFile(srg) as z:
        for path in ("gui/ScaledResolution", "LoadingScreenRenderer", "renderer/EntityRenderer"):
            (work/(Path(path).name+".class")).write_bytes(z.read("net/minecraft/client/"+path+".class"))
    for _, mod_bytes in pack_mods(pack, ("bogosorter-", "angelica-", "NotEnoughItems-", "BetterQuesting-", "modularui-1.")):
        with zipfile.ZipFile(io.BytesIO(mod_bytes)) as mod:
            for file in mod.namelist():
                if file.split("/")[-1] in ("GuiHelper.class", "RenderUtils.class", "AbstractFrame.class", "HUDCaching.class",
                                           "SodiumGameOptionPages.class", "ControlValueFormatter.class", "GuiUtil.class", "SlicedTexture.class","DefaultCompat.class"):
                    (work/file.replace("/", "_")).write_bytes(mod.read(file))
    clips = work / "clips"
    clips.mkdir()
    for _, mod_bytes in pack_mods(pack, ("ServerUtilities-", "appliedenergistics2-", "endercore-", "structurelib-",
                                   "littletiles-", "UniLib-", "gregtech-", "journeymap-", "RandomThings-",
                                   "Opis-", "Waila-", "MrTJPCore-", "malisisdoors-", "IC2NuclearControl-", "guidenh-")):
        with zipfile.ZipFile(io.BytesIO(mod_bytes)) as mod:
            for file in mod.namelist():
                if not file.endswith(".class") or "/shadow/" in file:
                    continue
                data = mod.read(file)
                if b"glScissor" in data or file.endswith("/DisplayScale.class"):
                    (clips / (hashlib.sha256(data).hexdigest() + ".class")).write_bytes(data)


def fresh_official_packs(pack, work):
    fresh_packs = []
    for label in packs.versions():
        archive = pack.with_name(f"GT_New_Horizons_{label}_Java_17-26.zip")
        with zipfile.ZipFile(_real_path(archive, "official static archive")) as z:
            prefix = f"GT New Horizons {label}/.minecraft/"
            game = Path(tempfile.mkdtemp(prefix="新客户端 ", dir=work)) / ".minecraft"
            sample = next(n for n in z.namelist() if n.startswith(prefix + "mods/AFSU-") and n.endswith(".jar"))
            for rel in ("config/GTNewHorizons/dreamcraft.cfg", "config/DreamCoreMod.properties", "mods/sample.jar"):
                dest = game / rel
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(z.read(sample if rel.startswith("mods/") else prefix + rel))
            fresh_packs.extend((label, str(game)))
    return fresh_packs

def verify_packs(work, java_tmp, test_env, cp, pack, srg, java, after_core):
    def verify(*args):
        subprocess.run([java, "-Xverify:all", "-Duser.home=" + str(work),
                        "-Djava.io.tmpdir=" + str(java_tmp), "-cp", cp, *args],
                       cwd=work, env=test_env, check=True)
    if pack is None:
        verify("VerifyStation", "--preview-only")
        return
    collect_class_fixtures(pack, srg, work)
    verify("VerifyScale", "test")
    verify("VerifyScale", "restart")
    verify("VerifyStation")
    fresh = fresh_official_packs(pack, work)
    verify("VerifyMigration", *(["--after-core"] if after_core else []), *fresh)
    print("Official pack samples actually tested: " + ", ".join(fresh[::2]), flush=True)


def _real_path(path, kind):
    path = Path(os.path.abspath(path))
    # Refuse symbolic links / junctions anywhere in the selected verification paths.
    if path.resolve() != path or path.is_symlink():
        raise ValueError(f"{kind} must be a plain path")
    for parent in (path, *path.parents):
        if parent.exists():
            st = parent.lstat()
            if getattr(st, "st_file_attributes", 0) & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0):
                raise ValueError(f"{kind} must not pass through a reparse point")
    return path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--srg", type=Path, required=True)
    parser.add_argument("--classpath", required=True, help="os.pathsep-separated explicit runtime dependency paths")
    parser.add_argument("--java", required=True)
    parser.add_argument("--work-root", type=Path, required=True)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--pack-dir", type=Path)
    mode.add_argument("--compare", action="store_true", help="Regenerate release outputs without pack tests")
    parser.add_argument("--result-dir", type=Path, required=True)
    parser.add_argument("--after-core", action="store_true", help="Shared migration checks already ran via Gradle verifyCore")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    owner = _real_path(args.work_root, "verification root")
    expected_parent = _real_path(root / "build/gradle", "Gradle root")
    result = _real_path(args.result_dir, "result directory")
    if (owner != expected_parent / "project" or result.parent != expected_parent / "results"
            or not result.is_dir() or any(result.iterdir())):
        parser.error("Use the dedicated fresh Gradle verification directories")
    jar = _real_path(args.jar, "candidate JAR")
    classes = _real_path(args.classes, "candidate test classes")
    if not jar.is_file() or not jar.is_relative_to(owner) or not classes.is_relative_to(owner):
        parser.error("Candidate and test classes must belong to the dedicated Gradle output")
    srg = _real_path(args.srg, "SRG input")
    if not srg.is_file() or not (classes / "VerifyScale.class").is_file():
        parser.error("Missing explicit SRG or compatibility test classes")
    runtime = args.classpath.split(os.pathsep)
    def runtime_file(value):
        path = Path(value)
        if not path.is_absolute():
            return False
        native = test_environment.windows_io_path(path)
        return native.is_file() and not native.is_symlink()
    if not runtime or any(not runtime_file(p) for p in runtime):
        parser.error("Runtime classpath must contain explicit existing files (no directories or wildcards)")
    if any(Path(p).resolve() == jar for p in runtime):
        parser.error("Candidate must be supplied only once")
    cp = os.pathsep.join((str(jar), str(classes), *runtime))
    selected = []
    if not args.compare:
        packdir = _real_path(args.pack_dir, "official static pack directory")
        selected = [packdir / f"GT_New_Horizons_{label}_Java_17-26.zip" for label in packs.versions()]
        for archive in selected:
            if not _real_path(archive, "official static archive").is_file():
                parser.error("Missing required static official archive: " + archive.name)
    raw = jar.read_bytes()
    sha = hashlib.sha256(raw).hexdigest()
    version = jar.stem.removeprefix("GTNH-ClientTweaks-")
    start = time.monotonic()
    with tempfile.TemporaryDirectory(prefix="verify-", dir=owner) as name:
        work = Path(name)
        tmp = work / "tmp"
        tmp.mkdir()
        env = test_environment.isolated_env(tmp)
        for key in ("HOME", "USERPROFILE", "LOCALAPPDATA", "APPDATA", "XDG_DATA_HOME"):
            env[key] = str(work)
        env["CLIENTTWEAKS_LARGE_WORLD_TEST"] = "1"
        verify_packs(work, tmp, env, cp, selected[0] if selected else None, srg, args.java, args.after_core)
        preview.generate(root, work, result / jar.name, result / "pages", version)
        if not args.compare:
            subprocess.run(["node", str(root / "test/preview.js"), str(result / "pages/index.html")],
                           cwd=work, env=env, check=True)
        target = result / jar.name
        with target.open("xb") as output:
            output.write(raw)
        page = (result / "pages/index.html").read_bytes()
        if not page or page != (result / (jar.stem + "-preview.html")).read_bytes() or jar.read_bytes() != raw or target.read_bytes() != raw:
            raise ValueError("Tested JAR or generated page changed")
    action = "Candidate comparison outputs generated" if args.compare else "Official pack verification passed"
    print(f"{action}: SHA-256 {sha}, {time.monotonic() - start:.3f}s")


if __name__ == "__main__":
    main()
