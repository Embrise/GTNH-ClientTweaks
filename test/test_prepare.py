import contextlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import release as r


REPOSITORY = Path(__file__).resolve().parent.parent
def item(version, layered=False):
    raw = b"previous synthetic artifact"
    identity = r.release_identity(version, layered=layered)
    return dict(track="2.9", schemaVersion=1, version=version, fileName=identity.file_name, size=len(raw),
                sha256=r.digest(raw), releaseUrl=identity.release_url, downloadUrl=identity.download_url,
                summary="previous", history={}, requiredMods={})


FIXTURE_GRADLE = """from pathlib import Path
import hashlib,json,zipfile,os,tempfile
ROOT=Path(__file__).resolve().parents[1]
def build_result(*,full,candidate,pack_dir):
    assert full and candidate and pack_dir
    mode=os.environ.get("PREPARE_FIXTURE_MODE","")
    if mode=="build-fail":
        raise ValueError("fixture verified build failure")
    version=json.loads((ROOT/'mcmod.info').read_bytes())[0]['version']
    results=ROOT/'build/gradle/results'
    results.mkdir(parents=True,exist_ok=True)
    result=Path(tempfile.mkdtemp(prefix='fixture-',dir=results))
    jar=result/('GTNH-ClientTweaks-'+version+'.jar')
    with zipfile.ZipFile(jar,'w') as z:
        z.writestr('mcmod.info',(ROOT/'mcmod.info').read_bytes() if mode!="wrong-jar-version" else b'[{"version":"2.9-0.4.0"}]')
        z.writestr('fixture.class',b'fixture payload')
    if mode=="bad-jar":
        jar.write_bytes(b"not a jar")
    raw=jar.read_bytes()
    sha=hashlib.sha256(raw).hexdigest()
    rec=dict(name='fixture.bin',size=1,sha256='1'*64)
    jar.with_name(jar.stem+'-inputs.json').write_text(json.dumps(dict(artifactSha256=sha,inputs=dict(compiler=[rec],classpath=[rec],target=8,javacVersion='fixture'))),encoding='utf8')
    (result/'pages').mkdir()
    html=b'<html>fixture page</html>'
    jar.with_name(jar.stem+'-preview.html').write_bytes(html)
    (result/'pages/index.html').write_bytes(html)
    return dict(result=result.relative_to(ROOT).as_posix(),artifact=jar.relative_to(ROOT).as_posix(),sha256=sha,size=len(raw))
"""

# Use the real candidate metadata writer, then inject synthetic corruption.
FIXTURE_METADATA = """
import os,subprocess
_real_write_candidate_materials=write_candidate_materials
def write_candidate_materials(root,directory,pages_base,notes=None,read_git=None):
    result=_real_write_candidate_materials(root,directory,pages_base,notes,read_git=read_git)
    mode=os.environ.get("PREPARE_FIXTURE_MODE","")
    stem='GTNH-ClientTweaks-'+result['version']
    single=directory/(stem+'-update.json')
    full=directory/'pages/update/2.9/v1.json'
    if mode=="wrong-single":
        single.write_text(json.dumps(dict(result,summary="wrong single")),encoding="utf8")
    elif mode=="duplicate-json":
        full.write_text('{"track":"2.9",'+full.read_text('utf8')[1:],encoding="utf8")
    elif mode in ("wrong-stable","wrong-history"):
        manifest=json.loads(full.read_bytes())
        if mode=="wrong-stable":
            manifest["summary"]="changed stable root"
        else:
            node=manifest["prerelease"]
            node["history"]={"unreviewed":"bad history"}
            single.write_text(json.dumps(node),encoding="utf8")
        full.write_text(json.dumps(manifest),encoding="utf8")
    elif mode=="wrong-body":
        (directory/(stem+'-release.md')).write_bytes(b"bad")
    elif mode=="source-drift":
        notes.write_bytes(notes.read_bytes()+b" changed")
    elif mode=="cache-drift":
        subprocess.run(['git','update-ref','refs/remotes/origin/gh-pages','refs/remotes/origin/2.9'],check=True)
    return result
"""


