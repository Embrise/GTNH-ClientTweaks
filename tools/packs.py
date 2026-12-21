"""Build the offline catalog from one complete set of official modern Java ZIPs."""
import argparse
import hashlib
import io
import json
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "assets/gtnhclienttweaks"
OUTPUT = ASSETS / "packs.json"
FORGE = ("lwjgl3ify.cfg", "GregTech/Client.cfg", "gtnhlib-number-formatting.cfg", "Waila.cfg", "Schematica.cfg")


def versions():
    entries = (ROOT / "tools/versions.txt").read_text(encoding="utf8").split()
    if not entries or sorted(set(entries), key=lambda v: tuple(map(int, v.split(".")))) != entries:
        raise ValueError("Expected unique ordered pack versions")
    return entries


def forge_defaults(text):
    sections = []
    in_list = False
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if in_list:
            in_list = line != ">"
        elif line.endswith("<") and "=" not in line:
            in_list = True
        elif line.endswith("{") and "=" not in line:
            sections.append(line[:-1].strip())
        elif line == "}":
            sections.pop()
        elif sections and re.fullmatch(r"[BIDS]:[\w.]+=(?:true|false|[\d.]+|[A-Z_]+)", line):
            key, value = line.split("=")
            yield ".".join([*sections, key]), value
    if sections or in_list:
        raise ValueError("Unclosed Forge section")


def quality_defaults(pack, root):
    config = root + "config/angelica-options.json"
    if config in pack.namelist():
        raise ValueError("Review explicit Angelica overrides before adding this version")
    jar, = [n for n in pack.namelist() if n.startswith(root + "mods/angelica-") and n.endswith(".jar")]
    # Check both base and Java 17 classes without executing any mod code.
    name = "me/jellysquid/mods/sodium/client/gui/SodiumGameOptions$QualitySettings.class"
    with zipfile.ZipFile(io.BytesIO(pack.read(jar))) as mod, tempfile.TemporaryDirectory() as tmp:
        file = Path(tmp) / "QualitySettings.class"
        defaults = None
        for prefix in ("", "META-INF/versions/17/"):
            file.write_bytes(mod.read(prefix + name))
            code = subprocess.check_output(["javap", "-c", str(file)], text=True)
            grass = re.findall(r"getstatic .*GraphicsQuality\.(\w+):.*\s+\d+: putfield .*// Field grassQuality:", code)
            blend = re.findall(r"(?:iconst_|bipush\s+)(\d+)\s+\d+: putfield .*// Field biomeBlendRadius:", code)
            if len(grass) != 1 or len(blend) != 1 or grass[0] not in ("DEFAULT", "FAST", "FANCY") or int(blend[0]) > 7:
                raise ValueError(f"Review Angelica defaults in {jar}")
            current = {"grass_quality": grass[0], "biome_blend_radius": blend[0]}
            if prefix and current != defaults:
                raise ValueError(f"Java-specific defaults in {jar}")
            defaults = current
    return defaults


def identities(data):
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        try:
            meta = json.loads(jar.read("mcmod.info").decode("utf-8-sig"), strict=False)
            if isinstance(meta, dict):
                meta = meta["modList"]
            return sorted({item["modid"] for item in meta if isinstance(item["modid"], str)})
        except (KeyError, TypeError, ValueError):
            return []  # Hash still identifies the original archive.


def generate(directory):
    supported = versions()
    files = {v: directory / f"GT_New_Horizons_{v}_Java_17-26.zip" for v in supported}
    missing = [v for v, p in files.items() if not p.is_file()]
    if missing:
        raise ValueError("Missing official client ZIPs: " + ", ".join(missing))
    defaults, jars = {}, {}
    for version, file in files.items():
        root = f"GT New Horizons {version}/.minecraft/"
        with zipfile.ZipFile(file) as pack:
            settings = {"config/angelica-options.json": quality_defaults(pack, root)}
            for name in FORGE:
                path = "config/" + name
                if root + path in pack.namelist():
                    settings[path] = dict(forge_defaults(pack.read(root + path).decode("utf8")))
            if not settings["config/lwjgl3ify.cfg"] or "config/GregTech/Client.cfg" not in settings:
                raise ValueError(f"Incomplete pack {version}")
            for path, fields in settings.items():
                for key, value in fields.items():
                    defaults.setdefault(path, {}).setdefault(key, {})[version] = value
            count = 0
            for name in sorted(pack.namelist()):
                rel = name.removeprefix(root)
                if rel == name or not re.fullmatch(r"mods/(?:1\.7\.10/)?[^/]+\.jar(?:\.disabled)?", rel, re.I):
                    continue
                data = pack.read(name)
                digest = hashlib.sha256(data).hexdigest()
                if digest not in jars:
                    jars[digest] = {"ids": identities(data), "versions": []}
                jars[digest]["versions"].append(version)
                if rel.lower().endswith(".disabled"):
                    jars[digest].setdefault("disabled", []).append(version)
                count += 1
            if not count:
                raise ValueError(f"No mods in {version}")
            print(version, count, "JARs")
    for fields in defaults.values():
        for key, values in fields.items():
            if len(values) == len(files) and len(set(values.values())) == 1:
                fields[key] = next(iter(values.values()))
    return {"versions": supported, "defaults": defaults, "mods": jars}


def validate(data):
    if data["versions"] != versions() or not data["defaults"]:
        raise ValueError("Regenerate the pack catalog")
    for version in versions():
        for path in ("config/lwjgl3ify.cfg", "config/GregTech/Client.cfg", "config/angelica-options.json"):
            if not data["defaults"].get(path):
                raise ValueError(f"Missing default group {path}")
        if not any(version in mod["versions"] and "dreamcraft" in mod["ids"] for mod in data["mods"].values()):
            raise ValueError("Missing GTNH core for " + version)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    data = generate(parser.parse_args().directory)
    validate(data)
    # One complete snapshot, never replace the current resource on extraction failure.
    tmp = OUTPUT.with_suffix(".tmp")
    header = json.dumps({k: data[k] for k in ("versions", "defaults")}, sort_keys=True, indent=2)
    entries = [f'    "{digest}": {json.dumps(mod, sort_keys=True)}' for digest, mod in sorted(data["mods"].items())]
    tmp.write_text(header[:-2] + ',\n  "mods": {\n' + ",\n".join(entries) + "\n  }\n}\n",
                   encoding="utf8", newline="\n")
    tmp.replace(OUTPUT)
