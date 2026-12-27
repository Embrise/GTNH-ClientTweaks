"""Shared real-product checks for the Python and Gradle build paths.

Python and Gradle provide their already-built candidates; this module never builds or installs them.
"""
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
from tools import packs, preview, test_environment, provenance

def pack_mods(pack, prefixes):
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


def fresh_official_packs(pack, work, require_all=False):
    fresh_packs = []
    if pack is not None and pack.is_file():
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
    if require_all and len(fresh_packs) != 2 * len(packs.versions()):
        raise ValueError("Missing required official pack samples")
    return fresh_packs

def run_product_checks(root, work, java_tmp, test_env, cp, pack, srg,
                       mark_phase, java="java", require_all_packs=False):
    """Run existing JVM regressions against the supplied classpath.

    With no official archive, only the synthetic/core candidate tests are run.
    The caller must not call preview.generate without fixture-dependent Station.
    """
    if pack is not None:
        collect_class_fixtures(pack, srg, work)
        mark_phase("test compile and official class fixtures")
    else:
        print("Official class fixtures: NOT RUN (normal check; fullVerification requires four static archives)",
              flush=True)

    def verify(*args):
        subprocess.run([java, "-Xverify:all", "-Duser.home=" + str(work),
                        "-Djava.io.tmpdir=" + str(java_tmp), "-cp", cp, *args],
                       cwd=work, env=test_env, check=True)

    verify("VerifyPlugin", "01")
    if pack is not None:
        verify("VerifyScale", "test")
        verify("VerifyScale", "restart")
        verify("VerifyStation")
        mark_phase("plugin, scaling and station tests")
    else:
        # The restart assertion depends on state written by the full scale test.
        mark_phase("plugin tests (official scale/station/restart NOT RUN)")

    fresh = fresh_official_packs(pack, work, require_all_packs)
    verify("VerifyMigration", *fresh)
    labels = fresh[::2]
    mark_phase("migration tests including available official pack samples")
    print("Official pack samples actually tested: " + (", ".join(labels) or "NONE"), flush=True)
    verify("VerifyUpdater", str(root / "test/version-cases.tsv"))
    mark_phase("updater tests")
    for scale, station in [(0, 0), (1, 0), (0, 1), (1, 1)]:
        config = work / "config/GTNH-ClientTweaks.properties"
        config.write_text(f"fractionalGuiScale={str(bool(scale)).lower()}\n"
                          f"storageLayoutEnabled={str(bool(station)).lower()}\n")
        verify("VerifyPlugin", f"{scale}{station}")
    mark_phase("plugin configuration combinations")
    return labels


def _real_path(path, kind):
    path = Path(os.path.abspath(path))
    # Refuse symbolic links / junctions anywhere in the path used for B writes.
    if path.resolve() != path or path.is_symlink():
        raise ValueError(f"{kind} must be a plain path")
    for parent in (path, *path.parents):
        if parent.exists():
            st = parent.lstat()
            if getattr(st, "st_file_attributes", 0) & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0):
                raise ValueError(f"{kind} must not pass through a reparse point")
    return path


