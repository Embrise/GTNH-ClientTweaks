"""Prepare pinned RFG inputs; guard pre-launch Wrapper access for explicit local delivery."""
import argparse
import os
import subprocess
import sys
import hashlib
import io
import json
import re
import stat
from pathlib import Path, PurePosixPath
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
import zipfile

from tools.test_environment import windows_io_path

VERSION_URL = "https://piston-meta.mojang.com/v1/packages/ed5d8789ed29872ea2ef1c348302b0c55e3f3468/1.7.10.json"
CLIENT_URL = "https://launcher.mojang.com/v1/objects/e80d9b3bf5085002218d4be59e668bac718abbc6/client.jar"
SERVER_URL = "https://launcher.mojang.com/v1/objects/952438ac4e01b4d115c5fc38f891710c4941df29/server.jar"
FERNFLOWER_URL = "https://files.minecraftforge.net/fernflower-fix-1.0.zip"
MCP_SRG_URL = "https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp/1.7.10/mcp-1.7.10-srg.zip"
MCP_STABLE_URL = "https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_stable/12-1.7.10/mcp_stable-12-1.7.10.zip"
FORGE_URL = "https://maven.minecraftforge.net/net/minecraftforge/forge/1.7.10-10.13.4.1614-1.7.10/forge-1.7.10-10.13.4.1614-1.7.10-userdev.jar"

# Exact legacy 1.7.10 entry from the already reviewed official index. The global
# latest/version list changes over time and is not a source of approved updates.
VERSION_ENTRY = {"id": "1.7.10", "type": "release", "url": VERSION_URL,
                 "time": "2021-12-15T15:44:05+00:00", "releaseTime": "2014-05-14T17:29:23+00:00"}
INDEX = json.dumps({"latest": {"release": "1.7.10", "snapshot": "1.7.10"},
                    "versions": [VERSION_ENTRY]}, sort_keys=True, separators=(",", ":")).encode("utf8")
# The SHA-pinned official Forge userdev contains six repeated resources.
# RFG uses the last exact-name member. Gradle verifies the resulting tree.
FORGE_USERDEV_SHA = "6ed364c0defdb481a41ef2d99c02d382f16fc42a6ea0ea1c2b849848d8466e91"
FORGE_USERDEV_BYTES = 4353213

DOWNLOAD_LIMIT = 64 * 1024 * 1024
EXTRACT_LIMIT = 128 * 1024 * 1024
HOSTS = {"piston-meta.mojang.com", "launcher.mojang.com", "piston-data.mojang.com",
         "files.minecraftforge.net", "maven.minecraftforge.net"}
URLS = {VERSION_URL, CLIENT_URL, SERVER_URL, FERNFLOWER_URL, MCP_SRG_URL, MCP_STABLE_URL, FORGE_URL}


def allowed_url(url):
    parsed = urlsplit(url)
    return (parsed.scheme == "https" and parsed.hostname in HOSTS and parsed.port in (None, 443)
            and parsed.username is None and parsed.password is None)


class Redirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not allowed_url(newurl):
            raise ValueError("Unexpected RFG download redirect; review source before continuing")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def download(url):
    if url not in URLS or not allowed_url(url):
        raise ValueError("Unpinned RFG download URL")
    # No inherited proxy credentials; the caller explicitly selects preparation.
    opener = build_opener(ProxyHandler({}), Redirects())
    with opener.open(Request(url, headers={"User-Agent": "GTNH-ClientTweaks-build-preparation/1.0"}), timeout=60) as response:
        if not allowed_url(response.geturl()):
            raise ValueError("Unexpected RFG download source")
        raw = response.read(DOWNLOAD_LIMIT + 1)
    if not raw or len(raw) > DOWNLOAD_LIMIT:
        raise ValueError("Unexpected RFG download size")
    print("Received direct RFG input:", urlsplit(url).hostname, urlsplit(url).path.rsplit("/", 1)[-1])
    return raw


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def verify_bytes(raw, entry):
    if (len(raw), digest(raw)) != (entry["bytes"], entry["sha256"]):
        raise ValueError("Pinned RFG input differs: " + entry["path"])


def ordinary(path, directory):
    info = path.lstat()
    if (path.is_symlink() or getattr(info, "st_file_attributes", 0) & 0x400
            or not (stat.S_ISDIR(info.st_mode) if directory else stat.S_ISREG(info.st_mode))):
        raise ValueError("Non-ordinary RFG preparation path")


def ensure_directory(path):
    # Check every existing ancestor before creating a child, never follow a
    # redirected private cache path. This is not an adversarial OS race sandbox.
    if path.parent != path:
        ensure_directory(path.parent)
    if not exists_entry(path):
        try:
            path.mkdir()
        except FileExistsError:
            pass
    ordinary(path, True)


def exists_entry(path):
    try:
        path.lstat()
        return True
    except FileNotFoundError:
        return False


def exclusive_write(path, raw):
    path = windows_io_path(path)
    ensure_directory(path.parent)
    with path.open("xb") as stream:
        stream.write(raw)


