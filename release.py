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

from tools.privacy_check import issues, require_complete_history, resolve_commit
from tools.release_notes import legacy_release_history, published_history, release_notes
from tools.release_identity import ORIGIN, REPO, identity_from_item, identity_from_tag, release_identity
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


def check_build(args, env=None, *, producer="python", pack_dir=None):
    if producer == "gradle":
        from tools import gradle_build
        from tools.release_notes import write_candidate_materials
        if pack_dir is None:
            raise ValueError("Gradle full verification requires --pack-dir with four official archives")
        parser = argparse.ArgumentParser(add_help=False)
        parser.add_argument("--pages-base")
        parser.add_argument("--notes", type=Path)
        parser.add_argument("--layered-tag", action="store_true")
        options = parser.parse_args(args)
        if options.pages_base:
            # The caller already verified a clean source; preserve the legacy candidate privacy check.
            subprocess.run([sys.executable, "-B", "tools/privacy_check.py", "worktree"],
                           cwd=ROOT, env=env, check=True)
        result = gradle_build.build_result(full=True, candidate=bool(options.pages_base), pack_dir=Path(pack_dir))
        folder = local_output(ROOT / result["result"], directory=True)
        require(folder.parent == BUILD / "gradle/results", "Unexpected verified Gradle result directory")
        artifact = ordinary_file(local_output(ROOT / result["artifact"]))
        # Internal result can have a retained-copy path; public result must be the exact tested file in this directory.
        if options.pages_base:
            require(artifact.parent == folder, "Unexpected public candidate artifact location")
            require(digest(artifact.read_bytes()) == result["sha256"], "Candidate changed after full verification")
            write_candidate_materials(ROOT, folder, options.pages_base, options.notes,
                                      options.layered_tag, read_git=local_git)
            require(digest(artifact.read_bytes()) == result["sha256"], "Candidate changed while writing release metadata")
        print("OK Gradle full verification + persistent preview", flush=True)
        return folder
    require(producer == "python", "Unknown build producer")
    log = BUILD / "release-check.log"
    build_args = list(args)
    preview_args = []
    if "--pages-base" not in build_args:
        from tools.test_environment import local_build_directory
        folder = local_build_directory(ROOT)
        build_args += ["--output-dir", str(folder)]
        preview_args = [str(folder / "pages/index.html")]
        # A unique live log next to the run directory cannot make it nonempty
        # before the builder starts or overwrite an earlier run's diagnostic.
        log = folder.with_name(folder.name + "-release-check.log")
    with log.open("xb" if preview_args else "wb") as output:
        for cmd in ([sys.executable, "build.py", *build_args], ["node", "test/preview.js", *preview_args]):
            if subprocess.call(cmd, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, env=env):
                output.flush()
                print("\n".join(log.read_text(encoding="utf8", errors="replace").splitlines()[-14:]))
                raise ValueError(f"Check failed. See {log}")
    print("OK build + preview + release tests", flush=True)
    return folder if preview_args else BUILD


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


def push_refs(*refs, atomic=False):
    check_push_target()
    # Explicit refspecs and flags; never include non-release history tags.
    git("push", "--no-follow-tags", "--no-mirror", *(("--atomic",) if atomic else ()), "origin", *refs)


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