def _check_jar(jar):
    with zipfile.ZipFile(jar) as z:
        all_names = z.namelist()
        if len(all_names) != len(set(all_names)):
            raise ValueError("Duplicate candidate JAR entries")
        if z.testzip() is not None:
            raise ValueError("Candidate JAR failed CRC")
        required = {"META-INF/MANIFEST.MF", "mcmod.info", "station.bin",
                    "gtnhclienttweaks/Plugin.class", "gtnhclienttweaks/common/BuildVersion.class",
                    "gtnhclienttweaks/update/UpdateApplier.class"}
        names = {n for n in all_names if not n.endswith("/")}
        if not required <= names:
            raise ValueError("Candidate JAR lacks required production entries")
        for n in names:
            if n.endswith(".class") and not n.startswith("gtnhclienttweaks/"):
                raise ValueError("Unexpected external or test class in candidate JAR")
            if n.endswith(".class") or n == "station.bin":
                data = z.read(n)
                if data[:4] != b"\xca\xfe\xba\xbe" or data[6:8] != b"\x00\x34":
                    raise ValueError("Non-Java-8 class in candidate JAR")
    return hashlib.sha256(jar.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description="Verify a real Gradle-built candidate (never builds A)")
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--srg", type=Path, required=True)
    parser.add_argument("--classpath", required=True, help="os.pathsep-separated explicit runtime dependency paths")
    parser.add_argument("--java", required=True)
    parser.add_argument("--work-root", type=Path, required=True,
                        help="Already-owned Gradle output root (not the shared build directory)")
    parser.add_argument("--pack-dir", type=Path, help="Explicit static directory containing all four known archive names")
    parser.add_argument("--full", action="store_true")
    parser.add_argument("--result-dir", type=Path, help="Existing fresh owned result directory for a full check")
    args = parser.parse_args()
    if args.full != bool(args.pack_dir):
        parser.error("--full and --pack-dir must be supplied together")
    root = Path(__file__).resolve().parents[1]
    owner = _real_path(args.work_root, "verification root")
    expected_parent = _real_path(root / "build" / "gradle", "dedicated Gradle root")
    if not owner.is_relative_to(expected_parent) or owner == expected_parent or not owner.is_dir():
        parser.error("--work-root must be an existing dedicated Gradle output below build/gradle")
    result_directory = None
    if args.result_dir:
        if not args.full:
            parser.error("--result-dir requires full verification")
        result_directory = _real_path(args.result_dir, "persistent result directory")
        if (result_directory.parent != expected_parent / "results"
                or not result_directory.is_dir() or any(result_directory.iterdir())):
            parser.error("Persistent result directory must be a fresh plain Gradle result directory")
    jar = _real_path(args.jar, "candidate JAR")
    classes = _real_path(args.classes, "candidate test classes")
    if not jar.is_file() or not jar.is_relative_to(owner) or not classes.is_relative_to(owner):
        parser.error("Candidate and test classes must belong to the dedicated Gradle output")
    srg = _real_path(args.srg, "SRG input")
    if not srg.is_file() or not (classes / "VerifyPlugin.class").is_file():
        parser.error("Missing explicit SRG or compatibility test classes")
    runtime = args.classpath.split(os.pathsep)
    def runtime_file(value):
        path = Path(value)
        if not path.is_absolute():
            return False
        prefix = chr(92) * 2 + chr(63) + chr(92)
        native = Path(prefix + str(path)) if os.name == "nt" and not str(path).startswith(prefix) else path
        return native.is_file() and not native.is_symlink()
    if not runtime or any(not runtime_file(p) for p in runtime):
        parser.error("Runtime classpath must contain explicit existing files (no directories or wildcards)")
    if any(Path(p).resolve() == jar for p in runtime):
        parser.error("Candidate must be supplied only once")
    cp = os.pathsep.join((str(classes), str(jar), *runtime))
    pack = None
    if args.full:
        packdir = _real_path(args.pack_dir, "official static pack directory")
        labels = packs.versions()
        selected = [packdir / f"GT_New_Horizons_{label}_Java_17-26.zip" for label in labels]
        for label, archive in zip(labels, selected):
            if not archive.is_file() or archive.is_symlink():
                parser.error(f"Missing required static official archive: {label}; fullVerification NOT COMPLETE")
        pack = selected[0]
    observation = provenance.snapshot(root, public_candidate=os.environ.get("CLIENTTWEAKS_RELEASE_CANDIDATE") == "1")
    version = observation["machineVersion"]
    provenance.validate_candidate(root, jar, observation)
    expected_sha = _check_jar(jar)
    with zipfile.ZipFile(jar) as z:
        # A test fixture must not shadow any production class in the candidate.
        if any((classes / name).exists() for name in z.namelist() if name.endswith(".class")):
            parser.error("Compatibility test classes shadow production classes")
    print(f"Verifying Gradle candidate SHA-256 {expected_sha}; full={args.full}", flush=True)
    start = previous = time.monotonic()

    def mark_phase(label):
        nonlocal previous
        now = time.monotonic()
        print(f"Timing Gradle {label}: {now - previous:.3f}s", flush=True)
        previous = now

    # Only remove this brand-new owned workspace. Never remove a previous run.
    with tempfile.TemporaryDirectory(prefix="verify-", dir=owner) as name:
        work = Path(name)
        tmp = work / "tmp"
        tmp.mkdir()
        env = test_environment.isolated_env(tmp)
        for key in ("HOME", "USERPROFILE", "LOCALAPPDATA", "APPDATA", "XDG_DATA_HOME"):
            env[key] = str(work)
        env["CLIENTTWEAKS_LARGE_WORLD_TEST"] = "1" if args.full else "0"
        env["PYTHONDONTWRITEBYTECODE"] = "1"
        run_product_checks(root, work, tmp, env, cp, pack, srg, mark_phase,
                           java=args.java, require_all_packs=args.full)
        if args.full:
            result = result_directory if result_directory else work / "result"
            if result_directory is None:
                result.mkdir()
            preview.generate(root, work, result / jar.name, result / "pages", version)
            subprocess.run(["node", str(root / "test/preview.js"),
                            str(result / "pages/index.html")], cwd=work, env=env, check=True)
            mark_phase("UI layouts and Node presets")
            if result_directory is not None:
                # Copy the exact tested JAR, never a second product build.
                target = result / jar.name
                with jar.open("rb") as source, target.open("xb") as output:
                    import shutil
                    shutil.copyfileobj(source, output)
                if _check_jar(target) != expected_sha:
                    raise ValueError("Persistent candidate JAR differs from tested original")
        else:
            print("1 GiB ZIP, official Scale/Station, four official archives and UI preview: "
                  "NOT RUN; use fullVerification", flush=True)
    if _check_jar(jar) != expected_sha:
        raise ValueError("Candidate changed during verification")
    print(f"Gradle {'FULL' if args.full else 'NORMAL'} candidate verification PASSED "
          f"SHA-256 {expected_sha}, {time.monotonic() - start:.3f}s", flush=True)


if __name__ == "__main__":
    main()
