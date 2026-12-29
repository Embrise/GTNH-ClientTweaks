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
from tools.release_identity import ReleaseIdentity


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

    def item(self, version, raw, *, historical=False):
        identity = r.release_identity(version)
        if historical:
            identity = ReleaseIdentity(version, "v" + version)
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
    def publication(self, version="2.9-0.2.1-beta5"):
        # Full publish entry with only synthetic files and mocked network/Git writes.
        preview = any("-" + stage in version for stage in ("preview", "beta", "rc"))
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            build = root / "build"
            path = build / "pages/update/2.9/v1.json"
            path.parent.mkdir(parents=True)
            note = r.announcement_path(version)
            (root / note).parent.mkdir(parents=True)
            (root / note).write_bytes(b"ok" if preview else
                                     "### 更新内容\nok\n".encode())
            (root / "README.md").write_bytes(("当前正式版 **" + r.release_identity(version).tag + "**").encode())
            mcmod = json.dumps([dict(modid="gtnhclienttweaks", version=version)]).encode()
            (root / "mcmod.info").write_bytes(mcmod)
            jar = build / ("GTNH-ClientTweaks-" + version + ".jar")
            body = jar.with_name(jar.stem + "-release.md")
            body.write_bytes(r.release_notes((root / note).read_text(encoding="utf8"))[1].encode())
            inputs = jar.with_name(jar.stem + "-inputs.json")
            index = build / "pages/index.html"
            index.write_bytes(b"preview")
            before = self.item("2.9-0.2.0", b"old synthetic artifact", historical=True)
            before.pop("summary")  # Legacy root with no display notes: preserve old resume fixture.
            identity = r.release_identity(version)
            tag = identity.tag
            f = SimpleNamespace(root=root, build=build, path=path, jar=jar, body=body, index=index,
                                note=root / note, version=version, tag=tag, mcmod=mcmod, before=before,
                                head="a"*40, tree="b"*40, tags=[], events=[], calls=[],
                                status=b"", urls=[r.ORIGIN], push_urls=[r.ORIGIN], config={},
                                approved_head="a"*40, tag_object=None, after_tag=None, identity=identity,
                                local_extra_tags=set(), remote_extra_tags={})
            f.release_files = {name: (root / name).read_bytes() for name in (
                {"mcmod.info", note} | (set() if preview else {"README.md"}))}
            f.source_base = "d"*40
            f.pages_base = "e"*40
            f.remote_source, f.remote_pages, f.remote_tag = f.head, f.pages_base, None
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
                f.item = dict(self.item(version, f.raw), history={}, summary="ok" if preview else "【更新内容】\nok")
                f.item.update(changes)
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
                version=version, artifactContract="exact-v1",
                cachedPagesCommit=f.pages_base, files=records)).encode())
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
                if cmd == "ls-tree":
                    self.assertEqual(args[:4], ("-z", f.approved_head, "--", args[3]))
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
                    if args[0] in ("HEAD^{tree}", f.approved_head + "^{tree}"):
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

            def upload_pages(parent, files, version):
                self.assertEqual(version, f.version)
                self.assertEqual(parent, f.remote_pages)
                f.events.append("pages")
                f.remote_pages = "f"*40
                f.page_parents[f.remote_pages] = parent
                f.page_commits[f.remote_pages] = (json.loads(files["update/2.9/v1.json"]), files["index.html"])

            f.request = Mock(return_value={"tag_name": r.identity_from_item(before).tag if preview else tag})
            class SyntheticBuild(Mock):
                def __call__(self, *args, **kwargs):
                    output = super().__call__(*args, **kwargs)
                    return build if output is None else output

            with patch.multiple(r, ROOT=root, BUILD=build, git=git, github=Mock(return_value=f.request),
                                check_build=SyntheticBuild(return_value=build), download=Mock(side_effect=read),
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
            draft = dict(id=1, draft=True, prerelease=True, body="ok", tag_name=f.tag, assets=[],
                         name="GTNH-ClientTweaks " + f.tag, html_url=f.item["releaseUrl"])
            asset = dict(id=23, name=f.jar.name, size=len(f.raw), digest="sha256:" + r.digest(f.raw), state="uploaded",
                         browser_download_url=f.item["downloadUrl"])
            live = dict(draft, draft=False, html_url=f.item["releaseUrl"], assets=[asset])
            f.request.side_effect = [[], draft, TimeoutError(), [draft], asset, dict(draft, assets=[asset]), live, live,
                                     {"tag_name": "v" + f.before["version"]}]
            with self.assertRaises(TimeoutError):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag"])
            # Even a valid marker is not authority to resume without the reviewed snapshot.
            with self.assertRaisesRegex(ValueError, "Approved metadata SHA"):
                r.publish(f.version, f.approval, "0" * 64)
            self.assertEqual(f.events, ["tag"])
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
            self.assertEqual(f.events, ["tag"])
            for file, blob in old.items():
                file.write_bytes(blob)
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.tags, [f.tag])
            self.assertEqual(f.events, ["tag", "download", "pages"])
            r.check_build.assert_called_once()
            # Rebuilt scratch files are not the approved artifact on exact retries.
            f.jar.write_bytes(b"changed")
            approved_jar.write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "Approved file differs"):
                r.publish(f.version, f.approval, f.approval_sha)

    def test_flat_preview_keeps_stable_root_and_latest(self):
        with self.publication("2.9-0.2.1-preview2") as f, patch.object(r, "publish_jar"):
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag", "pages"])
            self.assertEqual(f.request.call_args.args, ("/latest",))
            self.assertEqual(r.identity_from_item(f.before).tag, "v2.9-0.2.0")
            self.assertEqual({k:v for k,v in f.manifest.items() if k != "prerelease"}, f.before)
            r.check_build.assert_called_once_with(compare=True, pages_base=f.pages_base)

    def test_child_ref_conflict_and_race(self):
        for place in ("local", "remote", "remote-during-build", "local-during-build"):
            with self.subTest(place=place), self.publication() as f:
                tag = f.tag + "/child"
                def conflict(*_, **kw):
                    if place.startswith("local"):
                        f.local_extra_tags.add(tag)
                    else:
                        f.remote_extra_tags["refs/tags/" + tag] = "2"*40
                if place.endswith("during-build"):
                    r.check_build.side_effect = conflict
                else:
                    conflict()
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
                r.check_build.assert_called_once_with(compare=True, pages_base=f.pages_base)
                self.assertEqual(f.tags, [f.tag])
                self.assertEqual(f.events, ["tag", "pages"])
                self.assertEqual(expose.call_args.args[3], original)
                self.assertEqual(r.push_pages.call_args.args[1]["update/2.9/v1.json"],
                    (f.approval.parent / "pages/update/2.9/v1.json").read_bytes())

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
                with self.assertRaisesRegex(ValueError, "Approved (mainline changed|Pages baseline changed)"):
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
            added = self.item("2.9-0.2.1-preview10", b"published later preview")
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
            self.assertEqual(f.events, ["tag", "pages"])
            self.assertEqual(r.push_pages.call_args.args[0], parent)

    def test_exact_input_binding(self):
        with self.publication() as f:
            inputs = f.jar.with_name(f.jar.stem + "-inputs.json")
            def changed(*_, **kw):
                record = json.loads(inputs.read_bytes())
                record["inputs"]["javacVersion"] = "different compiler"
                inputs.write_bytes(json.dumps(record).encode())
            r.check_build.side_effect = changed
            with self.assertRaisesRegex(ValueError, "production inputs differ"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)
        with self.publication() as f:
            self.update_approval(f, artifactContract=None)
            with self.assertRaisesRegex(ValueError, "Only exact-v1"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_committed_source_bytes_rechecked_before_remote(self):
        with self.publication() as f:
            f.release_files["mcmod.info"] += b" "
            with self.assertRaisesRegex(ValueError, "committed bytes"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertFalse(any(call[0] in ("fetch", "ls-remote", "push") for call in f.calls))
            self.assert_not_exposed(f)
            r.check_build.assert_not_called()

    def test_merged_mainline_only_pushes_tag_and_resumes(self):
        with self.publication() as f, patch.object(r, "publish_jar") as asset:
            original = f.raw
            r.check_build.side_effect = lambda *_, **kw: f.rebuild(date=(2025, 1, 1, 0, 0, 0))
            asset.side_effect = TimeoutError
            with self.assertRaises(TimeoutError):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag"])
            asset.side_effect = None
            r.publish(f.version, f.approval, f.approval_sha)
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag", "pages"])
            r.check_build.assert_called_once()
            r.push_pages.assert_called_once()
            self.assertTrue(all(call.args[3] == original for call in asset.call_args_list))
            self.assertEqual(f.remote_source, f.head)

    def test_merged_mainline_approval_bytes_never_replaced(self):
        with self.publication() as f:
            p = f.approval.parent / f.jar.name
            p.write_bytes(self.make_jar(f.mcmod, date=(2025, 1, 1, 0, 0, 0)))
            with self.assertRaisesRegex(ValueError, "Approved file differs"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_remote_ref_changes_during_build_stop_before_tag(self):
        for change in ("source", "pages", "tag"):
            with self.subTest(change=change), self.publication() as f:
                def rebuild(*_, **kw):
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
                    self.update_approval(f, sourceCommit=None, cachedPagesCommit=None)
                elif change == "partial":
                    self.update_approval(f, cachedPagesCommit=None)
                elif change == "malformed":
                    self.update_approval(f, sourceCommit="HEAD")
                elif change == "missing-object":
                    self.update_approval(f, cachedPagesCommit="9"*40)
                elif change == "wrong-source":
                    self.update_approval(f, sourceCommit="c"*40)
                else:
                    f.page_commits["2"*40] = (dict(f.before, summary="wrong"), b"different")
                    self.update_approval(f, cachedPagesCommit="2"*40)
                with self.assertRaisesRegex(ValueError, "baseline|Baseline|mainline|source"):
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
        with self.publication() as f, patch.object(r, "publish_jar"):
            with patch.object(r, "push_refs", side_effect=TimeoutError):
                with self.assertRaises(TimeoutError):
                    r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.tags, [f.tag])
            self.assertIsNone(f.remote_tag)
            self.assertEqual(f.remote_source, f.head)
            self.assertEqual(f.events, [])
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag", "pages"])
            r.check_build.assert_called_once()

    def test_retired_approval_and_marker_never_resume(self):
        for field in ("artifactContract", "sourceCommit", "sourceTree", "version"):
            with self.subTest(field=field), self.publication() as f:
                self.update_approval(f, **{field: None})
                with self.assertRaises(ValueError):
                    r.publish(f.version, f.approval, f.approval_sha)
                self.assert_not_exposed(f)
        with self.publication() as f:
            marker = f.build / (f.jar.stem + "-verified.json")
            raw = b'["old legacy marker"]'
            marker.write_bytes(raw)
            f.tags.append(f.tag)
            f.tag_object = f.remote_tag = f.head
            with self.assertRaisesRegex(ValueError, "matching verified build"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(marker.read_bytes(), raw)
            self.assertEqual(f.events, [])

    def test_resume_own_completed_pages_never_pushes_pages_twice(self):
        for version in ("2.9-0.2.1", "2.9-0.2.1-beta5"):
            with self.subTest(version=version), self.publication(version) as f, patch.object(r, "publish_jar"):
                r.publish(f.version, f.approval, f.approval_sha)
                r.publish(f.version, f.approval, f.approval_sha)
                self.assertEqual(f.events, ["tag", "pages"])
                self.assertEqual(f.tags, [f.tag])
                r.check_build.assert_called_once()
                r.push_pages.assert_called_once()
                self.advance_pages(f, index=b"changed after publication")
                with self.assertRaisesRegex(ValueError, "Approved Pages baseline changed"):
                    r.publish(f.version, f.approval, f.approval_sha)
                r.push_pages.assert_called_once()

    def test_public_tag_resumes_after_mainline_advances(self):
        with self.publication() as f, patch.object(r, "publish_jar") as asset:
            asset.side_effect = TimeoutError()
            with self.assertRaises(TimeoutError):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag"])
            f.head = f.remote_source = "c"*40
            (f.root / "mcmod.info").write_text('[{"version":"2.9-0.2.2"}]', encoding="utf8")
            f.note.write_text("later checkout", encoding="utf8")
            asset.side_effect = None
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag", "pages"])
            self.assertEqual(f.tag_object, f.approved_head)
            r.check_build.assert_called_once()
            self.assertEqual(asset.call_args.args[3], f.raw)
            self.assertEqual(r.push_pages.call_args.args[2], f.version)
            self.assertIn(("merge-base", "--is-ancestor", f.approved_head, f.head), f.calls)

    def test_unpublished_local_tag_cannot_resume_after_mainline_advances(self):
        with self.publication() as f, patch.object(r, "publish_jar") as asset:
            with patch.object(r, "push_refs", side_effect=TimeoutError):
                with self.assertRaises(TimeoutError):
                    r.publish(f.version, f.approval, f.approval_sha)
            f.head = f.remote_source = "c"*40
            with self.assertRaisesRegex(ValueError, "Approved mainline changed"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertIsNone(f.remote_tag)
            asset.assert_not_called()

    def test_remote_change_before_pages_leaves_verified_batch_for_retry(self):
        with self.publication() as f, patch.object(r, "publish_jar") as asset:
            asset.side_effect = lambda *_, **kw: self.advance_pages(f)
            with self.assertRaisesRegex(ValueError, "Remote publication refs changed before Pages"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag"])
            r.push_pages.assert_not_called()
            asset.side_effect = None
            r.publish(f.version, f.approval, f.approval_sha)
            self.assertEqual(f.events, ["tag", "pages"])
            r.check_build.assert_called_once()

    def test_changed_rebuilt_entry_before_tag(self):
        with self.publication() as f:
            r.check_build.side_effect = lambda *_, **kw: f.rebuild(payload=b"different")
            with self.assertRaisesRegex(ValueError, "differ from approved snapshot"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_changed_rebuilt_manifest_or_index_before_tag(self):
        for change in ("scope", "index", "body"):
            with self.subTest(change=change), self.publication() as f:
                def rebuild(*_, **kw):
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
                def rebuild(*_, **kw):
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
                    r.check_build.side_effect = lambda *_, **kw: f.config.update({"remote.origin.mirror": b"true"})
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
                    r.check_build.side_effect = lambda *_, **kw: duplicate(f.path, "track", "2.9")
                with self.assertRaisesRegex(ValueError, "Duplicate JSON field"):
                    r.publish(f.version, f.approval, sha)
                self.assert_not_exposed(f)

    def test_manifest_scalar_type_drift_stops_before_tag(self):
        for field, value in (("schemaVersion", True), ("schemaVersion", 1.0), ("size", "float"), ("root", True)):
            with self.subTest(field=field, value=value), self.publication() as f:
                def rebuild(*_, **kw):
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
        from tools import gradle_bootstrap
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder).resolve()
            build_dir = root / "build"
            build_dir.mkdir()
            old = build_dir / "release-check.log"
            old.write_bytes(b"historical")
            version = "2.9-0.4.1-beta2+dev4.abcdef0"
            metadata = json.dumps([{"version":version}]).encode()
            (root / "mcmod.info").write_bytes(metadata.replace(b"+dev4.abcdef0", b""))
            def verified(root, *tasks, result, candidate):
                self.assertFalse(candidate)
                self.assertEqual(tasks[0], "fullVerification")
                jar = result / ("GTNH-ClientTweaks-" + version + ".jar")
                with zipfile.ZipFile(jar, "w") as z:
                    z.writestr("mcmod.info", metadata)
                    z.writestr("example", b"fixture")
                rec = {"name":"fixture", "size":1, "sha256":"1"*64}
                jar.with_name(jar.stem + "-inputs.json").write_text(json.dumps(
                    {"artifactSha256":r.digest(jar.read_bytes()),"inputs":
                     {"target":8,"javacVersion":"fixture","compiler":[rec],"classpath":[rec]}}), encoding="utf8")
                (result / "pages").mkdir()
                (result / "pages/index.html").write_bytes(b"checked page")
            with patch("tools.version.internal_version", return_value=version), \
                    patch.multiple(r, ROOT=root, BUILD=build_dir), patch.object(gradle_bootstrap, "local_gradle", side_effect=verified) as build:
                result = r.check_build(pack_dir="static-packs")
                build.assert_called_once()
                self.assertEqual(build.call_args.kwargs["result"], result)
                with self.assertRaisesRegex(ValueError, "--pack-dir"):
                    r.check_build()
            self.assertEqual(old.read_bytes(), b"historical")
            self.assertEqual((result / "pages/index.html").read_bytes(), b"checked page")

    def test_default_local_check_needs_no_approval(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(r, "BUILD", Path(folder)), \
                patch.object(r.sys, "argv", ["release.py", "--pack-dir", "fixture"]), patch.object(r, "check_build") as build, \
                patch.object(r, "version_of_source", return_value="2.9-0.2.1-dev1"), patch("builtins.print"):
            r.main()
            build.assert_called_once_with(pack_dir=Path("fixture"))

    def test_temporary_draft_urls_and_public_readback(self):
        raw = b"jar"
        for version in ("2.9-0.4.1", "2.9-0.4.1-rc1"):
            item = self.item(version, raw)
            tag = r.release_identity(version).tag
            preview = version.endswith("rc1")
            slug = "untagged-9fe731078514685f2b1a"
            asset = dict(id=23, name=item["fileName"], size=len(raw), digest="sha256:" + r.digest(raw),
                         state="uploaded", browser_download_url=item["downloadUrl"])
            live = dict(id=42, name="GTNH-ClientTweaks " + tag, tag_name=tag, draft=False,
                        prerelease=preview, body="ok", html_url=item["releaseUrl"], assets=[asset])
            temp = dict(asset, browser_download_url=item["downloadUrl"].replace(tag, slug))
            draft = dict(live, draft=True, html_url=item["releaseUrl"].replace(tag, slug), assets=[temp])
            with patch.object(r, "download", return_value=raw) as download:
                for responses in ([[], dict(draft, assets=[]), temp, draft, live, live],
                                  [[draft], live, live], [[live]],
                                  [[dict(draft, html_url=None, assets=[dict(temp, browser_download_url=None)])],
                                   live, live]):
                    request = Mock(side_effect=responses)
                    r.publish_jar(request, item, "ok", raw, preview)
                    download.assert_called_with(item["downloadUrl"], len(raw))
                    self.assertEqual(request.call_count, len(responses))
                download.reset_mock()
                swapped = dict(draft, assets=[dict(temp, id=24)])
                request = Mock(side_effect=[[], dict(draft, assets=[]), temp, swapped])
                with self.assertRaisesRegex(ValueError, "changed before publication"):
                    r.publish_jar(request, item, "ok", raw, preview)
                for bad in (dict(draft, assets=[dict(temp, id=None)]), dict(draft, assets=[temp, temp]),
                            dict(draft, name="other"), dict(draft, assets=[dict(temp, digest="bad")])):
                    request = Mock(side_effect=[[bad]])
                    with self.assertRaises(ValueError):
                        r.publish_jar(request, item, "ok", raw, preview)
                    request.assert_called_once()
                for bad in (dict(live, id=43), dict(live, assets=[dict(asset, id=24)]),
                            dict(live, assets=[temp]), dict(live, body="other"),
                            dict(draft, draft=False), dict(live, assets=[dict(asset, digest="bad")])):
                    with self.assertRaises(ValueError):
                        r.publish_jar(Mock(side_effect=[[draft], live, bad]), item, "ok", raw, preview)
                download.assert_not_called()

    def test_bad_digest_stops_before_publish(self):
        raw = b"jar"
        item = self.item("2.9-0.2.1-rc1", raw)
        request = Mock(side_effect=[[], dict(id=1, draft=True, prerelease=True, body="ok", assets=[],
                                         tag_name=r.release_identity(item["version"]).tag, html_url=item["releaseUrl"],
                                         name="GTNH-ClientTweaks 2.9-v0.2.1-rc1"),
                                    dict(id=23, name=item["fileName"], size=3, state="uploaded", digest="bad")])
        with self.assertRaises(ValueError):
            r.publish_jar(request, item, "ok", raw, True)
        self.assertEqual(request.call_count, 3)
        self.assertEqual(request.call_args_list[1].args[1]["name"], "GTNH-ClientTweaks 2.9-v0.2.1-rc1")

    def test_legacy_release_identity_is_read_only(self):
        raw = b"jar"
        item = self.item("2.9-0.2.1", raw, historical=True)
        request = Mock()
        with self.assertRaisesRegex(ValueError, "Release identity differs"):
            r.publish_jar(request, item, "ok", raw, False)
        request.assert_not_called()
        with self.publication() as f:
            f.local_extra_tags.add("v" + f.version)
            with self.assertRaisesRegex(ValueError, "Release tag path conflict"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)
        with self.publication() as f:
            f.remote_extra_tags["refs/tags/v" + f.version] = "2" * 40
            with self.assertRaisesRegex(ValueError, "Remote release tag path conflict"):
                r.publish(f.version, f.approval, f.approval_sha)
            self.assert_not_exposed(f)

    def test_publish_helper_cannot_push_source_history_or_layered_tags(self):
        with patch.object(r, "git") as git, patch.object(r, "check_push_target"):
            for target in ("refs/heads/2.9", "refs/heads/dev/2.9",
                           "refs/tags/2.9/v0.4.1/preview1", "refs/tags/2.9/v0.4.1/beta2-history",
                           "refs/tags/v2.9-0.4.1-preview1", "refs/tags/v2.9-0.4.1-beta2-dev4",
                           "refs/tags/2.9-v0.4.1-pre1", "refs/tags/2.9-v0.4.1-beta2+stage1"):
                with self.assertRaisesRegex(ValueError, "exact flat release"):
                    r.push_refs("a"*40+":"+target)
            git.assert_not_called()
            for target in ("refs/tags/2.9-v0.4.1-preview1", "refs/heads/gh-pages"):
                r.push_refs("a"*40+":"+target)
                git.assert_called_with("push","--no-follow-tags","--no-mirror","origin","a"*40+":"+target)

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
                approved_version = "2.9-0.4.1-rc1"
                r.push_pages(parent, {"index.html": b"html", "update/2.9/v1.json": b"{}"}, approved_version)
                self.assertEqual(local("show", "-s", "--format=%s", commits[0]).decode("utf8").strip(),
                                 "chore(pages): 同步 " + approved_version + " 更新清单与预览")
                self.assertEqual(local("show", commits[0] + ":index.html"), b"html")
                self.assertEqual(local("show", commits[0] + ":update/2.9/v1.json"), b"{}")
                self.assertEqual(local("write-tree").decode().strip(), tree)
                self.assertEqual(local("rev-parse", "HEAD").decode().strip(), parent)
