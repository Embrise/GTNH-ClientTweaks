"""Build the offline catalog from one complete set of official modern Java ZIPs."""
import argparse
import hashlib
import io
import json
import math
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "assets/gtnhclienttweaks"
OUTPUT = ASSETS / "packs.json"
FORGE = ("lwjgl3ify.cfg", "GregTech/Client.cfg", "gtnhlib-number-formatting.cfg", "Waila.cfg", "Schematica.cfg")
FORGE_KEY_RE = re.compile(r'^([BIDS]:(?:"[^"\r\n=]+"|[^\s=]+))=(.*)$')
GAMEPLAY_CFGS = {
    "config/GregTech/Pollution.cfg": (
        'pollution.B:"Activate Pollution"',
        "pollution.B:furnacesPollute",
        "pollution.B:railcraftPollutes",
        "pollution.B:rocketsPollute",
        "pollution.B:pollutionBlockRecolor",
    ),
    "config/GregTech/GregTech.cfg": (
        "gregtech.machines.B:machineExplosions",
        "gregtech.machines.B:machineFireExplosions",
        "gregtech.machines.B:machineRainExplosions",
        "gregtech.machines.B:machineThunderExplosions",
        "gregtech.machines.B:machineNonWrenchExplosions",
        "gregtech.machines.B:machineFlammable",
        "gregtech.machines.B:machineWireFire",
        "gregtech.general.B:enableCleanroom",
        "gregtech.general.B:timber",
        "gregtech.general.B:harderMobSpawner",
        "gregtech.general.B:lowGravProcessing",
    ),
    "config/AppliedEnergistics2/AppliedEnergistics2.cfg": (
        "features.networkfeatures.B:Channels",
    ),
    "config/Thaumcraft.cfg": (
        "general.B:wuss_mode",
        "general.B:biome_taint_from_flux",
        "general.I:biome_taint_spread",
    ),
    "config/WarpTheory.cfg": (
        "general.B:wussMode",
        "general.B:addWarpEffects",
    ),
    "config/SpiceOfLife.cfg": (
        " main .B:food.modifier.enabled",
    ),
    "config/RandomThings.cfg": (
        "settings.D:BloodMoonChance",
        "settings.B:BloodMoonNoSleep",
    ),
    "config/InfernalMobs.cfg": (
        "general.I:eliteRarity",
        "general.I:ultraRarity",
        "general.I:infernoRarity",
    ),
}


# Existing official JAR evidence: HEE CompendiumEventsClient.<init>,
# GT ArmorActionManager.init and DE KeyInputHandler.<init> in dreamcraft's
# corresponding GTNH core. These are recorded observations, not inferred
# from the latest version or from a player's options.txt.
REGISTERED_KEYS = {
    "key_key.openCompendium": {"2.9.0": "25", "2.9.1": "0", "2.9.2": "0", "2.9.3": "0"},
    "key_key.gt.open_radial_menu": {"2.9.0": "24", "2.9.1": "24", "2.9.2": "24", "2.9.3": "0"},
    "key_key.placeItem": {"2.9.0": "47", "2.9.1": "0", "2.9.2": "0", "2.9.3": "0"},
}


def registered_key_defaults(supported):
    return {key: {version: value for version, value in observed.items() if version in supported}
            for key, observed in REGISTERED_KEYS.items() if any(version in supported for version in observed)}


def versions():
    entries = (ROOT / "tools/versions.txt").read_text(encoding="utf8").split()
    if not entries or sorted(set(entries), key=lambda v: tuple(map(int, v.split(".")))) != entries:
        raise ValueError("Expected unique ordered pack versions")
    return entries


FORGE_FULL_KEY_RE = re.compile(r'^(.+)\.([BIDS]:(?:"[^"\r\n=]+"|[^\s=]+))$')
FORGE_DEFAULT_KEY_RE = re.compile(r"^[BIDS]:[\w.]+$")
FORGE_DEFAULT_VAL_RE = re.compile(r"^(?:true|false|[\d.]+|[A-Z_]+)$")


def forge_defaults(text):
    entries = forge_cfg_entries(text)
    if entries is None:
        raise ValueError("Unclosed Forge section")
    for full_key, value in entries.items():
        match = FORGE_FULL_KEY_RE.fullmatch(full_key)
        if match and FORGE_DEFAULT_KEY_RE.fullmatch(match.group(2)) and FORGE_DEFAULT_VAL_RE.fullmatch(value):
            yield full_key, value


def forge_cfg_entries(text):
    """Parse scalar Forge .cfg entries (supports quoted sections and keys). Returns None if malformed."""
    if text.startswith("\ufeff"):
        text = text[1:]
    sections = []
    entries = {}
    in_list = False
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if in_list:
            in_list = line != ">"
            continue
        if line.endswith("<") and "=" not in line:
            in_list = True
            continue
        if line.endswith("{") and "=" not in line:
            sec = line[:-1].strip()
            if len(sec) >= 2 and sec[0] == '"' and sec[-1] == '"':
                sec = sec[1:-1]
            if not sec or "." in sec or '"' in sec:
                return None
            sections.append(sec)
        elif line == "}":
            if not sections:
                return None
            sections.pop()
        elif sections:
            match = FORGE_KEY_RE.fullmatch(line)
            if not match:
                continue
            raw_key, raw_val = match.group(1), match.group(2).strip()
            kind = raw_key[0]
            if kind == "B":
                valid = raw_val in ("true", "false")
            elif kind == "I":
                valid = re.fullmatch(r"-?\d+", raw_val) is not None
            elif kind == "D":
                try:
                    valid = math.isfinite(float(raw_val))
                except ValueError:
                    valid = False
            else:
                valid = len(raw_val) <= 4096 and all(ord(c) >= 32 for c in raw_val)
            if valid:
                entries[".".join([*sections, raw_key])] = raw_val
    if sections or in_list:
        return None
    return entries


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
            for path, allow_keys in GAMEPLAY_CFGS.items():
                if root + path not in pack.namelist():
                    raise ValueError(f"Missing gameplay config {path} in {version}")
                parsed = forge_cfg_entries(pack.read(root + path).decode("utf8"))
                if parsed is None:
                    raise ValueError(f"Malformed Forge config {path} in {version}")
                missing_keys = [k for k in allow_keys if k not in parsed]
                if missing_keys:
                    raise ValueError(f"Missing gameplay keys in {path} ({version}): {', '.join(missing_keys)}")
                settings[path] = {k: parsed[k] for k in allow_keys}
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
    # Keep explicit per-version evidence, even when all observed values match.
    defaults["options.txt"] = registered_key_defaults(supported)
    return {"versions": supported, "defaults": defaults, "mods": jars}


def validate(data):
    if data["versions"] != versions() or not data["defaults"]:
        raise ValueError("Regenerate the pack catalog")
    if data["defaults"].get("options.txt") != registered_key_defaults(data["versions"]):
        raise ValueError("Missing or invalid verified registration key defaults")
    for version in versions():
        for path in ("config/lwjgl3ify.cfg", "config/GregTech/Client.cfg", "config/angelica-options.json"):
            if not data["defaults"].get(path):
                raise ValueError(f"Missing default group {path}")
        for path, allow_keys in GAMEPLAY_CFGS.items():
            group = data["defaults"].get(path)
            if not isinstance(group, dict):
                raise ValueError(f"Missing gameplay default group {path}")
            for key in allow_keys:
                rule = group.get(key)
                if isinstance(rule, dict):
                    if version not in rule:
                        raise ValueError(f"Missing {path} {key} for {version}")
                elif not isinstance(rule, str):
                    raise ValueError(f"Missing {path} {key}")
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
