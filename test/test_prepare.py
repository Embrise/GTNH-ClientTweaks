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
from tools.release_identity import ReleaseIdentity


REPOSITORY = Path(__file__).resolve().parent.parent
def item(version):
    raw = b"previous synthetic artifact"
    identity = ReleaseIdentity(version, "v" + version)
    return dict(track="2.9", schemaVersion=1, version=version, fileName=identity.file_name, size=len(raw),
                sha256=r.digest(raw), releaseUrl=identity.release_url, downloadUrl=identity.download_url,
                summary="previous", history={}, requiredMods={})


FIXTURE_GRADLE = """from pathlib import Path
import hashlib,json,zipfile,os,tempfile
ROOT=Path(__file__).resolve().parents[1]
def workspace(root):
    base=root/'build/gradle'
    (base/'results').mkdir(parents=True,exist_ok=True)
    return base
def local_gradle(root,*tasks,result,candidate=False):
    mode=os.environ.get("PREPARE_FIXTURE_MODE","")
    assert tasks[0]==('compareCandidate' if mode.startswith('reuse') else 'fullVerification') and candidate
    if mode=="build-fail":
        raise ValueError("fixture verified build failure")
    version=json.loads((root/'mcmod.info').read_bytes())[0]['version']
    jar=result/('GTNH-ClientTweaks-'+version+'.jar')
    with zipfile.ZipFile(jar,'w') as z:
        z.writestr(zipfile.ZipInfo('mcmod.info'),(ROOT/'mcmod.info').read_bytes() if mode!="wrong-jar-version" else b'[{"version":"2.9-0.4.0"}]')
        z.writestr(zipfile.ZipInfo('fixture.class'),b'changed' if mode=='reuse-jar' else b'fixture payload')
    if mode=="bad-jar":
        jar.write_bytes(b"not a jar")
    raw=jar.read_bytes()
    sha=hashlib.sha256(raw).hexdigest()
    rec=dict(name='fixture.bin',size=2 if mode=='reuse-input' else 1,sha256='1'*64)
    jar.with_name(jar.stem+'-inputs.json').write_text(json.dumps(dict(artifactSha256=sha,inputs=dict(compiler=[rec],classpath=[rec],target=8,javacVersion='fixture'))),encoding='utf8')
    (result/'pages').mkdir()
    html=b'changed' if mode=='reuse-page' else b'<html>fixture page</html>'
    jar.with_name(jar.stem+'-preview.html').write_bytes(html)
    (result/'pages/index.html').write_bytes(html)
"""