def load_reviewed(path, sha, version, track, preview, head, tree, *, with_baseline=False, with_payload=False):
    require(path and isinstance(sha, str) and re.fullmatch(r"[0-9a-fA-F]{64}", sha),
            "Publishing requires --approved and --approved-sha256 from the reviewed snapshot")
    metadata = ordinary_file(path)
    raw = metadata.read_bytes()
    require(digest(raw) == sha.lower(), "Approved metadata SHA differs; obtain a new review")
    review = unique_json(raw)
    require(isinstance(review, dict) and isinstance(review.get("files"), dict), "Invalid approval metadata")
    require((review["sourceCommit"], review["sourceTree"], review["version"]) == (head, tree, version),
            "Approved source commit/tree or version differs")
    contract = review.get("artifactContract")
    require(contract is None or contract == "exact-v1", "Unknown approved artifact contract")
    mode = review.get("publicationMode")
    require(mode in (None, "merged-mainline"), "Unknown approved publication mode")
    preparation_base = review.get("releasePreparationBase")
    require((mode == "merged-mainline" and contract == "exact-v1"
             and isinstance(preparation_base, str)
             and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", preparation_base))
            or (mode is None and "releasePreparationBase" not in review),
            "Invalid approved mainline preparation baseline")
    keys = ("cachedSourceCommit", "cachedPagesCommit")
    baseline = tuple(review.get(key) for key in keys) if any(key in review for key in keys) else None
    if mode == "merged-mainline":
        require(baseline is not None and baseline[0] == head,
                "Approved mainline must be the reviewed source commit")
    tag_bound = "releaseTag" in review
    identity = identity_from_tag(version, review["releaseTag"]) if tag_bound else release_identity(version)
    require(baseline is not None or not identity.layered, "Legacy snapshots cannot establish a layered release baseline")
    stem = identity.file_name.removesuffix(".jar")
    note = "releases/" + version + ".md" if preview else "CHANGELOG.md"
    sources = {"mcmod.info", note} | (set() if preview else {"README.md"})
    manifest_name = "pages/update/" + track + "/v1.json"
    jar_name, body_name, index_name = stem + ".jar", stem + "-release.md", "pages/index.html"
    copies = {}
    inputs_name = stem + "-inputs.json"
    output_names = {jar_name, body_name, manifest_name, index_name}
    if contract:
        output_names.add(inputs_name)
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
            require(data == output.read_bytes(), "Approved source differs: " + name)
        copies[name] = data
    candidate = copies[jar_name]
    require(type(review.get("artifactBytes")) is int and review["artifactBytes"] == len(candidate)
            and isinstance(review.get("artifactSha256"), str) and review["artifactSha256"].lower() == digest(candidate),
            "Approved JAR SHA or size differs")
    approved_inputs = validate_inputs(copies[inputs_name], candidate) if contract else None
    manifest = unique_json(copies[manifest_name])
    item = verify_files(version, manifest, manifest, candidate, preview, identity)
    require((item["summary"], copies[body_name].decode("utf8")) ==
            release_notes(copies[note].decode("utf8"), None if preview else version),
            "Approved release notes differ from source")
    expected_history = (published_history(version, baseline[1], local_git, unique_json)[1]
                        if baseline is not None else legacy_release_history(ROOT, version))
    # The intermediate snapshot format pinned cached refs before releaseTag and
    # public-node history were introduced. Read its original reviewed text too,
    # but only the verified, already-pushed batch may ever resume below.
    if (baseline is not None and not tag_bound and item.get("history") != expected_history
            and parse_version(version, allow_dev=False)[2] != "pre"):
        expected_history = legacy_release_history(ROOT, version)
    require(item.get("history") == expected_history, "Approved history differs from publication baseline")
    content = (jar_entries(candidate, copies["mcmod.info"], version), effective_manifest(manifest, preview),
               copies[body_name], copies[index_name])
    if with_payload:
        payload = (candidate, copies[body_name], copies[manifest_name], copies[index_name]) if contract else None
        return content, baseline, identity, tag_bound, payload, approved_inputs, preparation_base
    if with_baseline:
        return content, baseline, identity, tag_bound
    return content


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
    require(parsed, "Expected a non-dev stable/Pre/Beta/RC release version")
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
    require(found <= {identity.tag}, "Alternate release tag or tag path conflict")
    return identity.tag in found


def check_release_preparation_commit(head, source_digests, read_git, *, merged=False):
    # Both candidate preparation and new publication enforce the exact
    # immutable release-only commit; approval metadata does not replace it.
    parents = read_git("rev-list", "--parents", "-n", "1", head).decode("ascii").split()
    require(len(parents) in ((2, 3) if merged else (2,)) and parents[0] == head,
            "Expected one independent release preparation commit")
    base = parents[1]
    if merged:
        # Audit the actual merge result against the target branch before merge,
        # not the PR head or the combined-diff view (which can hide changes).
        names = read_git("diff-tree", "--no-commit-id", "--name-only", "-r",
                         "--no-renames", "-z", base, head).decode("utf8").split("\0")
        require(names[-1] == "", "Malformed release preparation diff")
        changed = set(names[:-1])
    else:
        changed = set(read_git("diff-tree", "--no-commit-id", "--name-only", "-r", head).decode().splitlines())
    require(changed == set(source_digests),
            "Release preparation commit must contain exactly its release source files")
    for name, sha in source_digests.items():
        if merged:
            entry = read_git("ls-tree", "-z", head, "--", name).decode("utf8")
            require(re.fullmatch(r"100644 blob [a-f0-9]{40,64}\t" + re.escape(name) + "\0", entry),
                    "Release source must be an ordinary committed file: " + name)
        require(digest(read_git("show", head + ":" + name)) == sha,
                "Release source differs from committed bytes: " + name)
    return base


def prepare(version, *, layered_tag=False, pack_dir=None):
    track, stage, _ = preparation_version(version)
    require(stage != "pre", "New preview releases must use preview, not the legacy pre spelling")
    identity = release_identity(version, layered=layered_tag)
    preview = bool(stage)
    note = "releases/" + version + ".md" if preview else "CHANGELOG.md"
    sources = {"mcmod.info", note} | (set() if preview else {"README.md"})
    release_path = "update/" + track + "/v1.json"
    manifest_name = "pages/" + release_path
    stem = identity.file_name.removesuffix(".jar")
    jar_name, body_name, index_name = stem + ".jar", stem + "-release.md", "pages/index.html"
    inputs_name = stem + "-inputs.json"
    outputs = {jar_name, body_name, manifest_name, index_name, inputs_name}
    single_name, preview_name = stem + "-update.json", stem + "-preview.html"
    target = BUILD / (version + "-prepared")

    def workspace_state():
        require(local_git("branch", "--show-current").decode().strip() == track, "Wrong source branch for preparation")
        require(not local_git("status", "--porcelain", "-uall"), "Commit release preparation before building a candidate")
        head, tree, branch, source_base, pages_base = local_git(
            "rev-parse", "HEAD", "HEAD^{tree}", "refs/heads/" + track,
            "refs/remotes/origin/" + track + "^{commit}", "refs/remotes/origin/gh-pages^{commit}"
        ).decode().splitlines()
        require(branch == head, "Source branch changed")
        require(not local_release_tag_state(identity, local_git), "Release tag already exists; do not prepare this version")
        copies = {name: ordinary_file(ROOT / name).read_bytes() for name in sorted(sources)}
        return head, tree, source_base, pages_base, copies

    local_output(BUILD, directory=True)
    require(not os.path.lexists(target), "Prepared candidate directory already exists; inspect it before replacing")
    initial = workspace_state()
    head, tree, source_base, pages_base, sources_raw = initial
    # Immutable commits, their ancestor relationship, and committed source bytes
    # need validating once; later checks compare the actual workspace and cached refs.
    local_git("merge-base", "--is-ancestor", source_base, head)
    merged = source_base == head
    require(merged or pack_dir is None, "--pack-dir is for the merged mainline Gradle path; legacy preparation uses its configured packs")
    preparation_base = check_release_preparation_commit(
        head, {name: digest(data) for name, data in sources_raw.items()}, local_git, merged=merged)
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
    if not merged:
        for name in outputs | {single_name, preview_name, "release-check.log"}:
            local_output(BUILD / name)
    BUILD.mkdir(exist_ok=True)
    opts = ["--pages-base", pages_base] + (["--notes", note] if preview else [])
    if identity.layered:
        opts.append("--layered-tag")
    print("Using cached origin refs only; live GitHub/Pages not checked.", flush=True)
    if merged:
        output = check_build(opts, env=local_git_env(), producer="gradle", pack_dir=pack_dir)
    else:
        check_build(opts, env=local_git_env())
        output = BUILD

    require(workspace_state() == initial, "Release source or cached baseline changed during build")
    copies = dict(sources_raw)
    for name in outputs:
        copies[name] = ordinary_file(local_output(output / name)).read_bytes()
    jar = copies[jar_name]
    validate_inputs(copies[inputs_name], jar)
    manifest = unique_json(copies[manifest_name])
    item = verify_files(version, before, manifest, jar, preview, identity)
    require(len(copies[manifest_name]) <= 2097152, "Manifest exceeds client download limit")
    single = unique_json(ordinary_file(local_output(output / single_name)).read_bytes())
    require(canonical_json(single) == canonical_json(item), "Single and complete update manifests differ")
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
                    status="local_candidate_awaiting_review",
                    verification=dict(buildAndPreviewPassed=True, candidateFilesVerified=True,
                                      livePagesVerified=False, independentReviewPassed=False,
                                      realGameVerified=False, historyPrivacyReviewed=False,
                                      maintainerApprovedSnapshot=False, published=False),
                    files={name: dict(size=len(data), sha256=digest(data)) for name, data in sorted(copies.items())})
    if merged:
        metadata.update(publicationMode="merged-mainline", releasePreparationBase=preparation_base)
    payload = (json.dumps(metadata, ensure_ascii=False, indent=2) + "\n").encode("utf8")
    write_prepared(target, copies, payload, verify_current)
    print("Local candidate:", version, target)
    print("Source:", head, "tree:", tree)
    print("Release tag:", identity.tag, "download:", item["downloadUrl"])
    if identity.layered:
        print("Layered tag: local preparation only; actual public switch requires separate explicit approval and URL verification.")
    print("GTNH range:", item.get("gtnhRange", "not specified"), "JAR SHA256:", digest(jar))
    print("Declared dependencies:", canonical_json(item.get("requiredMods", {})))
    print("Review metadata SHA256:", digest(payload))
    print("Review remaining: actual affected tests and game acceptance, independent review, "
          "history scope and full privacy, live remote baseline, explicit maintainer approval. Nothing published.")


