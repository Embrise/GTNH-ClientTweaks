"""Local release checks by default. Only --publish VERSION can change remotes."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile

from tools.privacy_check import issues
from tools.release_notes import published_history, release_notes
from tools.release_identity import ORIGIN, REPO, identity_from_item, release_identity
from tools.version import parse_version

ROOT = Path(__file__).resolve().parent
BUILD = ROOT / "build"
API = "https://" + "api.github.com/repos/" + REPO + "/releases"
SITE = "https://embrise.github.io/GTNH-ClientTweaks/"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def git(*args, data=None, env=None):
    return subprocess.run(["git", *args], cwd=ROOT, check=True, input=data,
                          stdout=subprocess.PIPE, env=env).stdout


def check_build(*, pack_dir=None, pages_base=None, notes=None, env=None):
    from tools import gradle_bootstrap
    from tools.version import internal_version
    from tools.release_notes import write_candidate_materials
    if pack_dir is None:
        raise ValueError("Gradle full verification requires --pack-dir with four official archives")
    if pages_base:
        subprocess.run([sys.executable, "-B", "tools/privacy_check.py", "worktree"],
                       cwd=ROOT, env=env, check=True)
    source = (ROOT / "mcmod.info").read_bytes()
    metadata = unique_json(source)
    version = metadata[0]["version"] if pages_base else internal_version(metadata[0]["version"])
    base = gradle_bootstrap.workspace(ROOT)
    folder = Path(tempfile.mkdtemp(prefix="verified-", dir=base / "results"))
    pack_dir = local_output(Path(pack_dir), directory=True)
    gradle_bootstrap.local_gradle(ROOT, "fullVerification", "-PpackDir=" + str(pack_dir),
                                  result=folder, candidate=bool(pages_base))
    artifact = ordinary_file(local_output(folder / ("GTNH-ClientTweaks-" + version + ".jar")))
    raw = artifact.read_bytes()
    validate_inputs(ordinary_file(local_output(artifact.with_name(artifact.stem + "-inputs.json"))).read_bytes(), raw)
    # Public metadata must be byte-identical to the reviewed source; internal
    # builds may only derive their version, not change other metadata.
    if pages_base:
        jar_entries(raw, source, version)
        write_candidate_materials(ROOT, folder, pages_base, notes, read_git=local_git)
    else:
        with zipfile.ZipFile(io.BytesIO(raw)) as jar:
            actual = jar.read("mcmod.info")
        metadata[0]["version"] = version
        require(canonical_json(unique_json(actual)) == canonical_json(metadata), "Internal JAR metadata differs")
        jar_entries(raw, actual, version)
    require(artifact.read_bytes() == raw and (ROOT / "mcmod.info").read_bytes() == source,
            "Candidate or source metadata changed during full verification")
    print("OK Gradle full verification + persistent preview", flush=True)
    return folder


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def unique_json(raw):
    def object_pairs(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, "Duplicate JSON field in release metadata")
            result[key] = value
        return result
    def invalid_number(_):
        raise ValueError("Invalid JSON numeric constant in release metadata")
    return json.loads(raw, object_pairs_hook=object_pairs, parse_constant=invalid_number)


def canonical_json(value):
    # Keep JSON scalar types distinct (Python otherwise equates True, 1 and 1.0).
    return json.dumps(value, sort_keys=True, ensure_ascii=False, allow_nan=False, separators=(",", ":"))


def download(url, limit):
    with urllib.request.urlopen(url, timeout=45) as response:
        raw = response.read(limit + 1)
    require(len(raw) <= limit, "Unexpected response size")
    return raw


def wait_for(read, expected, attempts=12):
    for attempt in range(attempts):
        try:
            if read() == expected:
                return
        except urllib.error.HTTPError as error:
            if error.code not in (404, 502, 503, 504):
                raise
        except (urllib.error.URLError, TimeoutError):
            pass
        if attempt + 1 < attempts:
            time.sleep(10)
    raise ValueError("Public verification timed out. Retry the same command.")


def github():
    raw = git("credential", "fill", data=b"protocol=https\nhost=github.com\n\n")
    auth = dict(line.split(b"=", 1) for line in raw.splitlines() if b"=" in line)[b"password"].decode()

    def request(path, payload=None, method=None):
        headers = {"Authorization": "Bearer " + auth, "Accept": "application/vnd.github+json"}
        if isinstance(payload, bytes):
            url = "https://" + "uploads.github.com/repos/" + REPO + "/releases" + path
            headers["Content-Type"] = "application/java-archive"
        else:
            url = API + path
            if payload is not None:
                payload = json.dumps(payload).encode()
                headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, payload, headers, method=method)
        with urllib.request.urlopen(req, timeout=60) as response:
            return json.load(response)
    return request


def publish_jar(request, item, body, raw, preview, identity=None):
    actual = identity_from_item(item)
    require(identity is None or identity == actual, "Release identity differs from approved tag")
    identity = actual
    tag = identity.tag
    existing = request("?per_page=100")
    release = next((r for r in existing if r["tag_name"] == tag), None)
    latest = "false" if preview else "true"
    if release is None:
        release = request("", dict(tag_name=tag, name="GTNH-ClientTweaks " + item["version"],
                                   draft=True, prerelease=preview, body=body, make_latest="false"))
    require(release["tag_name"] == tag and release["prerelease"] == preview
            and (release["body"] or "").splitlines() == body.splitlines(),
            "Existing release differs. Inspect GitHub before continuing.")
    path = "/" + str(release["id"])
    assets = release["assets"]
    if not assets and release["draft"]:
        assets = [request(path + "/assets?name=" + item["fileName"], raw)]
    require(len(assets) == 1 and assets[0]["name"] == item["fileName"]
            and assets[0]["size"] == len(raw) and assets[0]["state"] == "uploaded"
            and assets[0].get("digest") == "sha256:" + digest(raw)
            and identity.matches_download_url(assets[0].get("browser_download_url")),
            "Asset conflict, URL or digest mismatch")
    if release["draft"]:
        release = request(path, dict(draft=False, prerelease=preview, make_latest=latest), "PATCH")
    require(not release["draft"] and release["tag_name"] == tag
            and identity.matches_release_url(release["html_url"])
            and release["prerelease"] == preview, "Unexpected GitHub release state")
    wait_for(lambda: download(item["downloadUrl"], len(raw)), raw, 4)
    print("OK public JAR", digest(raw), flush=True)


def check_push_target():
    for mode in ((), ("--push",)):
        urls = git("remote", "get-url", *mode, "--all", "origin").decode().splitlines()
        require(len(urls) == 1 and urls[0] in (ORIGIN, ORIGIN + ".git"), "Unexpected origin URLs")
    for key in ("push.followTags", "remote.origin.mirror"):
        require(git("config", "--type=bool", "--default=false", "--get", key).strip() == b"false",
                "Unsafe effective " + key + "; inspect configuration before publishing")


def push_refs(ref):
    obj, sep, target = ref.partition(":")
    require(sep and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", obj),
            "Publication requires an immutable Git object")
    tag = target.removeprefix("refs/tags/v")
    parsed = parse_version(tag, allow_dev=False)
    require(target == "refs/heads/gh-pages" or
            (target.startswith("refs/tags/v") and parsed
             and target == "refs/tags/" + release_identity(tag).tag),
            "Publication may only push the exact flat release tag or Pages")
    check_push_target()
    git("push", "--no-follow-tags", "--no-mirror", "origin", ref)


def push_pages(parent, files):
    # Stage only the two generated files, without touching the source checkout.
    with tempfile.TemporaryDirectory(dir=BUILD) as temp:
        index = dict(os.environ, GIT_INDEX_FILE=str(Path(temp) / "index"))
        git("read-tree", parent, env=index)
        for name, raw in files.items():
            blob = git("hash-object", "-w", "--stdin", data=raw).decode().strip()
            git("update-index", "--add", "--cacheinfo", "100644", blob, name, env=index)
        tree = git("write-tree", env=index).decode().strip()
    commit = git("commit-tree", tree, "-p", parent, "-m",
                 "chore(pages): 同步 " + version_of_source() + " 更新清单与预览").decode().strip()
    push_refs(commit + ":refs/heads/gh-pages")


def version_of_source():
    return json.loads((ROOT / "mcmod.info").read_bytes())[0]["version"]


def verify_files(version, before, manifest, raw, preview, identity=None):
    item = manifest["prerelease"] if preview else manifest
    identity = identity or release_identity(version)
    require(identity.version == version and item["track"] == version.split("-")[0]
            and type(manifest["schemaVersion"]) is int and manifest["schemaVersion"] == 1
            and type(item["schemaVersion"]) is int and item["schemaVersion"] == 1
            and 0 < len(raw) <= 20 * 1024 * 1024
            and item["version"] == version and item["fileName"] == identity.file_name
            and item["sha256"] == digest(raw) and type(item["size"]) is int and item["size"] == len(raw)
            and identity.matches_release_url(item["releaseUrl"])
            and identity.matches_download_url(item["downloadUrl"])
            and item["summary"].strip(), "Invalid release metadata")
    if preview:
        require(canonical_json(manifest) == canonical_json(dict(before, prerelease=item)), "Stable metadata changed")
    else:
        require("prerelease" not in manifest, "Stable manifest includes a preview")
    return item


def ordinary_file(path):
    path = Path(os.path.abspath(path))
    # Approval files must not redirect to another directory or be build output aliases.
    require(path.resolve(strict=True) == path and path.is_file(), "Invalid approved file location")
    for part in (path, *path.parents):
        info = part.lstat()
        require(not stat.S_ISLNK(info.st_mode)
                and not (getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
                "Approved file path traverses a link or reparse point")
    return path


def jar_entries(raw, mcmod, version):
    require(0 < len(raw) <= 20 * 1024 * 1024, "Invalid approved/rebuilt JAR size")
    entries = {}
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as archive:
            for info in archive.infolist():
                name = info.filename
                key = name.rstrip("/")
                require(name == info.orig_filename and name and not name.startswith("/")
                        and "\\" not in name and ":" not in name
                        and not any(ord(c) < 32 for c in name)
                        and all(part not in ("", ".", "..") for part in key.split("/"))
                        and not name.endswith("//") and key not in entries,
                        "Duplicate or unsafe JAR entry")
                require(info.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED)
                        and not (info.flag_bits & 1), "Unsupported compression or encrypted JAR entry")
                sha = hashlib.sha256()
                size = 0
                with archive.open(info) as source:
                    while block := source.read(1024 * 1024):
                        sha.update(block)
                        size += len(block)
                require(size == info.file_size and (not info.is_dir() or size == 0), "Invalid JAR entry size")
                entries[key] = (name, size, sha.hexdigest())
            require("mcmod.info" in entries and entries["mcmod.info"][1] == len(mcmod)
                    and entries["mcmod.info"][2] == digest(mcmod)
                    and json.loads(mcmod)[0]["version"] == version, "JAR metadata differs from reviewed source")
    except (zipfile.BadZipFile, RuntimeError, NotImplementedError, OSError) as error:
        raise ValueError("Invalid JAR entries or CRC") from error
    return entries


def effective_manifest(manifest, preview):
    result = dict(manifest)
    item = dict(result["prerelease"]) if preview else result
    if preview:
        result["prerelease"] = item
    # These are independently verified against each actual JAR by verify_files.
    del item["sha256"], item["size"]
    return canonical_json(result)


def read_review(path, sha):
    require(path and isinstance(sha, str) and re.fullmatch(r"[0-9a-fA-F]{64}", sha),
            "Publishing requires --approved and --approved-sha256 from the reviewed snapshot")
    metadata = ordinary_file(path)
    raw = metadata.read_bytes()
    require(digest(raw) == sha.lower(), "Approved metadata SHA differs; obtain a new review")
    review = unique_json(raw)
    require(isinstance(review, dict) and isinstance(review.get("files"), dict), "Invalid approval metadata")
    return review


def load_reviewed(path, sha, version, track, preview, head, tree, *, committed=False):
    metadata = ordinary_file(path)
    review = read_review(path, sha)
    require((review["sourceCommit"], review["sourceTree"], review["version"]) == (head, tree, version),
            "Approved source commit/tree or version differs")
    require(review.get("artifactContract") == "exact-v1"
            and review.get("publicationMode") == "merged-mainline",
            "Only merged-mainline exact-v1 approval is supported; prepare and review anew")
    preparation_base = review.get("releasePreparationBase")
    require(isinstance(preparation_base, str)
            and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", preparation_base),
            "Invalid approved mainline preparation baseline")
    pages_base = review.get("cachedPagesCommit")
    require(review.get("cachedSourceCommit") == head
            and isinstance(pages_base, str) and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", pages_base),
            "Approved mainline and Pages baseline must be exact")
    identity = release_identity(version)
    require(review.get("releaseTag") == identity.tag, "Approved release tag must use flat identity")
    stem = identity.file_name.removesuffix(".jar")
    note = "releases/" + version + ".md" if preview else "CHANGELOG.md"
    sources = {"mcmod.info", note} | (set() if preview else {"README.md"})
    manifest_name = "pages/update/" + track + "/v1.json"
    jar_name, body_name, index_name = stem + ".jar", stem + "-release.md", "pages/index.html"
    copies = {}
    inputs_name = stem + "-inputs.json"
    output_names = {jar_name, body_name, manifest_name, index_name, inputs_name}
    require(set(review["files"]) == sources | output_names, "Unexpected file in exact approved snapshot")
    for name in sorted(sources | output_names):
        approved = ordinary_file(metadata.parent / name)
        output = (ROOT if name in sources else BUILD) / name
        require(approved != output.resolve() and not (output.exists() and approved.samefile(output)),
                "Approved snapshot must be independent of source and build output")
        data = approved.read_bytes()
        record = review["files"][name]
        require(isinstance(record, dict) and type(record.get("size")) is int and record["size"] == len(data)
                and isinstance(record.get("sha256"), str) and record["sha256"].lower() == digest(data),
                "Approved file differs: " + name)
        if name in sources:
            source = local_git("show", head + ":" + name) if committed else output.read_bytes()
            require(data == source, "Approved source differs: " + name)
        copies[name] = data
    candidate = copies[jar_name]
    require(type(review.get("artifactBytes")) is int and review["artifactBytes"] == len(candidate)
            and isinstance(review.get("artifactSha256"), str) and review["artifactSha256"].lower() == digest(candidate),
            "Approved JAR SHA or size differs")
    approved_inputs = validate_inputs(copies[inputs_name], candidate)
    manifest = unique_json(copies[manifest_name])
    item = verify_files(version, manifest, manifest, candidate, preview, identity)
    require((item["summary"], copies[body_name].decode("utf8")) ==
            release_notes(copies[note].decode("utf8"), None if preview else version),
            "Approved release notes differ from source")
    expected_history = published_history(version, pages_base, local_git, unique_json)[1]
    require(item.get("history") == expected_history, "Approved history differs from publication baseline")
    content = (jar_entries(candidate, copies["mcmod.info"], version), effective_manifest(manifest, preview),
               copies[body_name], copies[index_name])
    payload = (candidate, copies[body_name], copies[manifest_name], copies[index_name])
    return content, pages_base, identity, payload, approved_inputs, preparation_base


def validate_inputs(raw, jar):
    data = unique_json(raw)
    require(isinstance(data, dict) and data.get("artifactSha256") == digest(jar)
            and isinstance(data.get("inputs"), dict), "Release input record does not identify the JAR")
    inputs = data["inputs"]
    require(inputs.get("target") == 8 and isinstance(inputs.get("javacVersion"), str)
            and bool(inputs["javacVersion"].strip()), "Invalid release compiler input record")
    for key in ("compiler", "classpath"):
        entries = inputs.get(key)
        require(isinstance(entries, list) and entries, "Missing release input records: " + key)
        for entry in entries:
            require(isinstance(entry, dict) and set(entry) == {"name", "size", "sha256"}
                    and isinstance(entry["name"], str) and entry["name"]
                    and not any(c in entry["name"] for c in ("/", "\\", ":"))
                    and type(entry["size"]) is int and entry["size"] > 0
                    and isinstance(entry["sha256"], str) and re.fullmatch(r"[0-9a-f]{64}", entry["sha256"]),
                    "Invalid release input record")
    return canonical_json(inputs)


def local_git(*args, data=None):
    # A local preparation/check must never lazily fetch missing partial-clone objects.
    return git(*args, data=data, env=local_git_env())


def local_git_env():
    return dict(os.environ, GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0", GIT_OPTIONAL_LOCKS="0")


def local_output(path, directory=False):
    """Check even missing output paths through all existing ancestors, before any write."""
    path = Path(os.path.abspath(path))
    for part in (path, *path.parents):
        try:
            info = part.lstat()
        except FileNotFoundError:
            continue
        require(not stat.S_ISLNK(info.st_mode)
                and not (getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
                "Local build output traverses a link or reparse point")
        if part != path or directory:
            require(stat.S_ISDIR(info.st_mode), "Invalid local build directory")
        else:
            require(stat.S_ISREG(info.st_mode) and info.st_nlink == 1, "Invalid or shared local build output")
    return path


def reserve_verified_marker(path, raw):
    # Do not overwrite another candidate's marker (including an untagged
    # interrupted job). An exact matching earlier reservation may resume.
    path = local_output(path)
    try:
        with path.open("xb") as stream:
            stream.write(raw)
    except FileExistsError:
        pass
    require(local_output(path).read_bytes() == raw,
            "Existing verified marker differs; preserve and inspect before continuing")


def preparation_version(version):
    parsed = parse_version(version, allow_dev=False)
    require(parsed, "Expected a non-dev stable/Preview/Beta/RC release version")
    track, _, channel, order = parsed
    return track, None if channel == "stable" else channel, order


def cached_preparation_baseline(version, before):
    track, stage, order = preparation_version(version)
    require(isinstance(before, dict), "Invalid cached stable manifest")
    previous_track, previous_stage, previous_order = preparation_version(before["version"])
    identity = identity_from_item(before)
    require(previous_track == track == before["track"] and previous_stage is None
            and type(before["schemaVersion"]) is int and before["schemaVersion"] == 1
            and previous_order < order and before["fileName"] == identity.file_name
            and isinstance(before["sha256"], str) and re.fullmatch(r"[a-fA-F0-9]{64}", before["sha256"])
            and type(before["size"]) is int and 0 < before["size"] <= 20 * 1024 * 1024,
            "Wrong or non-advancing cached stable manifest")
    if stage and before.get("prerelease") is not None:
        prior = before["prerelease"]
        require(isinstance(prior, dict), "Invalid cached preview")
        prior_track, prior_stage, prior_order = preparation_version(prior["version"])
        identity_from_item(prior)
        require(prior_track == track and prior_stage is not None and previous_order < prior_order < order,
                "Preview must advance beyond the cached preview on this track")


def write_prepared(target, copies, metadata, verify_current):
    # Reserve the final directory exclusively. Never replace a previous snapshot.
    target.mkdir()
    created = []
    directories = {target}
    committed = False
    try:
        for name, data in [*sorted(copies.items()), ("metadata.json", metadata)]:
            output = target / name
            missing = [part for part in output.parents if target in part.parents and not part.exists()]
            local_output(output)
            for directory in reversed(missing):
                directory.mkdir()
                directories.add(directory)
            local_output(output)
            with output.open("xb") as stream:
                created.append((output, data))
                stream.write(data)
        metadata_path = target / "metadata.json"
        actual_metadata = metadata_path.read_bytes()
        require(actual_metadata == metadata, "Prepared metadata changed during publication")
        review = unique_json(actual_metadata)
        track, stage, _ = preparation_version(review["version"])
        load_reviewed(metadata_path, digest(actual_metadata), review["version"], track, bool(stage),
                      review["sourceCommit"], review["sourceTree"])
        verify_current()
        committed = True
    finally:
        # Remove only our verified, exact files on failure. Unknown/changed files
        # or directories remain untouched for inspection; never recurse or force.
        if not committed:
            for output, data in reversed(created):
                try:
                    if local_output(output).read_bytes() == data:
                        output.unlink()
                except (OSError, ValueError):
                    pass
            for directory in sorted(directories, key=lambda p: len(p.parts), reverse=True):
                try:
                    local_output(directory, directory=True).rmdir()
                except (OSError, ValueError):
                    pass


def local_release_tag_state(identity, read_git):
    found = set(read_git("tag", "--list", *identity.tag_patterns()).decode().splitlines())
    require(found <= {identity.tag}, "Release tag path conflict")
    return identity.tag in found


def check_release_preparation_commit(head, source_digests, read_git):
    # Both candidate preparation and new publication enforce the exact
    # immutable release-only commit; approval metadata does not replace it.
    parents = read_git("rev-list", "--parents", "-n", "1", head).decode("ascii").split()
    require(len(parents) in (2, 3) and parents[0] == head,
            "Expected one independent release preparation commit")
    base = parents[1]
    # Audit the actual merge result against the target branch before merge,
    # not the PR head or the combined-diff view (which can hide changes).
    names = read_git("diff-tree", "--no-commit-id", "--name-only", "-r",
                     "--no-renames", "-z", base, head).decode("utf8").split("\0")
    require(names[-1] == "", "Malformed release preparation diff")
    changed = set(names[:-1])
    require(changed == set(source_digests),
            "Release preparation commit must contain exactly its release source files")
    for name, sha in source_digests.items():
        entry = read_git("ls-tree", "-z", head, "--", name).decode("utf8")
        require(re.fullmatch(r"100644 blob [a-f0-9]{40,64}\t" + re.escape(name) + "\0", entry),
                "Release source must be an ordinary committed file: " + name)
        require(digest(read_git("show", head + ":" + name)) == sha,
                "Release source differs from committed bytes: " + name)
    return base


def prepare(version, *, pack_dir=None):
    track, stage, _ = preparation_version(version)
    identity = release_identity(version)
    preview = bool(stage)
    note = "releases/" + version + ".md" if preview else "CHANGELOG.md"
    sources = {"mcmod.info", note} | (set() if preview else {"README.md"})
    release_path = "update/" + track + "/v1.json"
    manifest_name = "pages/" + release_path
    stem = identity.file_name.removesuffix(".jar")
    jar_name, body_name, index_name = stem + ".jar", stem + "-release.md", "pages/index.html"
    inputs_name = stem + "-inputs.json"
    outputs = {jar_name, body_name, manifest_name, index_name, inputs_name}
    preview_name = stem + "-preview.html"
    target = BUILD / (version + "-prepared")

    def workspace_state():
        require(local_git("branch", "--show-current").decode().strip() == track, "Wrong source branch for preparation")
        require(not local_git("status", "--porcelain", "-uall"), "Commit release preparation before building a candidate")
        head, tree, branch, source_base, pages_base = local_git(
            "rev-parse", "HEAD", "HEAD^{tree}", "refs/heads/" + track,
            "refs/remotes/origin/" + track + "^{commit}", "refs/remotes/origin/gh-pages^{commit}"
        ).decode().splitlines()
        require(branch == head, "Source branch changed")
        require(source_base == head, "Release preparation must already be merged at cached mainline HEAD")
        require(not local_release_tag_state(identity, local_git), "Release tag already exists; do not prepare this version")
        copies = {name: ordinary_file(ROOT / name).read_bytes() for name in sorted(sources)}
        return head, tree, source_base, pages_base, copies

    local_output(BUILD, directory=True)
    require(not os.path.lexists(target), "Prepared candidate directory already exists; inspect it before replacing")
    initial = workspace_state()
    head, tree, source_base, pages_base, sources_raw = initial
    # Immutable commits, their ancestor relationship, and committed source bytes
    # need validating once; later checks compare the actual workspace and cached refs.
    preparation_base = check_release_preparation_commit(
        head, {name: digest(data) for name, data in sources_raw.items()}, local_git)
    mcmod = unique_json(sources_raw["mcmod.info"])
    require(isinstance(mcmod, list) and mcmod and isinstance(mcmod[0], dict)
            and mcmod[0].get("version") == version, "Expected exact release version from mcmod.info")
    if not preview:
        require("当前正式版 **" + version + "**" in sources_raw["README.md"].decode("utf8"),
                "Update README.md stable version")
    baseline = local_git("show", pages_base + ":" + release_path)
    before = unique_json(baseline)
    local_git("show", pages_base + ":index.html")  # The shared preview is also a publication boundary.
    cached_preparation_baseline(version, before)
    # Confirm the exact source notes before spending time building.
    expected_notes = release_notes(sources_raw[note].decode("utf8"), None if preview else version)
    history_baseline, expected_history = published_history(version, pages_base, local_git, unique_json)
    require(canonical_json(history_baseline) == canonical_json(before), "Cached public history baseline differs")
    BUILD.mkdir(exist_ok=True)
    print("Using cached origin refs only; live GitHub/Pages not checked.", flush=True)
    output = check_build(pack_dir=pack_dir, pages_base=pages_base,
                         notes=ROOT / note if preview else None, env=local_git_env())

    require(workspace_state() == initial, "Release source or cached baseline changed during build")
    copies = dict(sources_raw)
    for name in outputs:
        copies[name] = ordinary_file(local_output(output / name)).read_bytes()
    jar = copies[jar_name]
    validate_inputs(copies[inputs_name], jar)
    manifest = unique_json(copies[manifest_name])
    item = verify_files(version, before, manifest, jar, preview, identity)
    require(len(copies[manifest_name]) <= 2097152, "Manifest exceeds client download limit")
    require((item["summary"], copies[body_name].decode("utf8")) == expected_notes
            and item.get("history") == expected_history, "Release notes or history differ from source")
    jar_entries(jar, copies["mcmod.info"], version)
    require(copies[index_name] == ordinary_file(local_output(output / preview_name)).read_bytes(),
            "Preview and Pages index differ")
    for name in (manifest_name, index_name):
        require(not any(issues(copies[name].decode("utf8"))), "Privacy check failed: " + name)
    def verify_current():
        require(workspace_state() == initial and all(
            ordinary_file(local_output(output / name)).read_bytes() == copies[name] for name in sorted(outputs)),
            "Release source or output changed during validation")

    verify_current()
    require(not os.path.lexists(target), "Prepared candidate directory already exists; inspect it before replacing")
    metadata = dict(artifactContract="exact-v1", sourceCommit=head, sourceTree=tree, version=version, releaseTag=identity.tag, artifactBytes=len(jar),
                    artifactSha256=digest(jar), cachedSourceCommit=source_base, cachedPagesCommit=pages_base,
                    files={name: dict(size=len(data), sha256=digest(data)) for name, data in sorted(copies.items())})
    metadata.update(publicationMode="merged-mainline", releasePreparationBase=preparation_base)
    payload = (json.dumps(metadata, ensure_ascii=False, indent=2) + "\n").encode("utf8")
    write_prepared(target, copies, payload, verify_current)
    print("Local candidate:", version, target)
    print("Source:", head, "tree:", tree)
    print("Release tag:", identity.tag, "download:", item["downloadUrl"])
    print("GTNH range:", item.get("gtnhRange", "not specified"), "JAR SHA256:", digest(jar))
    print("Declared dependencies:", canonical_json(item.get("requiredMods", {})))
    print("Review metadata SHA256:", digest(payload))
    print("Review remaining: actual affected tests and game acceptance, independent review, "
          "history scope and full privacy, live remote baseline, explicit maintainer approval. Nothing published.")


def exact_commit(value):
    require(isinstance(value, str) and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", value),
            "Invalid approved or staged baseline commit")
    require(git("rev-parse", "--verify", "--end-of-options", value + "^{commit}").decode().strip() == value,
            "Baseline must be an exact commit")
    return value


def pages_snapshot(commit, path):
    return unique_json(git("show", commit + ":" + path)), git("show", commit + ":index.html")


def same_pages(left, right):
    return canonical_json(left[0]) == canonical_json(right[0]) and left[1] == right[1]


def publication_refs(track, identity):
    names = ("refs/heads/" + track, "refs/heads/gh-pages",
             *("refs/tags/" + pattern for pattern in identity.tag_patterns()))
    allowed = names[:3]  # source, Pages and the selected tag only
    refs = {}
    for line in git("ls-remote", "--refs", "origin", *names).decode().splitlines():
        obj, ref = line.split("\t")
        require(ref in names[:-1] or ref.startswith(allowed[2] + "/"),
                "Unexpected remote publication reference")
        require(ref in allowed, "Remote release tag path conflict")
        require(ref not in refs and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", obj),
                "Unexpected remote publication reference")
        refs[ref] = obj
    require(all(name in refs for name in allowed[:2]), "Missing remote publication branch")
    return refs[allowed[0]], refs[allowed[1]], refs.get(allowed[2])


def publish(version, approved=None, approved_sha256=None, *, pack_dir=None):
    parsed = parse_version(version, allow_dev=False)
    require(parsed, "Expected exact non-dev mcmod.info version")
    if not approved:
        require(version == version_of_source(), "Expected exact non-dev mcmod.info version")
    review = read_review(approved, approved_sha256)
    track, base, channel, _ = parsed
    preview = channel != "stable"
    identity = release_identity(version)
    tag = identity.tag
    require(git("branch", "--show-current").decode().strip() == track, "Wrong source branch")
    check_push_target()
    notes = "releases/" + version + ".md"
    allowed = {"mcmod.info", notes} if preview else {"mcmod.info", "CHANGELOG.md", "README.md"}

    def workspace():
        return (git("rev-parse", "HEAD"), git("status", "--porcelain", "-uall"),
                {f: digest((ROOT / f).read_bytes()) for f in allowed if (ROOT / f).is_file()})

    initial = workspace()
    require(not initial[1], "Commit and review the release preparation before publishing")
    head = exact_commit(review.get("sourceCommit"))
    tree = local_git("rev-parse", head + "^{tree}").decode().strip()
    tagged = local_release_tag_state(identity, git)
    # A local tag by itself is not proof of a public batch. It only allows us
    # to read the reviewed source independently of the current checkout.
    def require_first_source():
        require(initial[0].decode().strip() == head and version == version_of_source(),
                "Approved mainline changed; re-review")
        require(initial[2] == {name: review["files"][name]["sha256"] for name in allowed},
                "Approved source differs from checkout")
        if not preview:
            require("当前正式版 **" + version + "**" in (ROOT / "README.md").read_text(encoding="utf8"),
                    "Update README.md stable version")

    if not tagged:
        require_first_source()
    approval = load_reviewed(approved, approved_sha256, version, track, preview, head, tree,
                             committed=tagged)
    reviewed, pages_base, identity, payload, approved_inputs, preparation_base = approval
    source_digests = {name: review["files"][name]["sha256"] for name in allowed}
    require(check_release_preparation_commit(head, source_digests, local_git) == preparation_base,
            "Approved mainline preparation baseline differs")
    BUILD.mkdir(exist_ok=True)
    git("fetch", "--quiet", "origin", "--tags")
    source, parent, remote_tag = remote = publication_refs(track, identity)
    require(git("rev-parse", "origin/" + track).decode().strip() == source
            and git("rev-parse", "origin/gh-pages").decode().strip() == parent,
            "Remote publication refs changed during fetch")
    require(local_release_tag_state(identity, git) == tagged, "Local publication tag changed during fetch")

    path = "update/" + track + "/v1.json"
    current_pages = pages_snapshot(parent, path)
    before, _ = current_pages
    require(before["track"] == track and type(before["schemaVersion"]) is int
            and before["schemaVersion"] == 1, "Wrong baseline")
    stem = "GTNH-ClientTweaks-" + version
    marker = local_output(BUILD / (stem + "-verified.json"))

    def fingerprint():
        return [head, *[digest(blob) for blob in payload]]

    def recheck_approval():
        require(read_review(approved, approved_sha256) == review,
                "Approved snapshot changed during build")
        for name, record in review["files"].items():
            current = ordinary_file(local_output(Path(approved).parent / name)).read_bytes()
            require(len(current) == record["size"] and digest(current) == record["sha256"],
                    "Approved file differs: " + name)

    def marker_data(parent, verified):
        return {"contract": "exact-v1", "approval": approved_sha256.lower(),
                "parent": parent, "verified": verified}

    tag_object = None
    staged = None
    if tagged:
        require(git("rev-parse", "refs/tags/" + tag + "^{commit}").decode().strip() == head
                and marker.exists(), "Tag exists without matching verified build. Inspect manually.")
        tag_object = git("rev-parse", "refs/tags/" + tag).decode().strip()
        staged = unique_json(marker.read_bytes())
        require(isinstance(staged, dict) and staged == marker_data(staged.get("parent"), fingerprint()),
                "Tag exists without matching verified build. Inspect manually.")
        staged_parent = staged["parent"]
        staged_pages = pages_snapshot(exact_commit(staged_parent), path)

    already_pushed = tagged and remote_tag == tag_object
    require(already_pushed or remote_tag is None, "Remote release tag or source conflicts with the verified batch")
    if not already_pushed:
        require_first_source()
        require(source == head, "Approved mainline changed; re-review")
    elif source != head:
        # A verified tag remains approved even after legitimate mainline work.
        # Do not silently accept an unrelated or rewritten public history.
        try:
            local_git("merge-base", "--is-ancestor", head, source)
        except subprocess.CalledProcessError as ex:
            raise ValueError("Approved release commit is not in current public mainline") from ex
    pages_base = exact_commit(pages_base)
    base_pages = pages_snapshot(pages_base, path)
    if tagged:
        require(same_pages(staged_pages, base_pages), "Verified build differs from approved Pages baseline")
    published = bool(already_pushed and same_pages(current_pages, (unique_json(payload[2]), payload[3])))
    require(published or same_pages(current_pages, base_pages), "Approved Pages baseline changed; re-review")
    expected_history = published_history(version, pages_base, local_git, unique_json)[1]
    if not published and parent != pages_base:
        require(published_history(version, parent, local_git, unique_json)[1] == expected_history,
                "Approved published history changed; re-review")
    if not already_pushed:
        require(canonical_json(unique_json(download(SITE + path + "?check=" + str(time.time_ns()), 2097152)))
                == canonical_json(before), "Wait for Pages to match origin/gh-pages")
    if not tagged:
        if not preview:
            require(tuple(map(int, base.split("."))) > tuple(map(int, before["version"].split("-")[1].split("."))),
                    "Stable release must advance")
        output = check_build(pack_dir=pack_dir, pages_base=pages_base, notes=ROOT / notes if preview else None)
        files = [output / (stem + ".jar"), output / (stem + "-release.md"),
                 output / "pages" / path, output / "pages/index.html"]
        raw, body_raw, update_raw, index_raw = (ordinary_file(local_output(p)).read_bytes() for p in files)
        rebuilt_inputs = ordinary_file(local_output(output / (stem + "-inputs.json"))).read_bytes()
        require(validate_inputs(rebuilt_inputs, raw) == approved_inputs,
                "Rebuilt production inputs differ from approved snapshot; re-review")
    else:
        raw, body_raw, update_raw, index_raw = payload
    manifest = unique_json(update_raw)
    body = body_raw.decode("utf8")
    item = verify_files(version, before, manifest, raw, preview, identity)
    stable_identity = identity_from_item(manifest)
    require(len(update_raw) <= 2097152, "Manifest exceeds client download limit")
    require(item.get("history") == expected_history, "Release history differs from approved publication baseline")
    source_notes = local_git("show", head + ":" + (notes if preview else "CHANGELOG.md")).decode("utf8")
    require((item["summary"], body) == release_notes(source_notes, None if preview else version),
            "Release notes differ from source")
    actual = (jar_entries(raw, local_git("show", head + ":mcmod.info"), version),
              effective_manifest(manifest, preview), body_raw, index_raw)
    require(actual == reviewed, "Rebuilt JAR contents, release notes or Pages differ from approved snapshot; re-review")
    recheck_approval()
    # Never publish a fresh container. Rebuilding above is evidence only;
    # the immutable bytes approved by the maintainer remain the payload.
    raw, body_raw, update_raw, index_raw = payload
    manifest = unique_json(update_raw)
    body = body_raw.decode("utf8")
    item = verify_files(version, before, manifest, raw, preview, identity)
    stable_identity = identity_from_item(manifest)
    pages = {path: update_raw, "index.html": index_raw}
    for name, content in pages.items():
        require(not any(issues(content.decode("utf8"))), "Privacy check failed: " + name)
    require(workspace() == initial, "Workspace changed during build")
    verified = [head, *[digest(data) for data in (raw, body_raw, update_raw, index_raw)]]
    require(fingerprint() == verified, "Build output changed during validation")
    check_push_target()
    require(publication_refs(track, identity) == remote, "Remote publication refs changed during validation; retry after review")
    require(local_release_tag_state(identity, git) == tagged, "Local release tag changed during validation")
    if not tagged:
        reserve_verified_marker(marker, json.dumps(marker_data(parent, verified)).encode())
        git("tag", tag, head)
    else:
        require(unique_json(marker.read_bytes()) == staged
                and staged == marker_data(staged_parent, verified), "Verified build marker changed")
    actual_tag = git("rev-parse", "refs/tags/" + tag).decode().strip()
    require(not tagged or actual_tag == tag_object, "Local release tag changed")
    tag_object = actual_tag
    require(git("rev-parse", tag_object + "^{commit}").decode().strip() == head, "Tag differs from approved commit")
    require(workspace() == initial and git("branch", "--show-current").decode().strip() == track,
            "Source changed before push")
    request = github()
    check_push_target()
    require(publication_refs(track, identity) == remote, "Remote publication refs changed before push; retry after review")
    require(local_release_tag_state(identity, git)
            and git("rev-parse", "refs/tags/" + tag).decode().strip() == tag_object,
            "Local release tag changed before push")
    recheck_approval()
    # Push immutable reviewed objects, never re-resolve moving local refs in the push command.
    # Source already arrived through reviewed PR/merge. Publishing cannot
    # modify that branch, even if local refs are subsequently moved.
    if not already_pushed:
        push_refs(f"{tag_object}:refs/tags/{tag}")
    require(publication_refs(track, identity) == (source, parent, tag_object),
            "Remote mainline or publication refs changed after tag; retry the verified batch after review")
    print("OK tag (source already merged)", tag, flush=True)
    publish_jar(request, item, body, raw, preview, identity)
    if not published:
        check_push_target()
        require(publication_refs(track, identity) == (source, parent, tag_object),
                "Remote publication refs changed before Pages; retry the verified batch")
        push_pages(parent, pages)
    print("Checking Pages...", flush=True)
    wait_for(lambda: canonical_json(unique_json(download(SITE + path + "?check=" + str(time.time_ns()), 2097152))),
             canonical_json(manifest))
    require(request("/latest")["tag_name"] == stable_identity.tag, "Check GitHub Latest")
    print("OK Pages", manifest["version"], manifest.get("prerelease", {}).get("version", ""))
    print(item["releaseUrl"])


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--publish", metavar="VERSION", help="publish exact version from mcmod.info")
    mode.add_argument("--prepare", metavar="VERSION", help="prepare a local independent release candidate using cached refs")
    parser.add_argument("--pack-dir", type=Path, help="Four official static packs; required for full verification (not an exact retry)")
    parser.add_argument("--approved", type=Path, help="Independent reviewed candidate metadata.json")
    parser.add_argument("--approved-sha256", help="Metadata SHA256 from the maintainer's approval")
    args = parser.parse_args()
    if args.publish:
        if not args.approved or not args.approved_sha256:
            parser.error("--publish requires --approved and --approved-sha256")
        publish(args.publish, args.approved, args.approved_sha256, pack_dir=args.pack_dir)
    else:
        if args.approved or args.approved_sha256:
            parser.error("Approval options require --publish")
        if args.pack_dir is None:
            parser.error("Full verification requires --pack-dir")
        if args.prepare:
            prepare(args.prepare, pack_dir=args.pack_dir)
        else:
            check_build(pack_dir=args.pack_dir)
            print("Local checks only:", version_of_source())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        sys.exit("Stopped: " + str(error))