def extract(raw, directory, *, forge_userdev=False):
    """Only ordinary contained members; no links, absolute paths or conflicting files."""
    if forge_userdev and (len(raw), digest(raw)) != (FORGE_USERDEV_BYTES, FORGE_USERDEV_SHA):
        raise ValueError("Pinned Forge userdev archive differs")
    directory = windows_io_path(directory)
    ensure_directory(directory)
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        if len(archive.infolist()) > 10000 or sum(n.file_size for n in archive.infolist()) > EXTRACT_LIMIT:
            raise ValueError("RFG archive exceeds extraction limit")
        groups = {}
        for member in archive.infolist():
            # ZipInfo normalizes Windows separators and truncates NUL in filename;
            # orig_filename retains the decoded archive name.
            value = member.orig_filename.rstrip("/")
            if member.orig_filename != member.filename:
                raise ValueError("Noncanonical RFG archive entry")
            parts = PurePosixPath(value).parts
            if (not parts or value.startswith("/") or any(
                    part in ("", ".", "..") or re.search(r'[\\:"<>|?*\x00-\x1f]', part)
                    or part.endswith((".", " "))
                    or re.fullmatch(r"(?i)(CON|PRN|AUX|NUL|COM[1-9鹿虏鲁]|LPT[1-9鹿虏鲁])", part.split(".")[0])
                    for part in value.split("/"))):
                raise ValueError("Unsafe RFG archive entry")
            mode = stat.S_IFMT(member.external_attr >> 16)
            if mode not in (0, stat.S_IFDIR if member.is_dir() else stat.S_IFREG):
                raise ValueError("Unexpected RFG archive file type")
            groups.setdefault(value.casefold(), []).append((value, parts, member))
        for entries in groups.values():
            value, parts, member = entries[-1]
            if len(entries) != 1 and (not forge_userdev or
                    any(name != value or item.is_dir() for name, _, item in entries)):
                raise ValueError("Duplicate RFG archive entry")
            out = directory.joinpath(*parts)
            if member.is_dir():
                ensure_directory(out)
            else:
                content = archive.read(member)
                if exists_entry(out):
                    ensure_directory(out.parent)
                    ordinary(out, False)
                    if out.read_bytes() != content:
                        raise ValueError("Conflicting RFG archive member")
                else:
                    exclusive_write(out, content)


def prepare_direct(root, user):
    manifest = json.loads((root / "gradle/rfg-offline-inputs.json").read_text(encoding="utf8"))
    files, trees = manifest["files"], manifest["trees"]
    # Place a deterministic one-version index and exact original version manifest.
    verify_bytes(INDEX, dict(files[0]["alternative"], path=files[0]["path"]))
    raw = download(VERSION_URL)
    verify_bytes(raw, files[1])
    version = json.loads(raw)
    if (version.get("id") != "1.7.10" or version["downloads"]["client"]["url"] != CLIENT_URL
            or version["downloads"]["server"]["url"] != SERVER_URL):
        raise ValueError("Unexpected verified Minecraft version metadata")
    exclusive_write(user / files[0]["path"], INDEX)
    exclusive_write(user / files[1]["path"], raw)
    for entry, url in zip(files[2:5], (CLIENT_URL, SERVER_URL, FERNFLOWER_URL)):
        raw = download(url)
        verify_bytes(raw, entry)
        exclusive_write(user / entry["path"], raw)
    with zipfile.ZipFile(io.BytesIO(raw)) as ff:
        if ff.getinfo("fernflower.jar").file_size != files[5]["bytes"]:
            raise ValueError("Unexpected pinned fernflower member length")
        jar = ff.read("fernflower.jar")
    verify_bytes(jar, files[5])
    exclusive_write(user / files[5]["path"], jar)
    mcp = user / trees[0]["path"]
    for url in (MCP_SRG_URL, MCP_STABLE_URL):
        extract(download(url), mcp)
    forge = user / trees[1]["path"]
    extract(download(FORGE_URL), forge, forge_userdev=True)
    # Match RFG 2.0.5 userdev handling, including any nested source/resources.
    for name, target in (("sources.zip", "java"), ("resources.zip", "resources")):
        archive = windows_io_path(forge / name)
        if exists_entry(archive):
            ordinary(archive, False)
            extract(archive.read_bytes(), forge / "src/main" / target)
    # The native settings verifier checks the original tree before RFG can
    # consume it; after generation the same verifier checks the complete tree.
    print("RFG direct inputs prepared; Gradle will verify the pinned inputs.")


ROOT = Path(__file__).resolve().parents[1]
MARKER = b"GTNH-ClientTweaks Gradle output v1\n"


def plain(path, directory):
    ordinary(path, directory)
    if path.resolve() != path:
        raise ValueError("Redirected Gradle workspace path")