# Use the real candidate metadata writer, then inject synthetic corruption.
FIXTURE_METADATA = """
import os,subprocess
_real_write_candidate_materials=write_candidate_materials
def write_candidate_materials(root,directory,pages_base,read_git=None):
    result=_real_write_candidate_materials(root,directory,pages_base,read_git=read_git)
    mode=os.environ.get("PREPARE_FIXTURE_MODE","")
    stem='GTNH-ClientTweaks-'+result['version']
    full=directory/'pages/update/2.9/v1.json'
    if mode=="duplicate-json":
        full.write_text('{"track":"2.9",'+full.read_text('utf8')[1:],encoding="utf8")
    elif mode in ("wrong-stable","wrong-history"):
        manifest=json.loads(full.read_bytes())
        if mode=="wrong-stable":
            manifest["summary"]="changed stable root"
        else:
            node=manifest["prerelease"]
            node["history"]={"unreviewed":"bad history"}
        full.write_text(json.dumps(manifest),encoding="utf8")
    elif mode=="wrong-body":
        (directory/(stem+'-release.md')).write_bytes(b"bad")
    elif mode=="source-drift":
        notes=root/announcement_path(result["version"])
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
        self.note = self.root / r.announcement_path(version)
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
        (self.root / "tools/gradle_bootstrap.py").write_text(FIXTURE_GRADLE, encoding="utf8")
        metadata = self.root / "tools/release_notes.py"
        metadata.write_text(metadata.read_text("utf8") + FIXTURE_METADATA, encoding="utf8")
        (self.root / "tools/packs.py").write_text("def versions(): return ['2.9.0','2.9.3']\n", encoding="utf8")
        (self.root / "test").mkdir()
        (self.root / "test/preview.js").write_bytes(b"console.log('fixture preview pass');\n")
        (self.root / "releases/2.9/v0.4.1").mkdir(parents=True)
        (self.root / "releases/2.9/v0.4.0").mkdir(parents=True)
        (self.root / "releases/2.9/v0.4.1/beta1.md").write_bytes("### 新增\n- earlier beta\n".encode("utf8"))
        (self.root / "mcmod.info").write_bytes(b'[{"version":"2.9-0.4.1-beta1"}]')
        (self.root / "README.md").write_bytes(("Latest release: " + r.ORIGIN + "/releases/latest\n").encode("utf8"))
        (self.root / "releases/2.9/v0.4.0/stable.md").write_bytes("### 新增\n- earlier stable\n".encode("utf8"))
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
        self.note.parent.mkdir(parents=True, exist_ok=True)
        if self.preview:
            self.note.write_bytes("### 修复\n- actual fixture note\n".encode("utf8"))
        else:
            self.note.write_bytes("### 新增\n- actual fixture note\n".encode("utf8"))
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

    def test_stable_readme_without_fixed_version_is_bound(self):
        with self.fixture("2.9-0.4.1") as f:
            readme = (f.root / "README.md").read_bytes() + b"Version follows the public release.\n"
            (f.root / "README.md").write_bytes(readme)
            f.git("add", "README.md")
            f.git("commit", "-m", "dynamic release entry")
            f.git("update-ref", "refs/remotes/origin/2.9", "HEAD")
            result = f.prepare()
            self.assertEqual(result.returncode, 0, result.stdout)
            self.assertEqual((f.target / "README.md").read_bytes(), readme)
            metadata = json.loads((f.target / "metadata.json").read_bytes())
            self.assertEqual(metadata["files"]["README.md"]["sha256"], r.digest(readme))

    def test_stable_requires_exact_version_file_not_legacy_changelog(self):
        with self.fixture("2.9-0.4.1") as f:
            f.note.unlink()
            (f.root / "CHANGELOG.md").write_text("## 2.9-0.4.1 — 2026-01-02\n### 新增\n- legacy note\n", encoding="utf8")
            f.git("add", ".")
            f.git("commit", "-m", "old aggregate without required note")
            f.git("update-ref", "refs/remotes/origin/2.9", f.git("rev-parse", "HEAD").decode().strip())
            self.assert_rejected(f, f.prepare())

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
                self.assertEqual(m["cachedPagesCommit"], f.pages)
                self.assertEqual(m["sourceCommit"], f.head)
                # A local metadata file does not grant publication authority.
                # Assert the actual publish boundary, not unused descriptive flags.
                with patch.object(r, "git") as remote_git:
                    with self.assertRaisesRegex(ValueError, "Publishing requires --approved"):
                        r.publish(version, p, None)
                    remote_git.assert_not_called()
                self.assertNotIn("verification", m)
                self.assertEqual(m["artifactContract"], "exact-v1")
                self.assertEqual(len(m["files"]), 7 if f.preview else 8)
                self.assertIn(r.announcement_path(version), m["files"])
                self.assertNotIn("CHANGELOG.md", m["files"])
                self.assertEqual("README.md" in m["files"], not f.preview)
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
                self.assertEqual(r.digest(candidate.read_bytes()), m["files"][candidate.name]["sha256"])
                again = f.prepare()
                self.assertNotEqual(again.returncode, 0)
                self.assertIn("already exists", again.stdout)
                self.assertEqual(p.read_bytes(), prior)

    def test_text_only_reprepare(self):
        with self.fixture("2.9-0.4.1") as f:
            first = f.prepare()
            self.assertEqual(first.returncode, 0, first.stdout)
            prior = f.target / "metadata.json"
            sha = r.digest(prior.read_bytes())
            args = ("--prepare", f.version, "--reuse", str(prior), "--reuse-sha256")
            f.note.write_bytes(f.note.read_bytes() + b"- revised text\n")
            f.git("commit", "-am", "edit notes")
            f.git("update-ref", "refs/remotes/origin/2.9", "HEAD")
            self.assertIn("metadata SHA differs", f.execute(*args, "0"*64).stdout)
            for mode in ("reuse-jar", "reuse-input", "reuse-page"):
                result = f.execute(*args, sha, mode=mode)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("run full preparation", result.stdout)
            result = f.execute(*args, sha, mode="reuse")
            self.assertEqual(result.returncode, 0, result.stdout)
            f.assert_read_only_git(self)
            head = f.git("rev-parse", "HEAD").decode().strip()
            target = f.target.with_name(f.target.name + "-" + head)
            current = json.loads((target / "metadata.json").read_bytes())
            self.assertEqual(current["sourceCommit"], head)
            self.assertEqual(current["reusedMetadataSha256"], sha)
            self.assertIn(b"revised text", (target / "pages/update/2.9/v1.json").read_bytes())
            self.assertEqual(r.digest(prior.read_bytes()), sha)
            (f.root / "product.java").write_bytes(b"changed")
            f.git("add", "product.java")
            f.git("commit", "-m", "edit product")
            f.git("update-ref", "refs/remotes/origin/2.9", "HEAD")
            result = f.execute(*args, sha, mode="reuse")
            self.assertIn("Reuse requires only", result.stdout)
            full = f.prepare()
            self.assertEqual(full.returncode, 0, full.stdout)

    def test_flat_candidates_and_actual_ref_conflicts(self):
        for version in ("2.9-0.4.1", "2.9-0.4.1-beta2", "2.9-0.4.2-preview1"):
            with self.subTest(version=version), self.fixture(version) as f:
                chosen = r.release_identity(version)
                conflict = chosen.tag + "/child"
                f.git("tag", conflict)
                self.assert_rejected(f, f.prepare(), "tag path conflict")
                self.assertFalse((f.root / "build/gradle/results").exists())
                f.git("tag", "-d", conflict)
                refs = f.refs()
                action = f.prepare()
                self.assertEqual(action.returncode, 0, action.stdout)
                f.assert_read_only_git(self)
                self.assertEqual(f.refs(), refs)
                metadata = f.target / "metadata.json"
                raw = metadata.read_bytes()
                with patch.multiple(r, ROOT=f.root, BUILD=f.root/"build"):
                    r.load_reviewed(metadata,r.digest(raw),version,"2.9",f.preview,f.head,f.tree)
                    metadata.write_bytes(json.dumps(dict(json.loads(raw), version="not-the-approved-version")).encode())
                    with self.assertRaisesRegex(ValueError, "commit/tree or version differs"):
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
            (f.root / "releases/2.9/v0.4.1/beta11.md").write_text("unpublished draft", encoding="utf8")
            # Put the draft before, not in, the independent release commit.
            f.git("reset", "--soft", "HEAD~1")
            f.git("restore", "--staged", str(f.note.relative_to(f.root)), "mcmod.info")
            f.git("add", "releases/2.9/v0.4.1/beta11.md")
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
            path.write_bytes(json.dumps(dict(f.baseline, prerelease=item("2.9-00.04.002-preview10"))).encode())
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

    def test_pre_is_not_a_supported_release(self):
        with self.fixture() as f:
            invalid = "2.9-0.4.2-pre1"
            (f.root / "mcmod.info").write_bytes(json.dumps([dict(version=invalid)]).encode())
            f.git("add", "mcmod.info")
            f.git("commit", "-m", "unsupported pre version")
            f.git("update-ref", "refs/remotes/origin/2.9", "HEAD")
            self.assert_rejected(f, f.execute("--prepare", invalid, "--pack-dir", "fixture"), "Expected a non-dev")
            self.assertFalse((f.root / "build/gradle/results").exists())

    def test_preparation_uses_complete_merged_mainline(self):
        with self.fixture() as f:
            (f.root / "feature.txt").write_bytes(b"already merged feature")
            f.git("add", "feature.txt")
            f.git("commit", "-m", "additional mainline commit")
            head = f.git("rev-parse", "HEAD").decode().strip()
            f.git("update-ref", "refs/remotes/origin/2.9", head)
            refs = f.refs()
            result = f.execute("--prepare", f.version, "--pack-dir", "build/fixture-packs")
            self.assertEqual(result.returncode, 0, result.stdout)
            self.assertEqual(f.refs(), refs)
            f.assert_read_only_git(self)
            m = json.loads((f.target / "metadata.json").read_bytes())
            self.assertEqual(m["sourceCommit"], head)
            self.assertEqual(m["sourceTree"], f.git("rev-parse", "HEAD^{tree}").decode().strip())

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
            tag = r.release_identity(f.version).tag
            f.git("tag", tag)
            self.assert_rejected(f, f.prepare(), "Release tag already exists")
            f.git("tag", "-d", tag)
            f.git("tag", "v" + f.version)
            self.assert_rejected(f, f.prepare(), "Release tag path conflict")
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
                         "wrong-stable", "wrong-body", "wrong-history", "source-drift", "cache-drift"):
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
        with tempfile.TemporaryDirectory(prefix="ct-prepare-retain-") as temp:
            target = Path(temp) / "candidate"
            copies = {"example/file.txt": b"fixture"}
            def changed():
                raise ValueError("source changed before final snapshot review")
            with self.assertRaisesRegex(ValueError, "source changed"):
                r.write_prepared(target, copies, b"metadata", changed)
            self.assertEqual((target / "example/file.txt").read_bytes(), b"fixture")
            self.assertFalse((target / "metadata.json").exists())
            with self.assertRaises(FileExistsError):
                r.write_prepared(target, copies, b"other", lambda: None)
            self.assertEqual((target / "example/file.txt").read_bytes(), b"fixture")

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