class PreparedFixture:
    """Real local Git repository + actual release.py CLI; only the expensive build is synthesized."""
    def __init__(self, folder, version):
        self.root = Path(folder) / "repo"
        self.root.mkdir()
        self.trace = Path(folder) / "git-trace.jsonl"
        self.version = version
        self.preview = "-" in version.removeprefix("2.9-")
        self.note = self.root / ("releases/" + version + ".md" if self.preview else "CHANGELOG.md")
        self.target = self.root / "build" / (version + "-prepared")
        guard = Path(folder) / "guard"
        guard.mkdir()
        # Network access through Python fails immediately, Git invocation trace
        # below independently checks no remote/credential/Git write operations.
        (guard / "sitecustomize.py").write_text(
            "import socket\ndef reject(*a, **kw): raise RuntimeError('network forbidden in fixture')\n"
            "socket.create_connection = reject\nsocket.socket.connect = reject\nsocket.socket.connect_ex = reject\n",
            encoding="utf8")
        self.env = dict(os.environ, GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1",
                        GIT_CONFIG_COUNT="0", GIT_CONFIG_PARAMETERS="",
                        GIT_TERMINAL_PROMPT="0", PYTHONDONTWRITEBYTECODE="1", PYTHONPATH=str(guard))
        self.git("init", "--initial-branch=2.9")
        self.git("config", "user.name", "Preparation Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "core.autocrlf", "false")
        (self.root / ".gitignore").write_bytes(b"/build/\n__pycache__/\n")
        (self.root / ".gitattributes").write_bytes(b"* text eol=lf\n")
        shutil.copyfile(REPOSITORY / "release.py", self.root / "release.py")
        (self.root / "tools").mkdir()
        for f in ("release_notes.py", "privacy_check.py", "version.py", "release_identity.py"):
            shutil.copyfile(REPOSITORY / "tools" / f, self.root / "tools" / f)
        (self.root / "tools/gradle_build.py").write_text(FIXTURE_GRADLE, encoding="utf8")
        metadata = self.root / "tools/release_notes.py"
        metadata.write_text(metadata.read_text("utf8") + FIXTURE_METADATA, encoding="utf8")
        (self.root / "tools/packs.py").write_text("def versions(): return ['2.9.0','2.9.3']\n", encoding="utf8")
        (self.root / "test").mkdir()
        (self.root / "test/preview.js").write_bytes(b"console.log('fixture preview pass');\n")
        (self.root / "releases").mkdir()
        (self.root / "releases/2.9-0.4.1-beta1.md").write_bytes("### 新增\n- earlier beta\n".encode("utf8"))
        (self.root / "mcmod.info").write_bytes(b'[{"version":"2.9-0.4.1-beta1"}]')
        (self.root / "README.md").write_bytes("当前正式版 **2.9-0.4.0**\n".encode("utf8"))
        (self.root / "CHANGELOG.md").write_bytes("## 2.9-0.4.0 — 2026-01-01\n### 新增\n- earlier stable\n".encode("utf8"))
        self.git("add", ".")
        self.git("commit", "-m", "fixture public base")
        self.base = self.git("rev-parse", "HEAD").decode().strip()
        self.git("update-ref", "refs/remotes/origin/2.9", self.base)
        self.git("switch", "--orphan", "fixture-pages")
        self.baseline = dict(item("2.9-0.4.0"), prerelease=item("2.9-0.4.1-beta1"))
        p = self.root / "update/2.9/v1.json"
        p.parent.mkdir(parents=True)
        p.write_bytes(json.dumps(self.baseline).encode("utf8"))
        (self.root / "index.html").write_bytes(b"published preview fixture")
        self.git("add", ".")
        self.git("commit", "-m", "fixture cached Pages")
        self.pages = self.git("rev-parse", "HEAD").decode().strip()
        self.git("update-ref", "refs/remotes/origin/gh-pages", self.pages)
        self.git("switch", "2.9")
        (self.root / "mcmod.info").write_bytes(json.dumps([dict(version=version)]).encode())
        if self.preview:
            self.note.write_bytes("### 修复\n- actual fixture note\n".encode("utf8"))
        else:
            self.note.write_bytes(("## " + version + " — 2026-01-02\n### 新增\n- actual fixture note\n\n").encode("utf8")
                                  + self.note.read_bytes())
            (self.root / "README.md").write_bytes(("当前正式版 **" + version + "**\n").encode("utf8"))
        self.git("add", ".")
        self.git("commit", "-m", "fixture release")
        self.head = self.git("rev-parse", "HEAD").decode().strip()
        self.tree = self.git("rev-parse", "HEAD^{tree}").decode().strip()
        self.git("update-ref", "refs/remotes/origin/2.9", self.head)

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, env=self.env, check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout

    def execute(self, *args, mode=""):
        if self.trace.exists():
            self.trace.unlink()
        return subprocess.run([sys.executable, "-B", "release.py", *args], cwd=self.root,
                              env=dict(self.env, GIT_TRACE2_EVENT=str(self.trace), PREPARE_FIXTURE_MODE=mode),
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf8", errors="replace",
                              timeout=45)

    def prepare(self, mode=""):
        return self.execute("--prepare", self.version, "--pack-dir", "build/fixture-packs", mode=mode)

    def refs(self):
        return self.git("for-each-ref", "--format=%(refname) %(objectname)")

    def assert_read_only_git(self, test):
        calls = [json.loads(line).get("argv") for line in self.trace.read_text("utf8").splitlines()
                 if json.loads(line).get("event") == "start"]
        commands = [call[1:] for call in calls if call and len(call) > 1]
        test.assertTrue(commands)
        for cmd in commands:
            test.assertIn(cmd[0], {"branch", "status", "rev-parse", "tag", "merge-base", "rev-list", "diff-tree", "show", "log", "cat-file", "ls-tree", "ls-files"}, cmd)
            if cmd[0] == "tag":
                test.assertEqual(cmd[1], "--list", cmd)
            if cmd[0] == "ls-files":
                test.assertEqual(cmd[1:], ["-z", "--cached", "--others", "--exclude-standard"], cmd)


class PrepareTest(unittest.TestCase):
    @contextlib.contextmanager
    def fixture(self, version="2.9-0.4.1-beta2"):
        with tempfile.TemporaryDirectory(prefix="ct-prepare-cli-") as temp:
            yield PreparedFixture(temp, version)

    def assert_rejected(self, f, result, pattern=None):
        self.assertNotEqual(result.returncode, 0, result.stdout)
        if pattern:
            self.assertRegex(result.stdout, pattern)
        self.assertFalse((f.target / "metadata.json").exists())

    def test_actual_cli_stable_and_preview(self):
        for version in ("2.9-0.4.1", "2.9-0.4.1-beta2", "2.9-0.4.1-rc1", "2.9-0.4.2-preview1"):
            with self.subTest(version=version), self.fixture(version) as f:
                refs = f.refs()
                result = f.prepare()
                self.assertEqual(result.returncode, 0, result.stdout)
                f.assert_read_only_git(self)
                self.assertEqual(f.refs(), refs)
                self.assertEqual(f.git("status", "--porcelain"), b"")
                p = f.target / "metadata.json"
                m = json.loads(p.read_bytes())
                self.assertIn(r.digest(p.read_bytes()), result.stdout)
                self.assertIn("cached origin refs only", result.stdout)
                self.assertEqual(m["cachedSourceCommit"], f.head)
                self.assertEqual(m["cachedPagesCommit"], f.pages)
                self.assertEqual(m["sourceCommit"], f.head)
                self.assertEqual(m["releaseTag"], "v" + version)
                self.assertFalse(m["verification"]["maintainerApprovedSnapshot"])
                self.assertFalse(m["verification"]["livePagesVerified"])
                self.assertEqual(m["artifactContract"], "exact-v1")
                self.assertEqual(len(m["files"]), 7 if f.preview else 8)
                manifest = json.loads((f.target / "pages/update/2.9/v1.json").read_bytes())
                selected = manifest["prerelease"] if f.preview else manifest
                self.assertEqual(selected["history"],
                                 ({"2.9-0.4.1-beta1": "previous"} if f.preview and "-0.4.1-" in version else {}) |
                                 {"2.9-0.4.0": "previous"})
                for n, d in m["files"].items():
                    q = f.target / n
                    self.assertEqual(r.digest(q.read_bytes()), d["sha256"])
                    self.assertEqual(q.stat().st_size, d["size"])
                prior = p.read_bytes()
                with patch.multiple(r, ROOT=f.root, BUILD=f.root / "build"):
                    loaded = r.load_reviewed(p, r.digest(prior), version, "2.9", f.preview, f.head, f.tree)
                    self.assertEqual(len(loaded[0][0]), 2)
                original = next((f.root / "build/gradle/results").glob("*/GTNH-ClientTweaks-" + version + ".jar"))
                candidate = f.target / original.name
                self.assertFalse(original.samefile(candidate))
                original.write_bytes(b"changed build output after preparation")
                self.assertEqual(r.digest(candidate.read_bytes()), m["artifactSha256"])
                again = f.prepare()
                self.assertNotEqual(again.returncode, 0)
                self.assertIn("already exists", again.stdout)
                self.assertEqual(p.read_bytes(), prior)

    def test_flat_candidates_and_historical_layered_conflicts(self):
        for version in ("2.9-0.4.1", "2.9-0.4.1-beta2", "2.9-0.4.2-preview1"):
            with self.subTest(version=version), self.fixture(version) as f:
                chosen = r.release_identity(version)
                self.assert_rejected(f, f.execute("--prepare", version, "--pack-dir", "fixture", "--layered-tag"))
                for conflict in (chosen.alternate_tag, chosen.tag + "/child"):
                    f.git("tag", conflict)
                    self.assert_rejected(f, f.prepare(), "tag path conflict")
                    self.assertFalse((f.root / "build/gradle/results").exists())
                    f.git("tag", "-d", conflict)
                f.git("switch", "fixture-pages")
                baseline = dict(item("2.9-0.4.0", layered=True), prerelease=f.baseline["prerelease"])
                (f.root / "update/2.9/v1.json").write_bytes(json.dumps(baseline).encode())
                f.git("add", "update/2.9/v1.json")
                f.git("commit", "-m", "fixture historical layered stable root")
                f.git("update-ref", "refs/remotes/origin/gh-pages", "HEAD")
                f.git("switch", "2.9")
                refs=f.refs()
                action=f.prepare()
                self.assertEqual(action.returncode,0,action.stdout)
                f.assert_read_only_git(self)
                self.assertEqual(f.refs(),refs)
                metadata=f.target/"metadata.json"
                raw=metadata.read_bytes()
                self.assertEqual(json.loads(raw)["releaseTag"],chosen.tag)
                manifest=json.loads((f.target/"pages/update/2.9/v1.json").read_bytes())
                actual=manifest["prerelease"] if f.preview else manifest
                self.assertEqual(actual["releaseUrl"],chosen.release_url)
                self.assertEqual(actual["downloadUrl"],chosen.download_url)
                if f.preview:
                    self.assertEqual({k:v for k,v in manifest.items() if k!="prerelease"},
                                     {k:v for k,v in baseline.items() if k!="prerelease"})
                with patch.multiple(r,ROOT=f.root,BUILD=f.root/"build"):
                    r.load_reviewed(metadata,r.digest(raw),version,"2.9",f.preview,f.head,f.tree)
                    changed=dict(json.loads(raw),releaseTag=chosen.alternate_tag)
                    metadata.write_bytes(json.dumps(changed).encode())
                    with self.assertRaisesRegex(ValueError,"flat identity"):
                        r.load_reviewed(metadata,r.digest(metadata.read_bytes()),version,"2.9",f.preview,f.head,f.tree)

    def test_withdrawn_public_preview_history_never_uses_drafts(self):
        with self.fixture("2.9-0.4.1-beta12") as f:
            f.git("switch", "fixture-pages")
            path = f.root / "update/2.9/v1.json"
            # Actual public path history contains beta2 and beta10, but not beta11.
            for number in (2, 10):
                published = dict(f.baseline, prerelease=dict(item(f"2.9-0.4.1-beta{number}"),
                    summary=f"published beta {number}",
                    history={"2.9-0.4.1-beta11": "unverified nested entry"}))
                path.write_bytes(json.dumps(published).encode())
                f.git("add", "update/2.9/v1.json")
                f.git("commit", "-m", "fixture published preview")
            # Withdrawal changes recommendation, not the fact a preview was public.
            withdrawn = dict(f.baseline)
            del withdrawn["prerelease"]
            path.write_bytes(json.dumps(withdrawn).encode())
            f.git("add", "update/2.9/v1.json")
            f.git("commit", "-m", "fixture withdrew preview")
            f.git("update-ref", "refs/remotes/origin/gh-pages", "HEAD")
            f.git("switch", "2.9")
            (f.root / "releases/2.9-0.4.1-beta11.md").write_text("unpublished draft", encoding="utf8")
            # Put the draft before, not in, the independent release commit.
            f.git("reset", "--soft", "HEAD~1")
            f.git("restore", "--staged", str(f.note.relative_to(f.root)), "mcmod.info")
            f.git("add", "releases/2.9-0.4.1-beta11.md")
            f.git("commit", "-m", "fixture unpublished draft")
            f.git("add", f.note.relative_to(f.root), "mcmod.info")
            f.git("commit", "-m", "fixture release after draft")
            f.git("update-ref", "refs/remotes/origin/2.9", "HEAD")
            refs = f.refs()
            result = f.prepare()
            self.assertEqual(result.returncode, 0, result.stdout)
            f.assert_read_only_git(self)
            self.assertEqual(f.refs(), refs)
            manifest = json.loads((f.target / "pages/update/2.9/v1.json").read_bytes())
            self.assertEqual(list(manifest["prerelease"]["history"].items()), [
                ("2.9-0.4.1-beta10", "published beta 10"),
                ("2.9-0.4.1-beta2", "published beta 2"),
                ("2.9-0.4.1-beta1", "previous"),
                ("2.9-0.4.0", "previous")])
            self.assertEqual({k: v for k, v in manifest.items() if k != "prerelease"}, withdrawn)

    def test_withdrawn_higher_preview_cannot_reopen_earlier_stage(self):
        with self.fixture("2.9-0.4.2-preview2") as f:
            f.git("switch", "fixture-pages")
            path = f.root / "update/2.9/v1.json"
            path.write_bytes(json.dumps(dict(f.baseline, prerelease=item("2.9-00.04.002-pre10"))).encode())
            f.git("add", "update/2.9/v1.json")
            f.git("commit", "-m", "fixture higher published preview")
            path.write_bytes(json.dumps(f.baseline).encode())
            f.git("add", "update/2.9/v1.json")
            f.git("commit", "-m", "fixture withdrew preview")
            f.git("update-ref", "refs/remotes/origin/gh-pages", "HEAD")
            f.git("switch", "2.9")
            refs = f.refs()
            self.assert_rejected(f, f.prepare(), "advance beyond previously published")
            self.assertFalse((f.root / "build/gradle/results").exists())
            self.assertEqual(f.refs(), refs)
            f.assert_read_only_git(self)

    def test_legacy_pre_is_readable_but_not_new_release(self):
        with self.fixture("2.9-0.4.2-pre1") as f:
            self.assert_rejected(f, f.prepare(), "must use preview")
            self.assertFalse((f.root / "build/gradle/results").exists())
        with self.fixture("2.9-0.4.2-preview1") as f:
            # Same phase/number under the old public spelling blocks a new tag.
            f.git("tag", "v2.9-0.4.2-pre1", f.base)
            self.assert_rejected(f, f.prepare(), "tag path conflict")

    def test_merged_mainline_prepare_first_parent_diff(self):
        for kind in ("single", "merge", "mixed"):
            with self.subTest(kind=kind), self.fixture() as f:
                if kind != "single":
                    f.git("branch", "release-preparation", f.head)
                    f.git("reset", "--hard", f.base)  # disposable fixture only
                    (f.root / "feature.txt").write_bytes(b"already merged feature")
                    f.git("add", "feature.txt")
                    f.git("commit", "-m", "feature landed before release")
                    base = f.git("rev-parse", "HEAD").decode().strip()
                    f.git("merge", "--no-ff", "--no-commit", "release-preparation")
                    if kind == "mixed":
                        (f.root / "unexpected.java").write_bytes(b"mixed source")
                        f.git("add", "unexpected.java")
                    f.git("commit", "-m", "merge independent release preparation")
                else:
                    base = f.base
                head = f.git("rev-parse", "HEAD").decode().strip()
                f.git("update-ref", "refs/remotes/origin/2.9", head)
                refs = f.refs()
                result = f.execute("--prepare", f.version, "--pack-dir", "build/fixture-packs")
                self.assertEqual(f.refs(), refs)
                f.assert_read_only_git(self)
                if kind == "mixed":
                    self.assert_rejected(f, result, "Release preparation commit must contain exactly")
                    self.assertFalse((f.root / "build/gradle/results").exists())
                else:
                    self.assertEqual(result.returncode, 0, result.stdout)
                    m = json.loads((f.target / "metadata.json").read_bytes())
                    self.assertEqual(m["publicationMode"], "merged-mainline")
                    self.assertEqual(m["releasePreparationBase"], base)
                    self.assertEqual(m["cachedSourceCommit"], head)
                    self.assertEqual(m["sourceCommit"], head)

    def test_reject_invalid_unpublished_boundary_and_existing_directory(self):
        with self.fixture() as f:
            original = f.note.read_bytes()
            refs = f.refs()
            for version in (f.version + "-dev1", "2.9-0.4.2-beta1"):
                self.assert_rejected(f, f.execute("--prepare", version, "--pack-dir", "fixture"))
            self.assert_rejected(f, f.execute("--prepare", f.version, "--pack-dir", "fixture", "--approved", "unused"))
            f.git("switch", "-c", "dev/2.9")
            self.assert_rejected(f, f.prepare(), "Wrong source branch")
            f.git("switch", "2.9")
            f.git("branch", "-d", "dev/2.9")
            f.note.write_bytes(original + b"dirty")
            self.assert_rejected(f, f.prepare(), "Commit release preparation")
            f.note.write_bytes(original)
            f.target.mkdir(parents=True)
            marker = f.target / "existing.txt"
            marker.write_bytes(b"keep untouched")
            self.assert_rejected(f, f.prepare(), "already exists")
            self.assertEqual(marker.read_bytes(), b"keep untouched")
            marker.unlink()
            f.target.rmdir()
            f.git("tag", "v" + f.version)
            self.assert_rejected(f, f.prepare(), "Release tag already exists")
            f.git("tag", "-d", "v" + f.version)
            f.git("update-ref", "-d", "refs/remotes/origin/gh-pages", f.pages)
            self.assert_rejected(f, f.prepare())
            f.git("update-ref", "refs/remotes/origin/gh-pages", f.pages)
            f.git("update-ref", "refs/remotes/origin/2.9", f.pages)
            self.assert_rejected(f, f.prepare())
            f.git("update-ref", "refs/remotes/origin/2.9", f.base)
            self.assert_rejected(f, f.prepare(), "already be merged")
            f.git("update-ref", "refs/remotes/origin/2.9", f.head)
            f.git("switch", "fixture-pages")
            invalid = dict(f.baseline, schemaVersion=True)
            (f.root / "update/2.9/v1.json").write_bytes(json.dumps(invalid).encode())
            f.git("add", "update/2.9/v1.json")
            f.git("commit", "-m", "invalid cached root")
            bad_pages = f.git("rev-parse", "HEAD").decode().strip()
            f.git("update-ref", "refs/remotes/origin/gh-pages", bad_pages)
            f.git("switch", "2.9")
            self.assert_rejected(f, f.prepare(), "Wrong or non-advancing cached stable manifest")
            f.git("update-ref", "refs/remotes/origin/gh-pages", f.pages)
            f.git("update-ref", "refs/heads/fixture-pages", f.pages, bad_pages)
            self.assertEqual(f.refs(), refs)
            self.assertFalse(f.target.exists())
            self.assertFalse((f.root / "build/gradle/results").exists())

    def test_fresh_gradle_result_preserves_old_build(self):
        with self.fixture() as f:
            old=f.root/"build"/("GTNH-ClientTweaks-"+f.version+".jar")
            old.parent.mkdir()
            old.write_bytes(b"frozen historical output")
            result=f.prepare()
            self.assertEqual(result.returncode,0,result.stdout)
            self.assertEqual(old.read_bytes(),b"frozen historical output")
            self.assertNotEqual((f.target/old.name).read_bytes(),old.read_bytes())

    def test_build_and_candidate_validation_fail_closed(self):
        with self.fixture() as f:
            original = f.note.read_bytes()
            refs = f.refs()
            for mode in ("build-fail", "bad-jar", "wrong-jar-version", "duplicate-json",
                         "wrong-single", "wrong-stable", "wrong-body", "wrong-history", "source-drift", "cache-drift"):
                with self.subTest(mode=mode):
                    self.assert_rejected(f, f.prepare(mode=mode))
                    self.assertFalse(f.target.exists())
                    if mode == "source-drift":
                        f.note.write_bytes(original)
                    elif mode == "cache-drift":
                        f.git("update-ref", "refs/remotes/origin/gh-pages", f.pages)
                    else:
                        f.assert_read_only_git(self)
                    self.assertEqual(f.refs(), refs)

    def test_unfinished_snapshot_cannot_be_reviewed(self):
        with tempfile.TemporaryDirectory(prefix="ct-prepare-cleanup-") as temp:
            target = Path(temp) / "candidate"
            copies = {"example/file.txt": b"fixture"}
            m = dict(version="2.9-0.4.1", sourceCommit="a"*40, sourceTree="b"*40)
            payload = json.dumps(m).encode()
            with patch.object(r, "load_reviewed"), self.assertRaisesRegex(ValueError, "source changed"):
                def changed():
                    raise ValueError("source changed before final snapshot review")
                r.write_prepared(target, copies, payload, changed)
            self.assertFalse(target.exists())
            self.assertFalse((target / "metadata.json").exists())

    def test_wrong_cached_root_and_nonadvancing_preview(self):
        before = dict(item("2.9-0.4.0"), prerelease=item("2.9-0.4.1-beta1"))
        for invalid in (dict(before, schemaVersion=True), dict(before, track="2.10"),
                        dict(before, size=1.0), dict(before, version="2.9-0.4.0-beta1"),
                        dict(before, releaseUrl="https://example.com/wrong")):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                r.cached_preparation_baseline("2.9-0.4.1-beta2", invalid)
        with self.assertRaises(ValueError):
            r.cached_preparation_baseline("2.9-0.4.1-beta1", before)
        with self.assertRaises(ValueError):
            r.cached_preparation_baseline("2.9-0.4.0", before)
        with self.assertRaisesRegex(ValueError, "Wrong or non-advancing cached stable manifest"):
            r.cached_preparation_baseline("2.10-0.4.1-beta2", before)
        with self.assertRaisesRegex(ValueError, "Preview must advance beyond the cached preview"):
            r.cached_preparation_baseline("2.9-0.4.1-beta10",
                                          dict(before, prerelease=item("2.10-0.4.1-beta2")))
        r.cached_preparation_baseline("2.9-0.4.1-beta10",
                                      dict(before, prerelease=item("2.9-0.4.1-beta2")))


if __name__ == "__main__":
    unittest.main()
