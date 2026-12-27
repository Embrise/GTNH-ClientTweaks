import io
import fnmatch
import json
import os
import warnings
from contextlib import contextmanager
from types import SimpleNamespace
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile

import release as r


class ReleaseTest(unittest.TestCase):
    def test_reject_dev(self):
        with self.assertRaises(ValueError):
            r.publish("2.9-0.2.1-beta5-dev1")

    def test_stable(self):
        version = "2.9-0.2.1"
        item = self.item(version, b"test")
        self.assertEqual(item, r.verify_files(version, {}, item, b"test", False))
        with self.assertRaises(ValueError):
            r.verify_files(version, {}, dict(item, prerelease={}), b"test", False)

    def item(self, version, raw, layered=False):
        identity = r.release_identity(version, layered=layered)
        return dict(track="2.9", schemaVersion=1, version=version, fileName=identity.file_name,
                    size=len(raw), sha256=r.digest(raw), releaseUrl=identity.release_url,
                    downloadUrl=identity.download_url, summary="ok")

    def make_jar(self, mcmod, payload=b"fixture payload", date=(2024, 1, 1, 0, 0, 0), name="fixture.class"):
        stream = io.BytesIO()
        with zipfile.ZipFile(stream, "w") as z:
            z.writestr(zipfile.ZipInfo("mcmod.info", date), mcmod)
            z.writestr(zipfile.ZipInfo(name, date), payload)
        return stream.getvalue()

    @contextmanager
    def publication(self, version="2.9-0.2.1-beta5", *, layered=False, stable_layered=False):
        # Full publish entry with only synthetic files and mocked network/Git writes.
        preview = any("-" + stage in version for stage in ("pre", "beta", "rc"))
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            build = root / "build"
            path = build / "pages/update/2.9/v1.json"
            path.parent.mkdir(parents=True)
            (root / "releases").mkdir()
            note = "releases/" + version + ".md" if preview else "CHANGELOG.md"
            (root / "CHANGELOG.md").write_bytes(b"")
            (root / note).write_bytes(b"ok" if preview else
                                     ("## " + version + " — 2025-01-01\n### 更新内容\nok\n").encode())
            (root / "README.md").write_bytes(("当前正式版 **" + version + "**").encode())
            mcmod = json.dumps([dict(modid="gtnhclienttweaks", version=version)]).encode()
            (root / "mcmod.info").write_bytes(mcmod)
            jar = build / ("GTNH-ClientTweaks-" + version + ".jar")
            body = jar.with_name(jar.stem + "-release.md")
            body.write_bytes(r.release_notes((root / note).read_text(encoding="utf8"),
                                             None if preview else version)[1].encode())
            inputs = jar.with_name(jar.stem + "-inputs.json")
            index = build / "pages/index.html"
            index.write_bytes(b"preview")
            before = self.item("2.9-0.2.0", b"old synthetic artifact", stable_layered)
            before.pop("summary")  # Legacy root with no display notes: preserve old resume fixture.
            identity = r.release_identity(version, layered=layered)
            tag = identity.tag
            f = SimpleNamespace(root=root, build=build, path=path, jar=jar, body=body, index=index,
                                note=root / note, version=version, tag=tag, mcmod=mcmod, before=before,
                                head="a"*40, tree="b"*40, tags=[], events=[], calls=[],
                                status=b"", urls=[r.ORIGIN], push_urls=[r.ORIGIN], config={},
                                approved_head="a"*40, tag_object=None, after_tag=None, identity=identity,
                                local_extra_tags=set(), remote_extra_tags={})
            f.release_files = {name: (root / name).read_bytes() for name in (
                {"mcmod.info", note} if preview else {"mcmod.info", "CHANGELOG.md", "README.md"})}
            f.release_parents = [f.head, "d"*40]
            f.source_base = "d"*40
            f.pages_base = "e"*40
            f.remote_source, f.remote_pages, f.remote_tag = f.source_base, f.pages_base, None
            f.cached_source, f.cached_pages = f.remote_source, f.remote_pages
            f.source_commits = {f.source_base, f.approved_head, "c"*40}
            f.page_commits = {f.pages_base: (dict(before), b"published old preview")}
            f.page_parents = {f.pages_base: None}

            def rebuild(payload=b"fixture payload", date=(2024, 1, 1, 0, 0, 0), **changes):
                f.raw = self.make_jar(mcmod, payload, date)
                record = dict(name="fixture.bin", size=1, sha256="1"*64)
                inputs.write_bytes(json.dumps(dict(artifactSha256=r.digest(f.raw), inputs=dict(
                    compiler=[record], classpath=[record], target=8, javacVersion="fixture"))).encode())
                jar.write_bytes(f.raw)
                f.item = dict(self.item(version, f.raw, layered), history={}, **changes)
                f.manifest = dict(before, prerelease=f.item) if preview else f.item
                path.write_bytes(json.dumps(f.manifest).encode())
                return build

            rebuild()
            f.rebuild = rebuild
            prepared = root / "prepared"
            prepared.mkdir()
            names = {"mcmod.info", note} | (set() if preview else {"README.md"})
            records = {}
            for file in [*(root / name for name in names), jar, body, path, index, inputs]:
                relative = file.relative_to(root if file.parent == root or root / "releases" in file.parents else build)
                data = file.read_bytes()
                target = prepared / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
                records[relative.as_posix()] = dict(size=len(data), sha256=r.digest(data))
            f.approval = prepared / "metadata.json"
            f.approval.write_bytes(json.dumps(dict(sourceCommit=f.head, sourceTree=f.tree,
                version=version, releaseTag=tag, artifactContract="exact-v1", artifactBytes=len(f.raw), artifactSha256=r.digest(f.raw),
                cachedSourceCommit=f.source_base, cachedPagesCommit=f.pages_base, files=records)).encode())
            f.approval_sha = r.digest(f.approval.read_bytes())

            def git(cmd, *args, data=None, env=None):
                f.calls.append((cmd, *args))
                if cmd == "fetch":
                    f.cached_source, f.cached_pages = f.remote_source, f.remote_pages
                    return b""
                if cmd == "ls-remote":
                    refs = {"refs/heads/2.9": f.remote_source, "refs/heads/gh-pages": f.remote_pages,
                            "refs/tags/" + tag: f.remote_tag, **f.remote_extra_tags}
                    patterns = ("refs/heads/2.9", "refs/heads/gh-pages",
                                *("refs/tags/" + p for p in identity.tag_patterns()))
                    self.assertEqual(args, ("--refs", "origin", *patterns))
                    return "".join(f"{commit}\t{ref}\n" for ref, commit in refs.items()
                                   if commit and any(fnmatch.fnmatchcase(ref, p) for p in patterns)).encode()
                if cmd == "log":
                    commit = args[3]
                    history = []
                    while commit:
                        history.append(commit)
                        commit = f.page_parents.get(commit)
                    return "\n".join(history).encode()
                if cmd == "cat-file":
                    self.assertEqual(args, ("--batch",))
                    blobs = []
                    for spec in data.decode("ascii").splitlines():
                        commit, path = spec.split(":", 1)
                        self.assertEqual(path, "update/2.9/v1.json")
                        raw = json.dumps(f.page_commits[commit][0]).encode()
                        blobs.append(b"a"*40 + b" blob " + str(len(raw)).encode() + b"\n" + raw + b"\n")
                    return b"".join(blobs)
                if cmd == "rev-list":
                    self.assertEqual(args, ("--parents", "-n", "1", f.head))
                    return " ".join(f.release_parents).encode()
                if cmd == "diff-tree":
                    if "-z" in args:
                        self.assertEqual(args, ("--no-commit-id", "--name-only", "-r", "--no-renames", "-z",
                                                f.release_parents[1], f.head))
                        return ("\0".join(f.release_files) + "\0").encode()
                    self.assertEqual(args, ("--no-commit-id", "--name-only", "-r", f.head))
                    return "\n".join(f.release_files).encode()
                if cmd == "ls-tree":
                    self.assertEqual(args[:4], ("-z", f.head, "--", args[3]))
                    return ("100644 blob " + "0"*40 + "\t" + args[3] + "\0").encode()
                if cmd == "show":
                    parent, file = args[0].split(":", 1)
                    if parent == f.approved_head:
                        return f.release_files[file]
                    stored = f.page_commits[parent]
                    return stored[1] if file == "index.html" else json.dumps(stored[0]).encode()
                if cmd == "tag":
                    if args[0] == "--list":
                        self.assertEqual(args[1:], identity.tag_patterns())
                        return "\n".join(t for t in [*f.tags, *f.local_extra_tags]
                                         if any(fnmatch.fnmatchcase(t, p) for p in args[1:])).encode()
                    self.assertEqual(args, (tag, f.approved_head))
                    f.tags.append(args[0])
                    f.tag_object = args[1]
                    if f.after_tag:
                        f.after_tag()
                if cmd == "push":
                    if "--atomic" in args:
                        f.events.append("source")
                        self.assertEqual(args, ("--no-follow-tags", "--no-mirror", "--atomic", "origin",
                            f"{f.approved_head}:refs/heads/2.9", f"{f.tag_object}:refs/tags/{tag}"))
                        f.remote_source = f.approved_head
                    else:
                        f.events.append("tag")
                        self.assertEqual(args, ("--no-follow-tags", "--no-mirror", "origin",
                                                f"{f.tag_object}:refs/tags/{tag}"))
                    f.remote_tag = f.tag_object
                if cmd == "config":
                    return f.config.get(args[-1], b"false")
                if cmd == "remote":
                    return "\n".join(f.push_urls if "--push" in args else f.urls).encode()
                if cmd == "rev-parse":
                    if args == ("--is-shallow-repository",):
                        return b"false"
                    if args[:2] == ("--verify", "--end-of-options"):
                        candidate = args[2].removesuffix("^{commit}")
                        return candidate.encode() if candidate in f.source_commits or candidate in f.page_commits else b""
                    if args[0] == "HEAD^{tree}":
                        return f.tree.encode()
                    if args[0] == "origin/gh-pages":
                        return f.cached_pages.encode()
                    if args[0] == "origin/2.9":
                        return f.cached_source.encode()
                    if args[0] == "refs/tags/" + tag:
                        return f.tag_object.encode()
                    if args[0] in ("refs/tags/" + tag + "^{commit}", str(f.tag_object) + "^{commit}"):
                        return f.approved_head.encode()
                    return f.head.encode()
                if cmd == "status":
                    return f.status
                return {"branch": b"2.9"}.get(cmd, b"")

            def read(url, limit):
                if url == f.item["downloadUrl"]:
                    f.events.append("download")
                    return f.raw
                return json.dumps(f.page_commits[f.remote_pages][0]).encode()

            def upload_pages(parent, files):
                self.assertEqual(parent, f.remote_pages)
                f.events.append("pages")
                f.remote_pages = "f"*40
                f.page_parents[f.remote_pages] = parent
                f.page_commits[f.remote_pages] = (json.loads(files["update/2.9/v1.json"]), files["index.html"])

            f.request = Mock(return_value={"tag_name": r.identity_from_item(before).tag if preview else tag})
            with patch.multiple(r, ROOT=root, BUILD=build, git=git, github=Mock(return_value=f.request),
                                check_build=Mock(), download=Mock(side_effect=read),
                                push_pages=Mock(side_effect=upload_pages)), \
                    patch.object(r.time, "sleep"), patch("builtins.print"):
                yield f

    def assert_not_exposed(self, f):
        self.assertEqual(f.tags, [])
        self.assertEqual(f.events, [])
        self.assertFalse(r.github.called)
        self.assertFalse((f.build / (f.jar.stem + "-verified.json")).exists())

    def test_retry_after_failed_upload(self):
        with self.publication() as f:
            draft = dict(id=1, draft=True, prerelease=True, body="ok", tag_name=f.tag, assets=[])
            asset = dict(name=f.jar.name, size=len(f.raw), digest="sha256:" + r.digest(f.raw), state="uploaded",
                         browser_download_url=f.item["downloadUrl"])
            live = dict(draft, draft=False, html_url=f.item["releaseUrl"], assets=[asset])
            f.request.side_effect = [[], draft, TimeoutError(), [draft], asset, live,
                                     {"tag_name": "v" + f.before["version"]}]
            with self.assertRaises(TimeoutError):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["source"])
            # Even a valid marker is not authority to resume without the reviewed snapshot.
            with self.assertRaisesRegex(ValueError, "Approved metadata SHA"):
                r.publish(f.version, f.approval, "0" * 64)
            self.assertEqual(f.events, ["source"])
            # A self-consistent but different reviewed package cannot bypass the gate on resume either.
            approved_jar = f.approval.parent / f.jar.name
            approved_manifest = f.approval.parent / "pages/update/2.9/v1.json"
            approved_inputs = f.approval.parent / (f.jar.stem + "-inputs.json")
            old = {p: p.read_bytes() for p in (f.approval, approved_jar, approved_manifest, approved_inputs)}
            other = self.make_jar(f.mcmod, payload=b"another approved payload")
            manifest = json.loads(old[approved_manifest])
            manifest["prerelease"].update(sha256=r.digest(other), size=len(other))
            approved_jar.write_bytes(other)
            approved_manifest.write_bytes(json.dumps(manifest).encode())
            metadata = json.loads(old[f.approval])
            metadata.update(artifactBytes=len(other), artifactSha256=r.digest(other))
            inputs_record = json.loads(old[approved_inputs])
            inputs_record["artifactSha256"] = r.digest(other)
            approved_inputs.write_bytes(json.dumps(inputs_record).encode())
            for file in (approved_jar, approved_manifest, approved_inputs):
                blob = file.read_bytes()
                metadata["files"][file.relative_to(f.approval.parent).as_posix()] = dict(
                    size=len(blob), sha256=r.digest(blob))
            f.approval.write_bytes(json.dumps(metadata).encode())
            with self.assertRaisesRegex(ValueError, "matching verified build"):
                r.publish(f.version, f.approval, r.digest(f.approval.read_bytes()))
            self.assertEqual(f.events, ["source"])
            for file, blob in old.items():
                file.write_bytes(blob)
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.tags, [f.tag])
            self.assertEqual(f.events, ["source", "source", "download", "pages"])
            r.check_build.assert_called_once()
            # Rebuilt scratch files are not the approved artifact on exact retries.
            f.jar.write_bytes(b"changed")
            approved_jar.write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "Approved file differs"):
                r.publish(f.version, f.approval, f.approval_sha)

    def test_explicit_layered_approval_and_actual_tag_asset_latest(self):
        with self.publication("2.9-0.2.1-preview2", layered=True) as f:
            with self.assertRaisesRegex(ValueError, "separate explicit authorization"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)
            original = f.approval.read_bytes()
            self.update_approval(f, releaseTag=f.identity.alternate_tag)
            with self.assertRaisesRegex(ValueError, "Invalid release metadata"):
                r.publish(f.version, f.approval, f.approval_sha, allow_layered_tag=True)
            self.assert_not_exposed(f)
            f.approval.write_bytes(original)
            f.approval_sha = r.digest(original)
            draft = dict(id=1, draft=True, prerelease=True, body="ok", tag_name=f.tag, assets=[])
            asset = dict(name=f.jar.name, size=len(f.raw), digest="sha256:" + r.digest(f.raw), state="uploaded",
                         browser_download_url=f.item["downloadUrl"])
            live = dict(draft, draft=False, html_url=f.item["releaseUrl"], assets=[asset])
            f.request.side_effect = [[], draft, asset, live, {"tag_name": r.identity_from_item(f.before).tag}]
            r.publish(f.version, f.approval, f.approval_sha, allow_layered_tag=True)
            self.assertEqual(f.events, ["source", "download", "pages"])
            self.assertEqual(f.tags, [f.tag])
            self.assertEqual(f.request.call_args_list[1].args[1]["tag_name"], f.identity.tag)
            self.assertIn("--layered-tag", r.check_build.call_args.args[0])
        with self.publication() as f:
            with self.assertRaisesRegex(ValueError, "separate explicit authorization"):
                r.publish(f.version, f.approval, f.approval_sha, allow_layered_tag=True)
            self.assert_not_exposed(f)

    def test_old_missing_tag_snapshot_is_readable_but_never_authorizes_first_push(self):
        with self.publication() as f:
            self.update_approval(f, releaseTag=None)
            r.load_reviewed(f.approval, f.approval_sha, f.version, "2.9", True, f.head, f.tree)
            with self.assertRaisesRegex(ValueError, "Missing approved release tag"):
                r.publish(f.version, f.approval, f.approval_sha)
            r.check_build.assert_not_called()
            self.assert_not_exposed(f)
        with self.publication(layered=True) as f:
            self.update_approval(f, cachedSourceCommit=None, cachedPagesCommit=None)
            with self.assertRaisesRegex(ValueError, "Legacy snapshots cannot establish a layered"):
                r.publish(f.version, f.approval, f.approval_sha, allow_layered_tag=True)
            self.assert_not_exposed(f)

    def test_resume_legacy_baseline_snapshot_with_original_history(self):
        # The intermediate approval schema saved exact cached source/Pages refs,
        # but still built history from source notes (before releaseTag was stored).
        # Simulate precisely that immutable approved batch, not a new publish.
        def original_snapshot(f, *, tag_bound=False, bad_history=False):
            f.before["summary"] = "already published earlier stable"
            f.page_commits[f.pages_base] = (dict(f.before), f.page_commits[f.pages_base][1])
            (f.root / "releases/2.9-0.2.1-beta1.md").write_text("earlier preview", encoding="utf8")
            history = r.legacy_release_history(f.root, f.version)
            self.assertNotEqual(history, r.published_history(f.version, f.pages_base, r.local_git, r.unique_json)[1])
            f.item["history"] = {"2.9-0.2.1-beta1": "changed"} if bad_history else history
            f.manifest = dict(f.before, prerelease=f.item)
            raw = json.dumps(f.manifest).encode()
            f.path.write_bytes(raw)
            name = "pages/update/2.9/v1.json"
            (f.approval.parent / name).write_bytes(raw)
            metadata = json.loads(f.approval.read_bytes())
            metadata.pop("artifactContract", None)
            if not tag_bound:
                del metadata["releaseTag"]
            metadata["files"][name] = dict(size=len(raw), sha256=r.digest(raw))
            f.approval.write_bytes(json.dumps(metadata).encode())
            f.approval_sha = r.digest(f.approval.read_bytes())

        def record_verified(f, remote=True):
            marker = f.build / (f.jar.stem + "-verified.json")
            marker.write_bytes(json.dumps([f.pages_base, f.head,
                *[r.digest(p.read_bytes()) for p in (f.jar, f.body, f.path, f.index)]]).encode())
            f.tags.append(f.tag)
            f.tag_object = f.head
            if remote:
                f.remote_source, f.remote_tag = f.head, f.tag_object
            return marker

        with self.publication() as f:
            original_snapshot(f)
            r.load_reviewed(f.approval, f.approval_sha, f.version, "2.9", True, f.head, f.tree)
            with self.assertRaisesRegex(ValueError, "Missing approved release tag"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)
            r.check_build.assert_not_called()

        for kind in ("matching", "unrelated", "withdrawn", "only-local-tag", "missing-marker", "remote-source", "bad-tag"):
            with self.subTest(kind=kind), self.publication() as f, patch.object(r, "publish_jar") as asset:
                original_snapshot(f)
                marker = record_verified(f, remote=kind != "only-local-tag")
                if kind == "unrelated":
                    self.advance_pages(f)
                elif kind == "withdrawn":
                    self.advance_pages(f, dict(f.before, prerelease=self.item("2.9-0.2.1-beta2", b"previous preview")))
                    self.advance_pages(f, f.before)
                elif kind == "missing-marker":
                    marker.unlink()
                elif kind == "remote-source":
                    f.remote_source = f.source_base
                elif kind == "bad-tag":
                    f.remote_tag = "9"*40
                if kind in ("matching", "unrelated"):
                    r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, ["source", "pages"])
                    self.assertEqual(f.page_commits[f.remote_pages][0], f.manifest)
                    r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, ["source", "pages", "source"])
                    self.assertEqual(asset.call_count, 2)
                else:
                    with self.assertRaisesRegex(ValueError, "approved release tag|conflicts|verified build|published history"):
                        r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, [])
                    r.github.assert_not_called()
                    asset.assert_not_called()
                r.check_build.assert_not_called()

        for options in ({"tag_bound": True}, {"bad_history": True}):
            with self.subTest(options=options), self.publication() as f:
                original_snapshot(f, **options)
                with self.assertRaisesRegex(ValueError, "Approved history differs"):
                    r.load_reviewed(f.approval, f.approval_sha, f.version, "2.9", True, f.head, f.tree)

    def test_flat_preview_keeps_layered_stable_root_and_latest(self):
        with self.publication("2.9-0.2.1-preview2", stable_layered=True) as f, patch.object(r, "publish_jar"):
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["source", "pages"])
            self.assertEqual(f.request.call_args.args, ("/latest",))
            self.assertEqual(r.identity_from_item(f.before).tag, "2.9/v0.2.0/stable")
            self.assertEqual({k:v for k,v in f.manifest.items() if k != "prerelease"}, f.before)
            self.assertNotIn("--layered-tag", r.check_build.call_args.args[0])

    def test_alternate_parent_child_conflict_and_race(self):
        for place in ("local", "remote", "remote-during-build", "local-during-build"):
            with self.subTest(place=place), self.publication(layered=True) as f:
                tags = (f.identity.alternate_tag, f.tag.rsplit("/", 1)[0], f.tag + "/child")
                for tag in tags:
                    f.local_extra_tags.clear()
                    f.remote_extra_tags.clear()
                    def conflict(*_):
                        if place.startswith("local"):
                            f.local_extra_tags.add(tag)
                        else:
                            f.remote_extra_tags["refs/tags/" + tag] = "2"*40
                    if place.endswith("during-build"):
                        r.check_build.side_effect = conflict
                    else:
                        conflict()
                    with self.assertRaisesRegex(ValueError, "tag path conflict"):
                        r.publish(f.version, f.approval, f.approval_sha, allow_layered_tag=True)
                    self.assert_not_exposed(f)
        with self.publication() as f:
            f.remote_extra_tags["refs/tags/" + f.identity.alternate_tag] = "2"*40
            with self.assertRaisesRegex(ValueError, "tag path conflict"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_reviewed_zip_metadata_only_change(self):
        for version in ("2.9-0.2.1-beta5", "2.9-0.2.1-rc1", "2.9-0.2.1-preview2", "2.9-0.2.1"):
            with self.subTest(version=version), self.publication(version) as f, patch.object(r, "publish_jar") as expose:
                original = f.raw
                prior = r.digest(original)
                r.check_build.side_effect = lambda *_, **kw: f.rebuild(date=(2025, 1, 1, 0, 0, 0))
                r.publish(f.version, f.approval, f.approval_sha.upper())
                self.assertNotEqual(prior, r.digest(f.raw))
                self.assertEqual(f.tags, [f.tag])
                self.assertEqual(f.events, ["source", "pages"])
                self.assertEqual(expose.call_args.args[3], original)
                self.assertEqual(r.push_pages.call_args.args[1]["update/2.9/v1.json"],
                    (f.approval.parent / "pages/update/2.9/v1.json").read_bytes())

    def legacy_marker(self, f):
        # Represent a genuine pre-contract already-pushed batch, rather than
        # attempting to convert or edit a new exact approval on retry.
        marker = f.build / (f.jar.stem + "-verified.json")
        marker.write_bytes(json.dumps([f.pages_base, f.head,
            *[r.digest(p.read_bytes()) for p in (f.jar, f.body, f.path, f.index)]]).encode())
        self.update_approval(f, artifactContract=None, cachedSourceCommit=None, cachedPagesCommit=None, releaseTag=None)

    def update_approval(self, f, **changes):
        metadata = json.loads(f.approval.read_bytes())
        for key, value in changes.items():
            if value is None:
                metadata.pop(key, None)
            else:
                metadata[key] = value
        f.approval.write_bytes(json.dumps(metadata).encode())
        f.approval_sha = r.digest(f.approval.read_bytes())

    def advance_pages(self, f, manifest=None, index=None):
        parent = f.remote_pages
        old_manifest, old_index = f.page_commits[parent]
        f.remote_pages = f"{len(f.page_commits):040x}"
        f.page_parents[f.remote_pages] = parent
        f.page_commits[f.remote_pages] = (dict(old_manifest if manifest is None else manifest),
                                         old_index if index is None else index)

    def test_approved_source_and_pages_baseline_stops_before_tag(self):
        for change in ("source", "new-preview", "same-track", "index", "json-type"):
            with self.subTest(change=change), self.publication("2.9-0.2.1") as f:
                if change == "source":
                    # Still an ancestor of the source under review, but not the approved ancestor.
                    f.remote_source = "c"*40
                elif change == "new-preview":
                    self.advance_pages(f, dict(f.before, prerelease=self.item("2.9-0.2.1-beta1", b"new")))
                elif change == "same-track":
                    self.advance_pages(f, dict(f.before, summary="changed"))
                elif change == "index":
                    self.advance_pages(f, index=b"changed shared preview")
                else:
                    f.page_commits[f.pages_base][0]["extra"] = 1
                    self.advance_pages(f, dict(f.before, extra=True))
                with self.assertRaisesRegex(ValueError, "Approved (source|Pages) baseline changed"):
                    r.publish(f.version, f.approval, f.approval_sha)
                r.check_build.assert_not_called()
                self.assert_not_exposed(f)

    def test_public_preview_then_withdrawal_still_requires_new_history_review(self):
        with self.publication() as f:
            added = self.item("2.9-0.2.1-beta2", b"published")
            self.advance_pages(f, dict(f.before, prerelease=added))
            self.advance_pages(f, f.before)
            # Current v1 and shared index are byte-equivalent to the originally
            # approved public baseline, but this same-cycle preview is now history.
            self.assertEqual(f.page_commits[f.remote_pages], f.page_commits[f.pages_base])
            with self.assertRaisesRegex(ValueError, "Approved published history changed"):
                r.publish(f.version, f.approval, f.approval_sha)
            r.check_build.assert_not_called()
            self.assert_not_exposed(f)

    def test_withdrawn_higher_preview_stops_earlier_candidate(self):
        with self.publication("2.9-0.2.1-preview2") as f:
            added = self.item("2.9-0.2.1-pre10", b"published later preview")
            self.advance_pages(f, dict(f.before, prerelease=added))
            self.advance_pages(f, f.before)
            self.assertEqual(f.page_commits[f.remote_pages], f.page_commits[f.pages_base])
            with self.assertRaisesRegex(ValueError, "advance beyond previously published"):
                r.publish(f.version, f.approval, f.approval_sha)
            r.check_build.assert_not_called()
            self.assert_not_exposed(f)

    def test_unrelated_pages_commit_can_advance_before_first_publish(self):
        with self.publication("2.9-0.2.1") as f, patch.object(r, "publish_jar"):
            self.advance_pages(f)  # Only unrelated paths changed; both overwritten files are identical.
            parent = f.remote_pages
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["source", "pages"])
            self.assertEqual(r.push_pages.call_args.args[0], parent)

    def test_exact_input_binding_and_preview_alias_rejection(self):
        with self.publication() as f:
            inputs = f.jar.with_name(f.jar.stem + "-inputs.json")
            def changed(*_):
                record = json.loads(inputs.read_bytes())
                record["inputs"]["javacVersion"] = "different compiler"
                inputs.write_bytes(json.dumps(record).encode())
            r.check_build.side_effect = changed
            with self.assertRaisesRegex(ValueError, "production inputs differ"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)
        with self.publication("2.9-0.2.1-preview2") as f:
            f.remote_extra_tags["refs/tags/v2.9-0.2.1-pre2"] = "9"*40
            with self.assertRaisesRegex(ValueError, "tag path conflict"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)
        with self.publication() as f:
            self.update_approval(f, artifactContract=None)
            with self.assertRaisesRegex(ValueError, "Legacy approval may only resume"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_exact_publication_rechecks_release_only_commit(self):
        for change in ("merge", "extra", "missing", "committed-bytes"):
            with self.subTest(change=change), self.publication() as f:
                if change == "merge":
                    f.release_parents.append("c"*40)
                elif change == "extra":
                    f.release_files["unexpected.py"] = b"unreviewed"
                elif change == "missing":
                    del f.release_files["mcmod.info"]
                else:
                    f.release_files["mcmod.info"] += b" "
                with self.assertRaisesRegex(ValueError, "release preparation commit|Release preparation commit|committed bytes"):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assertFalse(any(call[0] in ("fetch", "ls-remote", "push") for call in f.calls))
                self.assert_not_exposed(f)
                r.check_build.assert_not_called()

    def merged_approval(self, f, merge=True):
        if merge:
            f.release_parents.append("c"*40)
        f.remote_source = f.cached_source = f.head
        self.update_approval(f, publicationMode="merged-mainline",
                             releasePreparationBase=f.release_parents[1], cachedSourceCommit=f.head)

    def test_merged_mainline_only_pushes_tag_and_resumes(self):
        for merge in (False, True):
            with self.subTest(merge=merge), self.publication() as f, patch.object(r, "publish_jar") as asset:
                self.merged_approval(f, merge)
                original = f.raw
                r.check_build.side_effect = lambda *_, **kw: f.rebuild(date=(2025, 1, 1, 0, 0, 0))
                asset.side_effect = TimeoutError
                with self.assertRaises(TimeoutError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["tag"])
                asset.side_effect = None
                r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["tag", "tag", "pages"])
                r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["tag", "tag", "pages", "tag"])
                r.check_build.assert_called_once()
                r.push_pages.assert_called_once()
                self.assertTrue(all(call.args[3] == original for call in asset.call_args_list))
                self.assertEqual(f.remote_source, f.head)

    def test_merged_mainline_invalid_guard_or_drift(self):
        for change in ("extra", "wrong-base", "wrong-cache", "remote-advance", "octopus"):
            with self.subTest(change=change), self.publication() as f:
                self.merged_approval(f)
                if change == "extra":
                    f.release_files["feature.java"] = b"feature"
                elif change == "wrong-base":
                    self.update_approval(f, releasePreparationBase="c"*40)
                elif change == "wrong-cache":
                    self.update_approval(f, cachedSourceCommit=f.source_base)
                elif change == "remote-advance":
                    f.remote_source = f.cached_source = "c"*40
                else:
                    f.release_parents.append("d"*40)
                with self.assertRaises(ValueError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)
                r.check_build.assert_not_called()

    def test_merged_mainline_approval_bytes_never_replaced(self):
        with self.publication() as f:
            self.merged_approval(f)
            p = f.approval.parent / f.jar.name
            p.write_bytes(self.make_jar(f.mcmod, date=(2025, 1, 1, 0, 0, 0)))
            with self.assertRaisesRegex(ValueError, "Approved file differs"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_remote_ref_changes_during_build_stop_before_tag(self):
        for change in ("source", "pages", "tag"):
            with self.subTest(change=change), self.publication() as f:
                def rebuild(*_):
                    if change == "source":
                        f.remote_source = "c"*40
                    elif change == "pages":
                        self.advance_pages(f)
                    else:
                        f.remote_tag = f.approved_head
                r.check_build.side_effect = rebuild
                with self.assertRaisesRegex(ValueError, "Remote publication refs changed during validation"):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)

    def test_remote_change_after_local_tag_stops_before_publication(self):
        with self.publication() as f:
            f.after_tag = lambda: setattr(f, "remote_source", "c"*40)
            with self.assertRaisesRegex(ValueError, "Remote publication refs changed before push"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.tags, [f.tag])
            self.assertIsNone(f.remote_tag)
            self.assertEqual(f.events, [])
            r.push_pages.assert_not_called()

    def test_missing_or_wrong_baseline_cannot_start_publication(self):
        for change in ("legacy", "partial", "malformed", "missing-object", "wrong-source", "wrong-pages"):
            with self.subTest(change=change), self.publication() as f:
                if change == "legacy":
                    self.update_approval(f, cachedSourceCommit=None, cachedPagesCommit=None, releaseTag=None)
                    # The actual old snapshot schema remains a valid read-only reviewed snapshot.
                    content = r.load_reviewed(f.approval, f.approval_sha, f.version, "2.9", True,
                                              f.approved_head, f.tree)
                    self.assertEqual(len(content), 4)
                elif change == "partial":
                    self.update_approval(f, cachedPagesCommit=None)
                elif change == "malformed":
                    self.update_approval(f, cachedSourceCommit="HEAD")
                elif change == "missing-object":
                    self.update_approval(f, cachedPagesCommit="9"*40)
                elif change == "wrong-source":
                    self.update_approval(f, cachedSourceCommit="c"*40)
                else:
                    f.page_commits["2"*40] = (dict(f.before, summary="wrong"), b"different")
                    self.update_approval(f, cachedPagesCommit="2"*40)
                with self.assertRaisesRegex(ValueError, "baseline|Baseline"):
                    r.publish(f.version, f.approval, f.approval_sha)
                r.check_build.assert_not_called()
                self.assert_not_exposed(f)

    def test_untagged_verified_marker_is_never_overwritten(self):
        for matching in (False, True):
            with self.subTest(matching=matching), self.publication() as f, patch.object(r, "publish_jar"):
                marker = f.build / (f.jar.stem + "-verified.json")
                raw = json.dumps(dict(contract="exact-v1", approval=f.approval_sha,
                    parent=f.pages_base, verified=[f.head, *[r.digest(p.read_bytes())
                        for p in (f.jar, f.body, f.path, f.index)]])).encode() if matching else b"foreign marker"
                marker.write_bytes(raw)
                if matching:
                    r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.tags, [f.tag])
                else:
                    with self.assertRaisesRegex(ValueError, "Existing verified marker differs"):
                        r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.tags, [])
                    self.assertEqual(f.events, [])
                    r.github.assert_not_called()
                self.assertEqual(marker.read_bytes(), raw)

    def test_local_tag_is_not_proof_of_prior_publication(self):
        for legacy in (False, True):
            with self.subTest(legacy=legacy), self.publication() as f, patch.object(r, "publish_jar"):
                with patch.object(r, "push_refs", side_effect=TimeoutError):
                    with self.assertRaises(TimeoutError):
                        r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.tags, [f.tag])
                self.assertIsNone(f.remote_tag)
                self.assertEqual(f.remote_source, f.source_base)
                self.assertEqual(f.events, [])
                if legacy:
                    self.legacy_marker(f)
                    with self.assertRaisesRegex(ValueError, "Missing approved publication baseline"):
                        r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, [])
                else:
                    # Existing marker is reusable with the same approved source.
                    r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, ["source", "pages"])
                r.check_build.assert_called_once()

    def test_legacy_resume_requires_real_remote_source_and_tag(self):
        for change in ("matching", "unrelated", "changed-index", "missing-remote-tag", "different-source"):
            with self.subTest(change=change), self.publication() as f, patch.object(r, "publish_jar") as asset:
                asset.side_effect = TimeoutError
                with self.assertRaises(TimeoutError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["source"])
                self.legacy_marker(f)
                asset.side_effect = None
                if change == "unrelated":
                    self.advance_pages(f)
                elif change == "changed-index":
                    self.advance_pages(f, index=b"new preview after staging")
                elif change == "missing-remote-tag":
                    f.remote_tag = None
                elif change == "different-source":
                    f.remote_source = "c"*40
                if change in ("matching", "unrelated"):
                    r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, ["source", "source", "pages"])
                else:
                    with self.assertRaisesRegex(ValueError, "baseline|conflicts"):
                        r.publish(f.version, f.approval, f.approval_sha)
                    self.assertEqual(f.events, ["source"])
                r.check_build.assert_called_once()

    def test_resume_own_completed_pages_never_pushes_pages_twice(self):
        for version in ("2.9-0.2.1", "2.9-0.2.1-beta5"):
            with self.subTest(version=version), self.publication(version) as f, patch.object(r, "publish_jar"):
                r.publish(f.version, f.approval, f.approval_sha)
                r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["source", "pages", "source"])
                self.legacy_marker(f)
                r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["source", "pages", "source", "source"])
                self.assertEqual(f.tags, [f.tag])
                r.check_build.assert_called_once()
                r.push_pages.assert_called_once()
                self.advance_pages(f, index=b"changed after publication")
                with self.assertRaisesRegex(ValueError, "Approved Pages baseline changed"):
                    r.publish(f.version, f.approval, f.approval_sha)
                r.push_pages.assert_called_once()

    def test_remote_change_before_pages_leaves_verified_batch_for_retry(self):
        with self.publication() as f, patch.object(r, "publish_jar") as asset:
            asset.side_effect = lambda *_: self.advance_pages(f)
            with self.assertRaisesRegex(ValueError, "Remote publication refs changed before Pages"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["source"])
            r.push_pages.assert_not_called()
            asset.side_effect = None
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["source", "source", "pages"])
            r.check_build.assert_called_once()

    def test_changed_rebuilt_entry_before_tag(self):
        with self.publication() as f:
            r.check_build.side_effect = lambda *_: f.rebuild(payload=b"different")
            with self.assertRaisesRegex(ValueError, "differ from approved snapshot"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_changed_rebuilt_manifest_or_index_before_tag(self):
        for change in ("scope", "index", "body"):
            with self.subTest(change=change), self.publication() as f:
                def rebuild(*_):
                    if change == "scope":
                        f.rebuild(requiredMods={"fixture": {"min": "2"}})
                    elif change == "index":
                        f.index.write_bytes(b"changed")
                    else:
                        f.body.write_bytes(b"changed")
                r.check_build.side_effect = rebuild
                with self.assertRaises(ValueError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)

    def test_reviewed_source_and_snapshot_bound(self):
        for change in ("head", "tree", "dirty", "source", "approved-file", "metadata", "missing", "alias"):
            with self.subTest(change=change), self.publication() as f:
                path, sha = f.approval, f.approval_sha
                if change == "head":
                    f.head = "c"*40
                elif change == "tree":
                    f.tree = "c"*40
                elif change == "dirty":
                    f.status = b" M mcmod.info"
                elif change == "source":
                    f.note.write_bytes(b"new source")
                elif change == "approved-file":
                    (path.parent / f.jar.name).write_bytes(b"changed")
                elif change == "metadata":
                    path.write_bytes(path.read_bytes() + b" ")
                elif change == "missing":
                    path = None
                else:
                    alias = f.build / "metadata.json"
                    alias.write_bytes(path.read_bytes())
                    path = alias
                with self.assertRaises(ValueError):
                    r.publish(f.version, path, sha)
                r.check_build.assert_not_called()
                r.download.assert_not_called()
                self.assert_not_exposed(f)

    def test_reviewed_evidence_and_workspace_rechecked_after_build(self):
        for change in ("metadata", "approved-file", "source", "head"):
            with self.subTest(change=change), self.publication() as f:
                def rebuild(*_):
                    if change == "metadata":
                        f.approval.write_bytes(f.approval.read_bytes() + b" ")
                    elif change == "approved-file":
                        (f.approval.parent / f.jar.name).write_bytes(b"changed")
                    elif change == "source":
                        f.note.write_bytes(b"new source")
                    else:
                        f.head = "c"*40
                r.check_build.side_effect = rebuild
                with self.assertRaises(ValueError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)

    def test_unsafe_effective_push_setup_stops_before_tag(self):
        for change in ("follow", "mirror", "push-urls", "fetch-urls", "during-build"):
            with self.subTest(change=change), self.publication() as f:
                if change == "follow":
                    f.config["push.followTags"] = b"true"
                elif change == "mirror":
                    f.config["remote.origin.mirror"] = b"true"
                elif change == "push-urls":
                    f.push_urls.append("https://unexpected.example.com/")
                elif change == "fetch-urls":
                    f.urls.append("https://unexpected.example.com/")
                else:
                    r.check_build.side_effect = lambda *_: f.config.update({"remote.origin.mirror": b"true"})
                with self.assertRaisesRegex(ValueError, "Unsafe effective|Unexpected origin"):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)

    def test_tag_anchors_approved_commit_even_if_head_moves(self):
        with self.publication() as f:
            f.after_tag = lambda: setattr(f, "head", "c"*40)
            with self.assertRaisesRegex(ValueError, "Source changed before push"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.tags, [f.tag])
            self.assertEqual(f.tag_object, f.approved_head)
            self.assertEqual(f.events, [])
            r.github.assert_not_called()

    def test_duplicate_json_field_stops_before_tag(self):
        for change in ("metadata", "approved manifest", "rebuilt manifest"):
            with self.subTest(change=change), self.publication() as f:
                def duplicate(path, field, value):
                    raw = path.read_bytes()
                    path.write_bytes(b"{" + json.dumps(field).encode() + b":" + json.dumps(value).encode()
                                     + b"," + raw[1:])
                sha = f.approval_sha
                if change == "metadata":
                    duplicate(f.approval, "version", f.version)
                    sha = r.digest(f.approval.read_bytes())
                elif change == "approved manifest":
                    manifest_path = f.approval.parent / "pages/update/2.9/v1.json"
                    duplicate(manifest_path, "track", "2.9")
                    raw = manifest_path.read_bytes()
                    metadata = json.loads(f.approval.read_bytes())
                    metadata["files"]["pages/update/2.9/v1.json"] = dict(size=len(raw), sha256=r.digest(raw))
                    f.approval.write_bytes(json.dumps(metadata).encode())
                    sha = r.digest(f.approval.read_bytes())
                else:
                    r.check_build.side_effect = lambda *_: duplicate(f.path, "track", "2.9")
                with self.assertRaisesRegex(ValueError, "Duplicate JSON field"):
                    r.publish(f.version, f.approval, sha)
                self.assert_not_exposed(f)

    def test_manifest_scalar_type_drift_stops_before_tag(self):
        for field, value in (("schemaVersion", True), ("schemaVersion", 1.0), ("size", "float"), ("root", True)):
            with self.subTest(field=field, value=value), self.publication() as f:
                def rebuild(*_):
                    manifest = json.loads(f.path.read_bytes())
                    if field == "root":
                        manifest["schemaVersion"] = value
                    else:
                        manifest["prerelease"][field] = float(len(f.raw)) if value == "float" else value
                    f.path.write_bytes(json.dumps(manifest).encode())
                r.check_build.side_effect = rebuild
                with self.assertRaises(ValueError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)
        base = self.item("2.9-0.2.1", b"jar")
        for value in (True, 1.0):
            self.assertNotEqual(r.effective_manifest(dict(base, extra=1), False),
                                r.effective_manifest(dict(base, extra=value), False))
        with self.assertRaisesRegex(ValueError, "Invalid JSON numeric"):
            r.unique_json(b'{"size": NaN}')

    def test_java_unsupported_jar_compression(self):
        version = "2.9-0.2.1"
        mcmod = json.dumps([dict(version=version)]).encode()
        for compression in (zipfile.ZIP_BZIP2, zipfile.ZIP_LZMA):
            with self.subTest(compression=compression):
                stream = io.BytesIO()
                with zipfile.ZipFile(stream, "w", compression=compression) as archive:
                    archive.writestr("mcmod.info", mcmod)
                    archive.writestr("fixture.class", b"fixture payload")
                with self.assertRaisesRegex(ValueError, "Unsupported compression"):
                    r.jar_entries(stream.getvalue(), mcmod, version)

    def test_ambiguous_or_bad_crc_jar(self):
        version = "2.9-0.2.1"
        mcmod = json.dumps([dict(version=version)]).encode()
        for name in ("../fixture.class", "/fixture.class", "mcmod.info"):
            with self.subTest(name=name), warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                raw = self.make_jar(mcmod, name=name)
                with self.assertRaisesRegex(ValueError, "Duplicate or unsafe"):
                    r.jar_entries(raw, mcmod, version)
        raw = self.make_jar(mcmod, payload=b"unique CRC payload")
        corrupt = raw.replace(b"unique CRC payload", b"unique XX! payload", 1)
        self.assertNotEqual(raw, corrupt)
        with self.assertRaisesRegex(ValueError, "Invalid JAR entries or CRC"):
            r.jar_entries(corrupt, mcmod, version)
        with self.assertRaisesRegex(ValueError, "metadata differs"):
            r.jar_entries(raw, mcmod, "2.9-0.2.2")

    def test_real_effective_push_config_without_remote_access(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(r, "ROOT", Path(folder)), \
                patch.dict(os.environ, {"GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": os.devnull,
                                        "GIT_CONFIG_COUNT": "0", "GIT_CONFIG_PARAMETERS": ""}):
            r.git("init", "-q")
            r.git("remote", "add", "origin", r.ORIGIN)
            r.check_push_target()
            for key in ("push.followTags", "remote.origin.mirror"):
                r.git("config", key, "true")
                with self.assertRaisesRegex(ValueError, "Unsafe effective"):
                    r.check_push_target()
                r.git("config", "--unset-all", key)
            r.git("config", "--add", "remote.origin.pushurl", r.ORIGIN)
            r.git("config", "--add", "remote.origin.pushurl", "https://unexpected.example.com/")
            with self.assertRaisesRegex(ValueError, "Unexpected origin"):
                r.check_push_target()

    def test_local_check_log_and_preview_use_the_same_fresh_output(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder).resolve()
            build_dir = root / "build"
            build_dir.mkdir()
            old = build_dir / "release-check.log"
            old.write_bytes(b"historical")
            calls = []
            def fake_call(command, cwd=None, stdout=None, **kwargs):
                calls.append(command)
                stdout.write(b"synthetic check\n")
                return 0
            with patch.multiple(r, ROOT=root, BUILD=build_dir), patch.object(r.subprocess, "call", side_effect=fake_call):
                r.check_build([])
            run_dir = Path(calls[0][-1])
            self.assertEqual(calls[0][-2], "--output-dir")
            self.assertEqual(Path(calls[1][-1]), run_dir / "pages/index.html")
            self.assertEqual(old.read_bytes(), b"historical")
            self.assertEqual(run_dir.with_name(run_dir.name + "-release-check.log").read_bytes(), b"synthetic check\n" * 2)

    def test_default_local_check_needs_no_approval(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(r, "BUILD", Path(folder)), \
                patch.object(r.sys, "argv", ["release.py"]), patch.object(r, "check_build") as build, \
                patch.object(r, "version_of_source", return_value="2.9-0.2.1-dev1"), patch("builtins.print"):
            r.main()
            build.assert_called_once_with([])

    def test_bad_digest_stops_before_publish(self):
        raw = b"jar"
        item = self.item("2.9-0.2.1-rc1", raw)
        request = Mock(side_effect=[[], dict(id=1, draft=True, prerelease=True, body="ok", assets=[],
                                         tag_name="v" + item["version"]),
                                    dict(name=item["fileName"], size=3, state="uploaded", digest="bad")])
        with self.assertRaises(ValueError):
            r.publish_jar(request, item, "ok", raw, True)
        self.assertEqual(request.call_count, 3)

    def test_pages_tree_isolated(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "mcmod.info").write_text('[{"version":"2.9-1.0.0"}]')
            original = r.git
            commits = []

            def local(*args, **kwargs):
                if args[0] == "push":
                    self.assertEqual(args[1:-1], ("--no-follow-tags", "--no-mirror", "origin"))
                    commits.append(args[-1].split(":")[0])
                    return b""
                return original(*args, **kwargs)

            with patch.multiple(r, ROOT=root, BUILD=root, git=local), \
                    patch.dict(os.environ, {"GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": os.devnull,
                                        "GIT_CONFIG_COUNT": "0", "GIT_CONFIG_PARAMETERS": ""}):
                local("init", "-q")
                local("remote", "add", "origin", r.ORIGIN)
                local("config", "user.name", "Fixture")
                local("config", "user.email", "fixture@example.invalid")
                local("add", "mcmod.info")
                tree = local("write-tree").decode().strip()
                parent = local("commit-tree", tree, "-m", "fixture").decode().strip()
                local("update-ref", "HEAD", parent)
                local("read-tree", parent)
                self.assertEqual(r.exact_commit(parent), parent)
                with self.assertRaisesRegex(ValueError, "Invalid approved or staged baseline commit"):
                    r.exact_commit(parent[:12])
                local("tag", "-a", "fixture-tag", parent, "-m", "fixture")
                tag_object = local("rev-parse", "refs/tags/fixture-tag").decode().strip()
                with self.assertRaisesRegex(ValueError, "Baseline must be an exact commit"):
                    r.exact_commit(tag_object)
                r.push_pages(parent, {"index.html": b"html", "update/2.9/v1.json": b"{}"})
                self.assertEqual(local("show", commits[0] + ":index.html"), b"html")
                self.assertEqual(local("show", commits[0] + ":update/2.9/v1.json"), b"{}")
                self.assertEqual(local("write-tree").decode().strip(), tree)
                self.assertEqual(local("rev-parse", "HEAD").decode().strip(), parent)
