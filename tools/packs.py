"""Build the offline catalog from one complete set of official modern Java ZIPs."""
import argparse
import gzip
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
CFG_OUTPUT = ASSETS / "pack-cfgs.json.gz"
CFG_EXCLUDED = {"config/defaultserverlist.cfg"}
FORGE = ("lwjgl3ify.cfg", "GregTech/Client.cfg", "gtnhlib-number-formatting.cfg", "Waila.cfg", "Schematica.cfg")
FORGE_KEY_RE = re.compile(r'^([BIDS]:(?:"[^"\r\n=]+"|[^\s=]+))=(.*)$')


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


def generate_cfgs(directory):
    supported = versions()
    files = {v: directory / f"GT_New_Horizons_{v}_Java_17-26.zip" for v in supported}
    missing = [v for v, p in files.items() if not p.is_file()]
    if missing:
        raise ValueError("Missing official client ZIPs: " + ", ".join(missing))
    file_hashes, file_keys = {}, {}
    for version, file in files.items():
        root = f"GT New Horizons {version}/.minecraft/"
        count = 0
        with zipfile.ZipFile(file) as pack:
            for name in sorted(pack.namelist()):
                if name.endswith("/"):
                    continue
                rel = name.removeprefix(root)
                if rel == name or not rel.startswith("config/") or not rel.lower().endswith(".cfg"):
                    continue
                if rel in CFG_EXCLUDED:
                    continue
                data = pack.read(name)
                try:
                    text = data.decode("utf8")
                except UnicodeDecodeError:
                    continue
                entries = forge_cfg_entries(text)
                if not entries:
                    continue
                file_hashes.setdefault(rel, {})[version] = hashlib.sha256(data).hexdigest()
                keys_map = file_keys.setdefault(rel, {})
                for key, val in entries.items():
                    keys_map.setdefault(key, {})[version] = val
                count += 1
        print(version, count, "Forge .cfg files")
    out_files = {}
    for rel in sorted(file_hashes):
        hashes = file_hashes[rel]
        hash_entry = next(iter(hashes.values())) if len(hashes) == len(supported) and len(set(hashes.values())) == 1 else dict(sorted(hashes.items()))
        out_keys = {}
        for key in sorted(file_keys[rel]):
            vals = file_keys[rel][key]
            if len(vals) == len(supported) and len(set(vals.values())) == 1:
                out_keys[key] = next(iter(vals.values()))
            else:
                out_keys[key] = dict(sorted(vals.items()))
        out_files[rel] = {"hash": hash_entry, "keys": out_keys}
    return {"versions": supported, "files": out_files}


def load_cfgs(path=CFG_OUTPUT):
    with gzip.open(path, "rt", encoding="utf8") as f:
        return json.load(f)


def write_cfgs(cfg_data, path=CFG_OUTPUT):
    payload = (json.dumps(cfg_data, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n").encode("utf8")
    tmp = path.with_suffix(path.suffix + ".tmp")
    with tmp.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
            gz.write(payload)
    tmp.replace(path)


def validate_cfgs(cfg_data):
    supported = versions()
    if cfg_data.get("versions") != supported:
        raise ValueError("Regenerate the pack .cfg catalog")
    files = cfg_data.get("files")
    if not isinstance(files, dict) or not files:
        raise ValueError("Empty pack .cfg catalog")
    for excluded in CFG_EXCLUDED:
        if excluded in files:
            raise ValueError(f"Excluded config present in catalog: {excluded}")
    pollution = files.get("config/GregTech/Pollution.cfg")
    if not isinstance(pollution, dict):
        raise ValueError("Missing config/GregTech/Pollution.cfg in catalog")
    pol_key = pollution.get("keys", {}).get('pollution.B:"Activate Pollution"')
    if isinstance(pol_key, dict):
        if any(v not in pol_key for v in supported):
            raise ValueError("Incomplete pollution default across supported versions")
    elif not isinstance(pol_key, str):
        raise ValueError("Missing pollution default key in catalog")
    for rel, entry in files.items():
        if not isinstance(entry, dict) or not entry.get("hash") or not isinstance(entry.get("keys"), dict) or not entry["keys"]:
            raise ValueError(f"Invalid catalog entry for {rel}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    directory = parser.parse_args().directory
    data = generate(directory)
    validate(data)
    cfg_data = generate_cfgs(directory)
    validate_cfgs(cfg_data)
    # One complete snapshot per resource, never replace current resources on extraction failure.
    tmp = OUTPUT.with_suffix(".tmp")
    header = json.dumps({k: data[k] for k in ("versions", "defaults")}, sort_keys=True, indent=2)
    entries = [f'    "{digest}": {json.dumps(mod, sort_keys=True)}' for digest, mod in sorted(data["mods"].items())]
    tmp.write_text(header[:-2] + ',\n  "mods": {\n' + ",\n".join(entries) + "\n  }\n}\n",
                   encoding="utf8", newline="\n")
    tmp.replace(OUTPUT)
    write_cfgs(cfg_data, CFG_OUTPUT)