def workspace(root):
    base = root / "build/gradle"
    plain(root, True)
    for p in (root / "build", base):
        p.mkdir(exist_ok=True)
        plain(p, True)
    owner = base / "owner"
    if not exists_entry(owner):
        if any(base.iterdir()):
            raise ValueError("Unowned Gradle workspace")
        with owner.open("xb") as stream:
            stream.write(MARKER)
    plain(owner, False)
    if owner.read_bytes() != MARKER:
        raise ValueError("Incorrect Gradle workspace marker")
    for name in ("user-home", "home", "tmp", "results"):
        folder = base / name
        folder.mkdir(exist_ok=True)
        plain(folder, True)
    return base


def require_cached_distribution(cache):
    """Do not let Wrapper's pre-Gradle stage download an absent installation."""
    for p in (cache.parent.parent.parent, cache.parent.parent, cache.parent, cache):
        plain(p, True)
    plain(cache / "gradle-9.7.1-bin.zip.ok", False)
    distribution = cache / "gradle-9.7.1"
    # Wrapper itself verifies the pinned ZIP at installation. Use its actual
    # unpacked-cache contract rather than a second full distribution manifest.
    if [p for p in cache.iterdir() if p.is_dir()] != [distribution]:
        raise ValueError("Incomplete cached Gradle distribution")
    plain(distribution, True)
    plain(distribution / "lib", True)
    plain(distribution / "lib/gradle-launcher-9.7.1.jar", False)


def local_gradle(root, *tasks, preparing=False, result=None, candidate=False):
    """Invoke the native Wrapper for explicit setup, install or release only."""
    from tools import privacy_check
    base = workspace(root)
    wrapper = root / "gradle/wrapper/gradle-wrapper.jar"
    properties = wrapper.with_name("gradle-wrapper.properties")
    plain(wrapper, False)
    plain(properties, False)
    if hashlib.sha256(wrapper.read_bytes()).hexdigest() != privacy_check.WRAPPER_SHA \
            or not privacy_check.wrapper_properties_ok(properties.read_bytes()):
        raise ValueError("Unverified Gradle Wrapper distribution configuration")
    user_home = base / "user-home"
    for name in ("init.gradle", "init.gradle.kts", "init.d", "gradle.properties"):
        if exists_entry(user_home / name):
            raise ValueError("Unexpected Gradle user configuration: " + name)
    if not all(os.environ.get(k) for k in ("JAVA_HOME", "JDK8_HOME")):
        raise ValueError("Set JAVA_HOME (JDK25) and JDK8_HOME")
    keys = ("SYSTEMROOT", "WINDIR", "COMSPEC", "PATHEXT", "PATH", "OS",
            "PROCESSOR_ARCHITECTURE", "NUMBER_OF_PROCESSORS", "LANG", "LC_ALL",
            "JAVA_HOME", "JDK8_HOME")
    env = {k: os.environ[k] for k in keys if k in os.environ}
    env.update(GRADLE_USER_HOME=str(user_home), PYTHONDONTWRITEBYTECODE="1",
               PATH=str(Path(env["JAVA_HOME"]) / "bin") + os.pathsep + env.get("PATH", ""))
    for names, folder in ((("HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "XDG_DATA_HOME"), "home"),
                          (("TEMP", "TMP", "TMPDIR"), "tmp")):
        env.update({key: str(base / folder) for key in names})
    if preparing:
        env["CLIENTTWEAKS_GRADLE_PREPARE"] = "1"
    if result is not None:
        env["CLIENTTWEAKS_GRADLE_RESULT"] = str(result)
    if candidate:
        env["CLIENTTWEAKS_RELEASE_CANDIDATE"] = "1"
    # Native Wrapper's --offline is handled after its distribution download.
    # Explicit install/release must stop before Java if the pinned cache is missing.
    if not preparing or tasks != ("--version",):
        cache = user_home / "wrapper/dists/gradle-9.7.1-bin/1w1c7tv4s851m17nbqdsro2tv"
        require_cached_distribution(cache)
    executable = root / ("gradlew.bat" if os.name == "nt" else "gradlew")
    subprocess.run([str(executable), *([] if preparing else ["--offline"]), "--no-scan",
                    "--no-configuration-cache", "--console=plain",
                    "-Duser.home=" + str(base / "home"), "-Djava.io.tmpdir=" + str(base / "tmp"), *tasks],
                   cwd=root, env=env, check=True)


def prepare(root):
    user_home = workspace(root) / "user-home"
    if any(p.name != ".owner" for p in user_home.iterdir()):
        raise ValueError("Use an empty project Gradle cache; preserve an interrupted cache by renaming it before retrying.")
    local_gradle(root, "--version", preparing=True)
    prepare_direct(root, user_home)
    local_gradle(root, "assemble", preparing=True)
    # Reuse the authoritative native verifier in normal offline mode: the
    # original 528-file tree is no longer sufficient after RFG generation.
    local_gradle(root, "help")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", action="store_true", required=True)
    parser.parse_args()
    try:
        prepare(ROOT)
        return 0
    except (OSError, ValueError, subprocess.CalledProcessError) as ex:
        print("Gradle preparation stopped: " + str(ex), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