def check_history(raw_ref, curated_ref, base_ref):
    require_complete_history(local_git)
    raw, curated, base = (resolve_commit(value, local_git) for value in (raw_ref, curated_ref, base_ref))
    actual_bases = local_git("merge-base", "--all", raw, curated).decode().splitlines()
    require(actual_bases == [base], "Original and curated history do not have the specified unique common base")
    counts = [int(local_git("rev-list", "--count", base + ".." + point)) for point in (raw, curated)]
    require(all(count > 0 for count in counts), "No completed development commits above the specified base")
    require(all(not local_git("rev-list", "--merges", base + ".." + point) for point in (raw, curated)),
            "Expected independent, linear original and curated development histories")
    raw_tree, curated_tree = local_git("rev-parse", raw + "^{tree}", curated + "^{tree}").decode().splitlines()
    require(raw_tree == curated_tree, "Original and curated development trees differ")
    local_git("diff", "--no-ext-diff", "--exit-code", raw, curated, "--")

    # Only explicit development-head or fixed version-history references protect
    # the original completed point. A reflog, detached HEAD or unrelated ref does not.
    protections = {}
    records = local_git(
        "for-each-ref", "--format=%(refname)%09%(objectname)%09%(objecttype)%09%(*objectname)%09%(*objecttype)",
        "refs/heads/dev", "refs/tags"
    ).decode().splitlines()
    for row in records:
        ref, obj, kind, peeled, peeled_kind = row.split("\t")
        dev = re.fullmatch(r"refs/heads/dev/(\d+\.\d+(?:\.\d+)?)", ref)
        history = re.fullmatch(
            r"refs/tags/(\d+\.\d+(?:\.\d+)?)/v\d+\.\d+\.\d+/(?:beta[1-9]\d*|rc[1-9]\d*|pre[1-9]\d*|stable)-history", ref)
        if dev and kind == "commit" and obj == raw:
            protections[ref] = dev[1]
        elif history and kind == "tag" and peeled_kind == "commit" and peeled == raw:
            protections[ref] = history[1]
    require(protections and len(set(protections.values())) == 1,
            "Original completed point lacks an exact dev branch or fixed annotated History protection")
    track = next(iter(protections.values()))
    cached = resolve_commit("refs/remotes/origin/" + track, local_git)
    require(local_git("merge-base", "--all", base, cached).decode().splitlines() == [base],
            "Specified base is not an ancestor of the cached source branch")
    require(local_git("merge-base", "--all", raw, cached).decode().splitlines() == [base],
            "Original development chain is already mixed into the cached source branch")
    require(cached == base or local_git("merge-base", "--all", curated, cached).decode().splitlines() == [curated],
            "Cached source advanced; check the actual publication boundary")
    # Verify connectivity of the selected reachable Git objects, not unrelated
    # working-tree files or a blanket private-files/metadata audit.
    local_git("fsck", "--connectivity-only", "--no-reflogs", "--no-dangling", raw, curated)

    print("History mapping:", track)
    print("Original:", raw, "commits:", counts[0])
    print("Curated:", curated, "commits:", counts[1])
    print("Common base:", base, "Equal tree:", raw_tree, "Actual diff: empty")
    print("Original protected by:", ", ".join(sorted(protections)))
    print("Cached origin/" + track + ":", cached, "(no live remote check)")
    print("Selected Git object connectivity: PASS")
    print("Local worktree:", "changes present" if local_git("status", "--porcelain", "-uall") else "clean")
    print("This is a read-only mapping check, not publishing approval or a full object/metadata/privacy audit.")
    print("Full fsck and independent history/privacy review remain required by the development rules.")
    print("Existing file-content/path privacy check: python tools/privacy_check.py history --ref " + raw)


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
        require(ref in allowed, "Remote alternate release tag or tag path conflict")
        require(ref not in refs and re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", obj),
                "Unexpected remote publication reference")
        refs[ref] = obj
    require(all(name in refs for name in allowed[:2]), "Missing remote publication branch")
    return refs[allowed[0]], refs[allowed[1]], refs.get(allowed[2])


def publish(version, approved=None, approved_sha256=None, *, allow_layered_tag=False, pack_dir=None):
    parsed = parse_version(version, allow_dev=False)
    require(parsed and version == version_of_source(), "Expected exact non-dev mcmod.info version")
    track, base, channel, _ = parsed
    preview = channel != "stable"
    require(git("branch", "--show-current").decode().strip() == track, "Wrong source branch")
    check_push_target()
    notes = "releases/" + version + ".md"
    allowed = {"mcmod.info", notes} if preview else {"mcmod.info", "CHANGELOG.md", "README.md"}

    def workspace():
        return (git("rev-parse", "HEAD"), git("status", "--porcelain", "-uall"),
                {f: digest((ROOT / f).read_bytes()) for f in allowed if (ROOT / f).is_file()})

    initial = workspace()
    require(not initial[1], "Commit and review the release preparation before publishing")
    head = initial[0].decode().strip()
    tree = git("rev-parse", "HEAD^{tree}").decode().strip()
    approval = load_reviewed(approved, approved_sha256, version, track, preview, head, tree, with_payload=True)
    reviewed, approved_baseline, identity, tag_bound, payload, approved_inputs, preparation_base = approval
    merged = preparation_base is not None
    require(merged or pack_dir is None, "--pack-dir is for the merged mainline Gradle path; legacy publishing uses its configured packs")
    exact = payload is not None
    if exact:
        require(channel != "pre", "New preview releases must use preview, not the legacy pre spelling")
        require(set(initial[2]) == allowed, "Missing release preparation source file")
        actual_base = check_release_preparation_commit(head, initial[2], local_git, merged=merged)
        require(not merged or actual_base == preparation_base,
                "Approved mainline preparation baseline differs")
    require(identity.layered == allow_layered_tag,
            "Layered release requires separate explicit authorization matching the reviewed tag")
    tag = identity.tag
    BUILD.mkdir(exist_ok=True)
    if not preview:
        require("当前正式版 **" + version + "**" in (ROOT / "README.md").read_text(encoding="utf8"),
                "Update README.md stable version")
    git("fetch", "--quiet", "origin", "--tags")
    source, parent, remote_tag = remote = publication_refs(track, identity)
    require(git("rev-parse", "origin/" + track).decode().strip() == source
            and git("rev-parse", "origin/gh-pages").decode().strip() == parent,
            "Remote publication refs changed during fetch")
    git("merge-base", "--is-ancestor", source, head)
    path = "update/" + track + "/v1.json"
    current_pages = pages_snapshot(parent, path)
    before, _ = current_pages
    require(before["track"] == track and type(before["schemaVersion"]) is int
            and before["schemaVersion"] == 1, "Wrong baseline")
    stem = "GTNH-ClientTweaks-" + version
    files = [BUILD / (stem + ".jar"), BUILD / (stem + "-release.md"),
             BUILD / "pages" / path, BUILD / "pages/index.html"]
    marker = local_output(BUILD / (stem + "-verified.json"))

    def fingerprint():
        data = payload if exact else (p.read_bytes() for p in files)
        return [git("rev-parse", "HEAD").decode().strip(), *[digest(blob) for blob in data]]

    def recheck_approval():
        require(load_reviewed(approved, approved_sha256, version, track, preview, head, tree, with_payload=True)
                == approval, "Approved snapshot changed during build")

    def marker_data(parent, verified):
        # New markers bind the approval metadata itself. Legacy markers bind
        # the verified build output that already went to the remote.
        return {"contract": "exact-v1", "approval": approved_sha256.lower(),
                "parent": parent, "verified": verified} if exact else [parent, *verified]

    tagged = local_release_tag_state(identity, git)
    tag_object = None
    staged = None
    if tagged:
        require(git("rev-parse", "refs/tags/" + tag + "^{commit}").decode().strip() == head
                and marker.exists(), "Tag exists without matching verified build. Inspect manually.")
        tag_object = git("rev-parse", "refs/tags/" + tag).decode().strip()
        staged = unique_json(marker.read_bytes())
        if exact:
            require(isinstance(staged, dict) and staged == marker_data(staged.get("parent"), fingerprint()),
                    "Tag exists without matching verified build. Inspect manually.")
            staged_parent = staged["parent"]
        else:
            require(isinstance(staged, list) and staged[1:] == fingerprint(),
                    "Tag exists without matching verified build. Inspect manually.")
            staged_parent = staged[0]
        staged_pages = pages_snapshot(exact_commit(staged_parent), path)

    # A local tag alone does not establish a prior publication. The atomic
    # source/tag push must be visible at both exact remote references.
    already_pushed = tagged and source == head and remote_tag == tag_object
    require(already_pushed or remote_tag is None, "Remote release tag or source conflicts with the verified batch")
    if approved_baseline is not None:
        source_base, pages_base = map(exact_commit, approved_baseline)
        require((source_base == head) if merged else (source_base != head),
                "Approved source baseline does not match publication mode")
        git("merge-base", "--is-ancestor", source_base, head)
        require(already_pushed or source == source_base, "Approved source baseline changed; re-review")
        base_pages = pages_snapshot(pages_base, path)
        if tagged:
            require(same_pages(staged_pages, base_pages), "Verified build differs from approved Pages baseline")
    else:
        require(already_pushed, "Missing approved publication baseline; prepare and review a new candidate")
        # Older approved snapshots had no cached ref fields. Only a verified
        # batch whose source/tag actually reached origin may resume.
        base_pages = staged_pages
    require(already_pushed or tag_bound, "Missing approved release tag; prepare and review a new candidate")
    require(already_pushed or exact, "Legacy approval may only resume an already-pushed batch; prepare and review anew")
    require(already_pushed or channel != "pre", "New preview releases must use preview, not the legacy pre spelling")

    published = bool(already_pushed and same_pages(current_pages,
        (unique_json(payload[2]), payload[3]) if exact else (unique_json(files[2].read_bytes()), files[3].read_bytes())))
    require(published or same_pages(current_pages, base_pages), "Approved Pages baseline changed; re-review")
    if approved_baseline is not None:
        expected_history = published_history(version, pages_base, local_git, unique_json)[1]
        if not published and parent != pages_base:
            require(published_history(version, parent, local_git, unique_json)[1] == expected_history,
                    "Approved published history changed; re-review")
        if not tag_bound:
            # The complete legacy manifest already passed the original history check;
            # bind the retry to that precise reviewed text, not a regenerated new history.
            approved_manifest = unique_json(reviewed[1])
            expected_history = (approved_manifest["prerelease"] if preview else approved_manifest)["history"]
    else:
        expected_history = legacy_release_history(ROOT, version)
    if not already_pushed:
        require(canonical_json(unique_json(download(SITE + path + "?check=" + str(time.time_ns()), 2097152)))
                == canonical_json(before), "Wait for Pages to match origin/gh-pages")
    if not tagged:
        options = ["--pages-base", pages_base]
        if identity.layered:
            options.append("--layered-tag")
        if preview:
            options += ["--notes", notes]
        else:
            require(tuple(map(int, base.split("."))) > tuple(map(int, before["version"].split("-")[1].split("."))),
                    "Stable release must advance")
        if merged:
            output = check_build(options, producer="gradle", pack_dir=pack_dir)
            files = [output / (stem + ".jar"), output / (stem + "-release.md"),
                     output / "pages" / path, output / "pages/index.html"]
        else:
            check_build(options)
            output = BUILD

    jar, body_file, update, index = files
    if exact and tagged:
        raw, body_raw, update_raw, index_raw = payload
    else:
        raw, body_raw, update_raw, index_raw = (p.read_bytes() for p in files)
        if exact:
            rebuilt_inputs = ordinary_file(output / (stem + "-inputs.json")).read_bytes()
            require(validate_inputs(rebuilt_inputs, raw) == approved_inputs,
                    "Rebuilt production inputs differ from approved snapshot; re-review")
    manifest = unique_json(update_raw)
    body = body_raw.decode("utf8")
    item = verify_files(version, before, manifest, raw, preview, identity)
    stable_identity = identity_from_item(manifest)
    require(len(update_raw) <= 2097152, "Manifest exceeds client download limit")
    require(item.get("history") == expected_history, "Release history differs from approved publication baseline")
    source = (ROOT / (notes if preview else "CHANGELOG.md")).read_text(encoding="utf8")
    require((item["summary"], body) == release_notes(source, None if preview else version),
            "Release notes differ from source")
    actual = (jar_entries(raw, (ROOT / "mcmod.info").read_bytes(), version),
              effective_manifest(manifest, preview), body_raw, index_raw)
    require(actual == reviewed, "Rebuilt JAR contents, release notes or Pages differ from approved snapshot; re-review")
    recheck_approval()
    if exact:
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
    if merged:
        # Source already arrived through reviewed PR/merge. Publishing cannot
        # modify that branch, even if local refs are subsequently moved.
        push_refs(f"{tag_object}:refs/tags/{tag}")
        require(publication_refs(track, identity) == (head, parent, tag_object),
                "Remote mainline or publication refs changed after tag; retry the verified batch after review")
        print("OK tag (source already merged)", tag, flush=True)
    else:
        push_refs(f"{head}:refs/heads/{track}", f"{tag_object}:refs/tags/{tag}", atomic=True)
        print("OK source + tag", tag, flush=True)
    publish_jar(request, item, body, raw, preview, identity)
    if not published:
        check_push_target()
        require(publication_refs(track, identity) == (head, parent, tag_object),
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
    mode.add_argument("--check-history", nargs=2, metavar=("RAW", "CURATED"), help="verify local original and curated development mapping")
    parser.add_argument("--pack-dir", type=Path, help="Explicit four official static packs for Gradle full verification")
    parser.add_argument("--base", help="expected common public base for --check-history")
    parser.add_argument("--approved", type=Path, help="Independent reviewed candidate metadata.json")
    parser.add_argument("--approved-sha256", help="Metadata SHA256 from the maintainer's approval")
    parser.add_argument("--layered-tag", action="store_true", help="Select layered tag for LOCAL --prepare")
    parser.add_argument("--allow-layered-tag", action="store_true",
                        help="Separate explicit approval of the already reviewed layered tag for --publish")
    args = parser.parse_args()
    if args.layered_tag and not args.prepare:
        parser.error("--layered-tag requires --prepare")
    if args.allow_layered_tag and not args.publish:
        parser.error("--allow-layered-tag requires --publish")
    if args.check_history and args.pack_dir:
        parser.error("--pack-dir does not apply to --check-history")
    if bool(args.check_history) != bool(args.base):
        parser.error("--check-history requires --base; --base requires --check-history")
    if args.publish:
        if not args.approved or not args.approved_sha256:
            parser.error("--publish requires --approved and --approved-sha256")
        publish(args.publish, args.approved, args.approved_sha256, allow_layered_tag=args.allow_layered_tag, pack_dir=args.pack_dir)
    else:
        if args.approved or args.approved_sha256:
            parser.error("Approval options require --publish")
        if args.prepare:
            prepare(args.prepare, layered_tag=args.layered_tag, pack_dir=args.pack_dir)
        elif args.check_history:
            check_history(*args.check_history, args.base)
        else:
            BUILD.mkdir(exist_ok=True)
            if args.pack_dir:
                check_build([], producer="gradle", pack_dir=args.pack_dir)
            else:
                check_build([])
            print("Local checks only:", version_of_source())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        sys.exit("Stopped: " + str(error))
