"""Unit tests for install.py using temporary synthetic instances."""
import hashlib
import io
import json
import os
import subprocess
import sys
from contextlib import contextmanager, redirect_stdout, redirect_stderr
from pathlib import Path
import tempfile
import unittest
import zipfile
from unittest.mock import patch

import install


def _fixture_io_path(path):
    # Independent from the installer's helper: the test must be able to read
    # and remove an actually created extended-length backup even after failure.
    if os.name != "nt":
        return Path(path)
    absolute = str(Path(path).absolute())
    if absolute.startswith("\\\\?\\"):
        return Path(absolute)
    if absolute.startswith("\\\\"):
        return Path("\\\\?\\UNC\\" + absolute[2:])
    return Path("\\\\?\\" + absolute)


@contextmanager
def _ordinary_install_temp(parent=None):
    with tempfile.TemporaryDirectory(dir=_fixture_io_path(parent or tempfile.gettempdir())) as tmp:
        if os.name == "nt":
            if tmp.startswith("\\\\?\\UNC\\"):
                tmp = "\\\\" + tmp[8:]
            elif tmp.startswith("\\\\?\\"):
                tmp = tmp[4:]
        # Only test I/O and cleanup use extended syntax, not installer input.
        yield Path(tmp)


def _make_instance(base, dir_name, display_name=None, mods_rel=".minecraft/mods", jars=()):
    inst_dir = Path(base) / dir_name
    mods_dir = inst_dir / mods_rel
    _fixture_io_path(mods_dir).mkdir(parents=True, exist_ok=True)
    if display_name is not None:
        (inst_dir / "instance.cfg").write_text(
            f"[General]\nname={display_name}\n", encoding="utf-8"
        )
    for name in jars:
        _fixture_io_path(mods_dir / name).write_bytes(b"old-jar:" + name.encode("utf-8"))
    return inst_dir, mods_dir


def _write_jar(path):
    with zipfile.ZipFile(_fixture_io_path(path), "w") as jar:
        jar.writestr("META-INF/MANIFEST.MF", "FMLCorePlugin: gtnhclienttweaks.Plugin\r\n")
        jar.writestr("mcmod.info", '[{"modid":"gtnhclienttweaks"}]')
        for name in ("Plugin", "ClientTweaks"):
            jar.writestr("gtnhclienttweaks/" + name + ".class", bytes.fromhex("cafebabe"))
    return _fixture_io_path(path).read_bytes()


class InstallTests(unittest.TestCase):
    def setUp(self):
        # These tests exercise only their own explicit synthetic configuration.
        clean = {k: v for k, v in os.environ.items() if k.upper() not in ("GTNH_INSTANCES", "GTNH_ASM")}
        environment = patch.dict(os.environ, clean, clear=True)
        environment.start()
        self.addCleanup(environment.stop)

    def test_resolve_instances_dir_direct_and_no_asm_fallback(self):
        with _ordinary_install_temp() as tmp:
            root = Path(tmp)
            launcher = root / "launcher"
            instances = launcher / "instances"
            asm = launcher / "libraries" / "org" / "ow2" / "asm"
            instances.mkdir(parents=True)
            asm.mkdir(parents=True)

            resolved = install.resolve_instances_dir(
                root=root, env={}, settings={"GTNH_INSTANCES": "launcher/instances"}
            )
            self.assertEqual(resolved, instances)

            # Build library location must never imply permission to inspect launcher instances.
            with self.assertRaises(ValueError):
                install.resolve_instances_dir(root=root, env={}, settings={"GTNH_ASM": str(asm)})
            with self.assertRaises(ValueError):
                install.resolve_instances_dir(root=root, env={}, settings={})

    def test_explicit_fixture_overrides_external_configuration(self):
        with _ordinary_install_temp() as tmp:
            root = Path(tmp)
            real_like, fixture = root / "other-instances", root / "fixture"
            _, other_mods = _make_instance(real_like, "Other", "External")
            sentinel = other_mods / "untouched.txt"
            sentinel.write_bytes(b"unchanged")
            _make_instance(fixture, "Synthetic", "Fixture")
            # Even a deliberate polluted environment must not redirect an explicit test root.
            with patch.dict(os.environ, {"GTNH_INSTANCES": str(real_like),
                                         "GTNH_ASM": str(real_like.parent / "libraries")}), \
                    patch.object(install, "ROOT", root), \
                    patch.object(install, "list_java_processes", return_value=[]):
                with redirect_stdout(io.StringIO()) as result:
                    self.assertEqual(install.main(["--instances-dir", str(fixture), "--list"]), 0)
                self.assertIn("Fixture", result.getvalue())
                self.assertNotIn("External", result.getvalue())
            self.assertEqual(list(other_mods.iterdir()), [sentinel])
            self.assertEqual(sentinel.read_bytes(), b"unchanged")

    def test_cli_reads_only_requested_instance_mods(self):
        with _ordinary_install_temp() as tmp:
            root = Path(tmp)
            base, external = root / "instances", root / "external"
            selected, selected_mods = _make_instance(base, "Exact", "Friendly")
            other, other_mods = _make_instance(base, "Other", "Exact",
                jars=("GTNH-ClientTweaks-7.0.0.jar",))
            _, external_mods = _make_instance(external, "External", "Friendly")
            jar = root / "GTNH-ClientTweaks-2.9-0.4.1.jar"
            raw = _write_jar(jar)
            read_name, find_files = install.read_instance_name, install._find_clienttweaks_files
            def only_selected_mods(path):
                self.assertEqual(path, selected_mods, "Must not list unselected mods")
                return find_files(path)
            def only_exact_name(path):
                self.assertEqual(path, selected, "Exact directory must not read unrelated cfg")
                return read_name(path)
            with patch.dict(os.environ, {"GTNH_INSTANCES": str(external)}), \
                    patch.object(install, "ROOT", root), \
                    patch.object(install, "list_java_processes", return_value=[]), \
                    patch.object(install, "_find_clienttweaks_files", side_effect=only_selected_mods), \
                    redirect_stdout(io.StringIO()):
                args = ["--instances-dir", str(base), "--jar", str(jar)]
                with patch.object(install, "read_instance_name", side_effect=only_exact_name):
                    self.assertEqual(install.main(["Exact", *args]), 0)
                with patch.object(install, "read_instance_name", wraps=read_name) as names:
                    self.assertEqual(install.main(["Friendly", *args]), 0)
                    self.assertIn(other, [call.args[0] for call in names.call_args_list])
            self.assertEqual((selected_mods / jar.name).read_bytes(), raw)
            self.assertEqual([p.name for p in other_mods.iterdir()], ["GTNH-ClientTweaks-7.0.0.jar"])
            self.assertEqual(list(external_mods.iterdir()), [])

    def test_discover_and_match_instances(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            _make_instance(
                base,
                "GT_New_Horizons_2.9.0_Java_17-26",
                "GTNH290",
                jars=("GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar",),
            )
            _make_instance(base, "GT_New_Horizons_2.9.3_Java_17-26", "GTNH293")
            (base / "not_an_instance").mkdir()

            found = install.discover_instances(base)
            self.assertEqual([i["name"] for i in found], ["GTNH290", "GTNH293"])
            self.assertEqual(found[0]["existing"], ["GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar"])

            self.assertEqual(install.match_instance(found, "293")["name"], "GTNH293")
            self.assertEqual(install.match_instance(found, "2.9.3")["name"], "GTNH293")
            self.assertEqual(install.match_instance(found, "gtnh293")["name"], "GTNH293")
            self.assertEqual(
                install.match_instance(found, "GT_New_Horizons_2.9.0_Java_17-26")["name"],
                "GTNH290",
            )

            with self.assertRaises(ValueError):
                install.match_instance(found, "GTNH")
            for query in ("999", "GTNH29", "GT_New_Horizons_2.9.0"):
                with self.assertRaises(ValueError):
                    install.match_instance(found, query)

    def test_find_running_pids(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            d290, _ = _make_instance(base, "GT_New_Horizons_2.9.0_Java_17-26", "GTNH290")
            d293, _ = _make_instance(base, "GT_New_Horizons_2.9.3_Java_17-26", "GTNH293")
            instances = install.discover_instances(base)
            win_style_cmd = (
                "java -Djava.library.path="
                + str(d293).replace("/", "\\")
                + "\\natives org.prismlauncher.EntryPoint"
            )
            running = install.find_running_pids(instances, [(12345, win_style_cmd)])
            self.assertEqual(running, {d293: [12345]})
            self.assertNotIn(d290, running)

    def test_install_replaces_old_and_rejects_unexpected(self):
        with _ordinary_install_temp() as base:
            src_jar = base / "GTNH-ClientTweaks-2.9-0.3.0+dev14.abcdef0.jar"
            payload = _write_jar(src_jar)
            expected_sha = hashlib.sha256(payload).hexdigest().upper()

            _, mods_fresh = _make_instance(base / "insts", "InstFresh", "GTNH290")
            _, mods_old = _make_instance(
                base / "insts",
                "InstOld",
                "GTNH293",
                jars=("GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar", "OtherMod-1.0.jar"),
            )
            _, mods_disabled = _make_instance(
                base / "insts",
                "InstDisabled",
                "GTNH292",
                jars=("GTNH-ClientTweaks-2.9-0.3.0+dev12.abcdef0.jar.disabled",),
            )
            instances = {i["name"]: i for i in install.discover_instances(base / "insts")}

            res_fresh = install.install_to_instance(src_jar, len(payload), expected_sha, instances["GTNH290"])
            self.assertEqual(res_fresh["removed"], [])
            self.assertEqual([p.name for p in mods_fresh.iterdir()], [src_jar.name])

            res_old = install.install_to_instance(src_jar, len(payload), expected_sha, instances["GTNH293"])
            self.assertEqual(res_old["removed"], ["GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar"])
            self.assertEqual(res_old["sha256"], expected_sha)
            self.assertEqual(
                sorted(p.name for p in mods_old.iterdir() if p.is_file()),
                [src_jar.name, "OtherMod-1.0.jar"],
            )

            with self.assertRaises(ValueError):
                install.install_to_instance(src_jar, len(payload), expected_sha, instances["GTNH292"])
            self.assertTrue((mods_disabled / "GTNH-ClientTweaks-2.9-0.3.0+dev12.abcdef0.jar.disabled").is_file())

            self.assertEqual(next(_fixture_io_path(res_old["backup"]).glob(res_old["removed"][0] + ".*.bak")).read_bytes(),
                             b"old-jar:" + res_old["removed"][0].encode())
            res_noop = install.install_to_instance(res_old["dest"], len(payload), expected_sha,
                                                   instances["GTNH293"])
            self.assertTrue(res_noop["unchanged"])
            self.assertEqual(res_noop["dest"].read_bytes(), payload)

    def test_successful_installs_rotate_only_verified_backups(self):
        with tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent) as tmp:
            base = Path(tmp)
            _, mods = _make_instance(base / "insts", "Fake")
            instance = install.discover_instances(base / "insts")[0]
            legacy = mods / ".clienttweaks-install-aaaaaaaa"
            legacy.mkdir()
            _write_jar(legacy / "GTNH-ClientTweaks-old.jar.bak")
            folders = []
            for i in range(8):
                src = base / f"GTNH-ClientTweaks-2.9-0.3.0+dev{i}.abcdef0.jar"
                _write_jar(src)
                args = (src, *install.sha256_file(src), instance)
                result = install.install_to_instance(*args)
                self.assertTrue(install.install_to_instance(*args)["unchanged"])
                if not i:
                    continue
                folder = result["backup"]
                folders.append(folder)
                if i == 1:
                    next(folder.glob("*.bak")).write_bytes(b"changed")
                if i == 2:
                    (folder / "keep").touch()
                install.os.utime(folder, (100 + i, 100 + i))
            self.assertEqual(set(mods.glob(".clienttweaks-install-*")), {legacy, *folders[:2], *folders[-3:]})
            self.assertEqual(next(folders[0].glob("*.bak")).read_bytes(), b"changed")
            self.assertTrue((folders[1] / "keep").exists())
            with patch.object(install, "_retain_install_backups", side_effect=PermissionError("locked")):
                src = base / "GTNH-ClientTweaks-2.9-0.3.8.jar"
                _write_jar(src)
                with redirect_stderr(io.StringIO()) as errors:
                    install.install_to_instance(src, *install.sha256_file(src), instance)
                self.assertIn("cleanup skipped", errors.getvalue())
                self.assertEqual(list(mods.glob("*.jar")), [mods / src.name])

    @unittest.skipUnless(os.name == "nt", "Windows extended-length paths")
    def test_backup_io_path_prefix_and_collision(self):
        drive = Path(__file__).resolve().drive
        self.assertEqual(str(install._backup_io_path(Path(drive + r"\example\..\mods\old.bak"))),
                         "\\\\?\\" + drive + r"\mods\old.bak")
        unc = Path(r"\\server\share\mods\old.bak")
        self.assertEqual(str(install._backup_io_path(unc)), r"\\?\UNC\server\share\mods\old.bak")
        extended = Path("\\\\?\\" + drive + r"\mods\old.bak")
        self.assertEqual(install._backup_io_path(extended), extended)
        self.assertEqual(install._backup_io_path(install._backup_io_path(unc)),
                         install._backup_io_path(unc))
        with _ordinary_install_temp() as tmp:
            backup = Path(tmp) / "GTNH-ClientTweaks-old.jar.bak"
            old_bytes = _write_jar(backup)
            digest = install.sha256_file(backup)[1]
            collision = backup.with_suffix("." + digest + ".bak")
            _fixture_io_path(collision).write_bytes(b"independent file")
            install._retain_install_backups(backup, digest)
            self.assertEqual(backup.read_bytes(), old_bytes)
            self.assertEqual(_fixture_io_path(collision).read_bytes(), b"independent file")

    @unittest.skipUnless(os.name == "nt", "Windows extended-length paths")
    def test_unadorned_backup_can_already_exceed_max_path(self):
        with _ordinary_install_temp(Path(__file__).resolve().parent) as base:
            old_name = "GTNH-ClientTweaks-2.9-0.3.0.jar"
            template = base / "x" / ".minecraft" / "mods" / ".clienttweaks-install-12345678" / (old_name + ".bak")
            _, mods = _make_instance(base, "x" * max(1, 263 - len(str(template)) + 1))
            old = mods / old_name
            old_bytes = _write_jar(old)
            incoming = base / "GTNH-ClientTweaks-2.9-0.3.1.jar"
            _write_jar(incoming)
            instance = install.discover_instances(base)[0]
            result = install.install_to_instance(incoming, *install.sha256_file(incoming), instance)
            ordinary_backup = result["backup"] / (old_name + ".bak")
            self.assertGreater(len(str(ordinary_backup)), 260)
            retained = next(_fixture_io_path(result["backup"]).glob(old_name + ".*.bak"))
            self.assertEqual(retained.read_bytes(), old_bytes)
            self.assertEqual(install.sha256_file(result["dest"]), install.sha256_file(incoming))
            self.assertFalse(_fixture_io_path(old).exists())

    @unittest.skipUnless(os.name == "nt", "Windows extended-length paths")
    def test_install_rotates_verified_backups_across_max_path(self):
        # Keep actual installation paths ordinary; open long backup paths independently
        # via Win32 extended syntax for assertions and fixture cleanup.
        parent = Path(__file__).resolve().parent
        with _ordinary_install_temp(parent) as base:
            old_name = "GTNH-ClientTweaks-2.9-0.3.0+dev0.abcdef0.jar"
            digest_suffix = "." + "A" * 64 + ".bak"
            for limit in (259, 260, 261, 290):
                with self.subTest(path_length=limit):
                    # Folder names and version filenames have a stable length.
                    example = base / "x" / ".minecraft" / "mods" / ".clienttweaks-install-12345678" / (old_name + digest_suffix)
                    label = str(limit) + "-" + "x" * (limit - len(str(example)) - len(str(limit)))
                    _, mods = _make_instance(base, label)
                    io_mods = _fixture_io_path(mods)
                    legacy = io_mods / ".clienttweaks-install-aaaaaaaa"
                    legacy.mkdir()
                    legacy_backup = legacy / (old_name + ".bak")
                    legacy_data = _write_jar(legacy_backup)
                    active = mods / old_name
                    previous = _write_jar(active)
                    instance = install.discover_instances(base)
                    instance = install.match_instance(instance, label)
                    retained = []
                    for i in range(1, 6):
                        src = base / f"GTNH-ClientTweaks-2.9-0.3.0+dev{i}.abcdef0.jar"
                        with zipfile.ZipFile(src, "w") as jar:
                            jar.writestr("META-INF/MANIFEST.MF", "FMLCorePlugin: gtnhclienttweaks.Plugin\r\n")
                            jar.writestr("mcmod.info", '[{"modid":"gtnhclienttweaks"}]')
                            for name in ("Plugin", "ClientTweaks"):
                                jar.writestr("gtnhclienttweaks/" + name + ".class", bytes.fromhex("cafebabe"))
                            jar.writestr("fixture", str(i))
                        with redirect_stderr(io.StringIO()) as errors:
                            result = install.install_to_instance(src, *install.sha256_file(src), instance)
                        self.assertEqual(errors.getvalue(), "")
                        folder = io_mods / result["backup"].name
                        digest = hashlib.sha256(previous).hexdigest().upper()
                        backup = folder / (active.name + "." + digest + ".bak")
                        self.assertEqual(len(str(mods / folder.name / backup.name)), limit)
                        self.assertEqual(backup.read_bytes(), previous)
                        # Distinct increasing timestamps ensure deterministic rotation.
                        os.utime(folder, (100 + i, 100 + i))
                        retained.append(folder)
                        active, previous = result["dest"], src.read_bytes()
                        self.assertEqual(active.read_bytes(), previous)
                        self.assertEqual(list(mods.glob("*.jar")), [active])
                    self.assertEqual(set(io_mods.glob(".clienttweaks-install-*")), {legacy, *retained[-3:]})
                    self.assertEqual(legacy_backup.read_bytes(), legacy_data)

    @unittest.skipUnless(os.name == "nt", "Windows extended-length paths")
    def test_long_path_install_failure_preserves_active_and_backup(self):
        parent = Path(__file__).resolve().parent
        with _ordinary_install_temp(parent) as base:
            old_name = "GTNH-ClientTweaks-old.jar"
            example = base / "x" / ".minecraft" / "mods" / ".clienttweaks-install-12345678" / (old_name + "." + "A" * 64 + ".bak")
            _, mods = _make_instance(base, "x" * (290 - len(str(example)) + 1))
            old = mods / old_name
            old_data = _write_jar(old)
            incoming = base / "GTNH-ClientTweaks-new.jar"
            new_data = _write_jar(incoming)
            instance = install.discover_instances(base)[0]
            io_mods = _fixture_io_path(mods)
            publish = install.os.link

            def fail_staged(source, target):
                if source.name == "incoming.tmp":
                    raise PermissionError("blocked staged replacement")
                return publish(source, target)

            with patch.object(install.os, "link", fail_staged):
                with self.assertRaisesRegex(PermissionError, "blocked staged replacement"):
                    install.install_to_instance(incoming, *install.sha256_file(incoming), instance)
            self.assertEqual(list(mods.glob("*.jar")), [old])
            self.assertEqual(old.read_bytes(), old_data)
            raw_backup = next(io_mods.glob(".clienttweaks-install-*/*.bak"))
            self.assertEqual(raw_backup.name, old_name + ".bak")
            self.assertEqual(raw_backup.read_bytes(), old_data)
            self.assertEqual(len(str(mods / raw_backup.parent.name / raw_backup.with_suffix("." + "A" * 64 + ".bak").name)), 290)

            def fail_rename(source, target):
                raise PermissionError("blocked verified backup rename")

            with patch.object(Path, "rename", fail_rename), redirect_stderr(io.StringIO()) as errors:
                result = install.install_to_instance(incoming, *install.sha256_file(incoming), instance)
            self.assertIn("backup cleanup skipped", errors.getvalue())
            self.assertEqual(list(mods.glob("*.jar")), [result["dest"]])
            self.assertEqual(result["dest"].read_bytes(), new_data)
            self.assertEqual(raw_backup.read_bytes(), old_data)
            new_backup = io_mods / result["backup"].name / (old_name + ".bak")
            self.assertEqual(new_backup.read_bytes(), old_data)

    def test_staging_aborts_if_old_jar_changes_in_place(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            _, mods = _make_instance(base / "insts", "Fake")
            old = mods / "GTNH-ClientTweaks-old.jar"
            _write_jar(old)
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            instance = install.discover_instances(base / "insts")[0]
            with self.assertRaisesRegex(RuntimeError, "changed during staging"):
                install.install_to_instance(src, *install.sha256_file(src), instance,
                                            before_replace=lambda _: old.write_bytes(b"manual replacement"))
            self.assertEqual(list(mods.iterdir()), [old])
            self.assertEqual(old.read_bytes(), b"manual replacement")

    def test_updater_backups_do_not_block_install_and_are_preserved(self):
        # Windows sandbox TEMP paths can leave too little room for a rollback digest.
        with tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent) as tmp:
            base = Path(tmp)
            old = "GTNH-ClientTweaks-old.jar"
            backup_data = b"verified prior version"
            digest = hashlib.sha256(backup_data).hexdigest()
            backups = (old + "." + digest + ".rollback", old + ".old")
            _, mods = _make_instance(base / "insts", "Fake", jars=(old,))
            for name in backups:
                (mods / name).write_bytes(backup_data)
            instance = install.discover_instances(base / "insts")[0]
            self.assertEqual(instance["existing"], [old])
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            args = (src, *install.sha256_file(src), instance)
            pending = mods / (src.name + ".pending")
            pending.write_bytes(b"update in progress")
            with self.assertRaisesRegex(ValueError, "Unexpected ClientTweaks"):
                install.install_to_instance(*args)
            pending.unlink()
            install.install_to_instance(*args)
            self.assertEqual(list(mods.glob("*.jar")), [mods / src.name])
            for name in backups:
                self.assertEqual((mods / name).read_bytes(), backup_data)


    def test_rejects_invalid_jar_without_touching_old(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            old = "GTNH-ClientTweaks-old.jar"
            _, mods = _make_instance(base / "insts", "Fake", jars=(old,))
            instance = install.discover_instances(base / "insts")[0]
            src = base / "GTNH-ClientTweaks-new.jar"
            src.write_bytes(b"not a JAR")
            with self.assertRaisesRegex(ValueError, "Invalid ClientTweaks JAR"):
                install.install_to_instance(src, *install.sha256_file(src), instance)
            self.assertEqual(list(mods.iterdir()), [mods / old])

    def test_failed_publish_restores_original_name_and_identity(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            old = "GTNH-ClientTweaks-old.jar"
            _, mods = _make_instance(base / "insts", "Fake", jars=(old,))
            instance = install.discover_instances(base / "insts")[0]
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            args = (src, *install.sha256_file(src), instance)
            prior_identity = (mods / old).stat().st_ino
            publish = install.os.link

            def fail_staged(source, target):
                if source.name == "incoming.tmp":
                    self.assertEqual(list(mods.glob("*.jar")), [])
                    raise PermissionError("blocked staged replacement")
                return publish(source, target)

            with patch.object(install.os, "link", fail_staged):
                with self.assertRaisesRegex(PermissionError, "blocked staged replacement"):
                    install.install_to_instance(*args)
            self.assertEqual(list(mods.glob("*.jar")), [mods / old])
            self.assertEqual((mods / old).read_bytes(), b"old-jar:" + old.encode())
            self.assertEqual((mods / old).stat().st_ino, prior_identity)
            self.assertEqual(len(list(mods.glob(".clienttweaks-install-*/*.bak"))), 1)

    def test_independent_process_publication_and_rollback_races(self):
        # Hook only the timing; the competing process and every file operation
        # are real. Keep a separate name for the competitor's exact file identity.
        for case in ("publish", "rollback", "late_rollback", "acquire"):
            for old_kind in ("fresh", "same_name", "different_name"):
                if case == "acquire" and old_kind == "fresh":
                    continue
                for same_content in (False, True):
                    with self.subTest(case=case, old=old_kind, same_content=same_content):
                        with _ordinary_install_temp() as base:
                            _, mods = _make_instance(base / "insts", "Fake")
                            src = base / "GTNH-ClientTweaks-new.jar"
                            payload = _write_jar(src)
                            dest = mods / src.name
                            old = dest if old_kind == "same_name" else mods / "GTNH-ClientTweaks-old.jar"
                            old_data = b"old bytes"
                            if old_kind != "fresh":
                                _fixture_io_path(old).write_bytes(old_data)
                            foreign = base / "competing"
                            foreign_bytes = (old_data if case == "acquire" else payload) if same_content else b"foreign bytes"
                            _fixture_io_path(foreign).write_bytes(foreign_bytes)
                            proof = base / "identity"
                            os.link(_fixture_io_path(foreign), _fixture_io_path(proof))

                            def compete(target):
                                subprocess.run([sys.executable, "-c",
                                                "import os,sys; os.replace(sys.argv[1],sys.argv[2])",
                                                str(_fixture_io_path(foreign)), str(target)], check=True)

                            real_link, real_rename = os.link, os.rename

                            def link(source, target, *args, **kwargs):
                                if Path(source).name != "incoming.tmp":
                                    return real_link(source, target, *args, **kwargs)
                                if case == "publish":
                                    compete(target)
                                result = real_link(source, target, *args, **kwargs)
                                if case == "rollback":
                                    compete(target)
                                if case == "late_rollback":
                                    # Force failed final verification, then replace
                                    # the actual target only at rollback acquisition.
                                    _fixture_io_path(mods / "GTNH-ClientTweaks-conflict.jar").write_bytes(b"conflict")
                                return result

                            def rename(source, target, *args, **kwargs):
                                if ((case == "late_rollback" and Path(target).name == "rejected.held")
                                        or (case == "acquire" and Path(target).name == "original.held")):
                                    compete(source)
                                return real_rename(source, target, *args, **kwargs)

                            instance = {"name": "Fake", "mods_dir": mods}
                            with patch.object(install.os, "link", link), patch.object(install.os, "rename", rename):
                                with self.assertRaises((OSError, RuntimeError)):
                                    install.install_to_instance(src, *install.sha256_file(src), instance)
                            protected = old if case == "acquire" else dest
                            self.assertTrue(_fixture_io_path(protected).samefile(_fixture_io_path(proof)))
                            self.assertEqual(_fixture_io_path(protected).read_bytes(), foreign_bytes)
                            if old_kind != "fresh":
                                backups = list(_fixture_io_path(mods).glob(".clienttweaks-install-*/*.bak"))
                                self.assertEqual(len(backups), 1)
                                self.assertEqual(backups[0].read_bytes(), old_data)

    def test_second_competitor_during_foreign_restoration(self):
        with _ordinary_install_temp() as base:
            _, mods = _make_instance(base / "insts", "Fake")
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            dest = mods / src.name
            first, second = base / "first", base / "second"
            _fixture_io_path(first).write_bytes(b"first process")
            _fixture_io_path(second).write_bytes(b"second process")
            first_id = _fixture_io_path(first).stat().st_ino
            second_id = _fixture_io_path(second).stat().st_ino
            real_link = os.link

            def link(source, target, *args, **kwargs):
                result = real_link(source, target, *args, **kwargs)
                competing = {"incoming.tmp": first, "rejected.held": second}.get(Path(source).name)
                if competing is not None:
                    subprocess.run([sys.executable, "-c",
                                    "import os,sys; os.replace(sys.argv[1],sys.argv[2])",
                                    str(_fixture_io_path(competing)), str(target)], check=True)
                return result

            with patch.object(install.os, "link", link), self.assertRaisesRegex(RuntimeError, "automatic recovery stopped"):
                install.install_to_instance(src, *install.sha256_file(src), {"mods_dir": mods})
            self.assertEqual(_fixture_io_path(dest).read_bytes(), b"second process")
            self.assertEqual(_fixture_io_path(dest).stat().st_ino, second_id)
            held = next(_fixture_io_path(mods).glob(".clienttweaks-install-*/rejected.held"))
            self.assertEqual(held.read_bytes(), b"first process")
            self.assertEqual(held.stat().st_ino, first_id)

    def test_process_interruption_keeps_manual_recovery(self):
        with _ordinary_install_temp() as base:
            _, mods = _make_instance(base / "insts", "Fake")
            old = mods / "GTNH-ClientTweaks-old.jar"
            old_bytes = _write_jar(old)
            old_identity = _fixture_io_path(old).stat().st_ino
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            # Abrupt process exit after private acquisition, before publish.
            # No Python finally/exception recovery runs.
            program = """import os, sys
from pathlib import Path
import install
link = os.link
def halt(source, target, *a, **kw):
    if Path(source).name == 'incoming.tmp':
        os._exit(73)
    return link(source, target, *a, **kw)
install.os.link = halt
jar = Path(sys.argv[1])
install.install_to_instance(jar, *install.sha256_file(jar), {'mods_dir': Path(sys.argv[2])})
"""
            proc = subprocess.run([sys.executable, "-c", program, str(src), str(mods)],
                                  cwd=Path(install.__file__).resolve().parent)
            self.assertEqual(proc.returncode, 73)
            self.assertEqual(list(_fixture_io_path(mods).glob("*.jar")), [])
            recovery = next(_fixture_io_path(mods).glob(".clienttweaks-install-*"))
            backup = recovery / (old.name + ".bak")
            held = recovery / "original.held"
            self.assertEqual(backup.read_bytes(), old_bytes)
            self.assertEqual(held.stat().st_ino, old_identity)
            # Manual recovery needs no game/updater code or replace operation.
            os.link(held, _fixture_io_path(old))
            self.assertEqual(_fixture_io_path(old).read_bytes(), old_bytes)
            self.assertEqual(_fixture_io_path(old).stat().st_ino, old_identity)

    @unittest.skipUnless(os.name == "nt", "Windows file sharing locks")
    def test_independent_process_holds_old_file(self):
        with _ordinary_install_temp() as base:
            _, mods = _make_instance(base / "insts", "Fake")
            old = mods / "GTNH-ClientTweaks-old.jar"
            original = _write_jar(old)
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            identity = _fixture_io_path(old).stat().st_ino
            # A real Windows open handle denies delete/rename sharing.
            with subprocess.Popen([sys.executable, "-c",
                                   "import sys; f=open(sys.argv[1], 'rb'); print('ready', flush=True); sys.stdin.readline(); f.close()",
                                   str(_fixture_io_path(old))], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as holder:
                try:
                    self.assertEqual(holder.stdout.readline().strip(), "ready")
                    with redirect_stderr(io.StringIO()), self.assertRaises(OSError):
                        install.install_to_instance(src, *install.sha256_file(src), {"mods_dir": mods})
                    self.assertEqual(_fixture_io_path(old).read_bytes(), original)
                    self.assertEqual(_fixture_io_path(old).stat().st_ino, identity)
                    self.assertFalse(_fixture_io_path(mods / src.name).exists())
                finally:
                    holder.communicate("\n", timeout=10)
            result = install.install_to_instance(src, *install.sha256_file(src), {"mods_dir": mods})
            self.assertEqual(install.sha256_file(result["dest"]), install.sha256_file(src))

    def test_duplicate_jars_are_left_untouched(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            olds = ("GTNH-ClientTweaks-old1.jar", "GTNH-ClientTweaks-old2.jar")
            _, mods = _make_instance(base / "insts", "Fake", jars=olds)
            instance = install.discover_instances(base / "insts")[0]
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            with self.assertRaisesRegex(ValueError, "Multiple ClientTweaks JARs"):
                install.install_to_instance(src, *install.sha256_file(src), instance)
            self.assertEqual(sorted(p.name for p in mods.iterdir()), list(olds))


    def test_main_rechecks_running_before_replacement(self):
        with _ordinary_install_temp() as tmp:
            base = Path(tmp)
            old = "GTNH-ClientTweaks-old.jar"
            inst, mods = _make_instance(base / "insts", "Fake", jars=(old,))
            src = base / "GTNH-ClientTweaks-new.jar"
            _write_jar(src)
            with patch.object(install, "ROOT", base), patch.object(
                    install, "list_java_processes",
                    side_effect=[[], [(222, f"java -Djava.library.path={inst.as_posix()}/natives")]]):
                with self.assertRaisesRegex(RuntimeError, "PID 222"):
                    install.main(["--instances-dir", str(base / "insts"), "--jar", str(src), "Fake"])
            self.assertEqual(list(mods.iterdir()), [mods / old])

    def test_explicit_artifact_selection_never_uses_implicit_old_dev(self):
        with _ordinary_install_temp() as tmp:
            root = Path(tmp).resolve()
            version = "2.9-0.3.0+dev14.abcdef0"
            (root / "mcmod.info").write_text(json.dumps([{"version": version}]), "utf8")
            (root / "build").mkdir()
            old = root / "build" / f"GTNH-ClientTweaks-{version}.jar"
            old.write_bytes(b"frozen")
            with self.assertRaisesRegex(ValueError, "exact"):
                install.resolve_jar(root)
            self.assertEqual(install.resolve_jar(root, jar_arg=str(old)), old)
            with self.assertRaisesRegex(ValueError, "does not exist"):
                install.resolve_jar(root, jar_arg=str(root / "missing.jar"))
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                install.build_parser().parse_args(["--build", "--jar", str(old)])
            self.assertEqual(old.read_bytes(), b"frozen")

    def test_no_artifact_stops_before_instance_discovery(self):
        with patch.object(install, "resolve_instances_dir") as discover:
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                install.main(["293"])
            discover.assert_not_called()

    def test_main_blocks_when_running_and_list_works(self):
        with _ordinary_install_temp() as tmp:
            root = Path(tmp)
            insts = root / "instances"
            d290, mods290 = _make_instance(
                insts,
                "GT_New_Horizons_2.9.0_Java_17-26",
                "GTNH290",
                jars=("GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar",),
            )
            d293, mods293 = _make_instance(
                insts,
                "GT_New_Horizons_2.9.3_Java_17-26",
                "GTNH293",
                jars=("GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar",),
            )
            (root / "mcmod.info").write_text(
                json.dumps([{"version": "2.9-0.3.0+dev14.abcdef0"}]), encoding="utf-8"
            )
            (root / "build").mkdir()
            (root / "build" / "GTNH-ClientTweaks-2.9-0.3.0+dev14.abcdef0.jar").write_bytes(b"dev14")
            (root / "build.local.json").write_text(
                json.dumps({"GTNH_INSTANCES": str(insts)}), encoding="utf-8"
            )

            procs = [(5555, f"javaw -Djava.library.path={d293.as_posix()}/natives")]
            with patch.object(install, "ROOT", root), patch.object(
                install, "list_java_processes", return_value=procs
            ):
                buf = io.StringIO()
                with redirect_stdout(buf):
                    rc_list = install.main(["--list"])
                self.assertEqual(rc_list, 0)
                out = buf.getvalue()
                self.assertIn("GTNH293", out)
                self.assertIn("RUNNING pid=5555", out)
                self.assertIn("GTNH290", out)
                self.assertIn("stopped", out)

                with redirect_stderr(io.StringIO()) as errors:
                    rc_blocked = install.main(["290", "293", "--jar", str(root / "build" / "GTNH-ClientTweaks-2.9-0.3.0+dev14.abcdef0.jar")])
                self.assertIn("running", errors.getvalue())
                self.assertEqual(rc_blocked, 1)
                self.assertTrue(_fixture_io_path(mods290 / "GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar").is_file())
                self.assertFalse(_fixture_io_path(mods290 / "GTNH-ClientTweaks-2.9-0.3.0+dev14.abcdef0.jar").exists())
                self.assertTrue(_fixture_io_path(mods293 / "GTNH-ClientTweaks-2.9-0.3.0+dev13.abcdef0.jar").is_file())


    def test_native_build_installs_current_verified_bytes_and_preserves_old_on_failure(self):
        from tools import gradle_bootstrap
        with _ordinary_install_temp() as tmp:
            root = tmp.resolve()
            version = "2.9-0.4.1-beta3"
            effective = version + "+stage2+dev.config-editor.15.abcdef0.dirty"
            meta = [{"version":version, "modid":"gtnhclienttweaks", "flag":True}]
            (root / "mcmod.info").write_text(json.dumps(meta), encoding="utf8")
            inst, mods = _make_instance(root / "instances", "Synthetic")
            active = mods / ("GTNH-ClientTweaks-" + effective + ".jar")
            payload = [b"first"]
            def produced(root, *args, result, **kwargs):
                jar = result / active.name
                with zipfile.ZipFile(jar, "w") as z:
                    z.writestr("META-INF/MANIFEST.MF", "FMLCorePlugin: gtnhclienttweaks.Plugin\nImplementation-Version: " + effective[:48] + "\r\n " + effective[48:] + "\n")
                    z.writestr("mcmod.info", json.dumps([dict(meta[0], version=effective)]))
                    for name in ("Plugin","ClientTweaks"):
                        z.writestr("gtnhclienttweaks/" + name + ".class", bytes.fromhex("cafebabe"))
                    z.writestr("fixture", payload[0])
                (result / (jar.stem + ".sha256")).write_text(hashlib.sha256(jar.read_bytes()).hexdigest(), encoding="ascii")
            args = ["--instances-dir", str(root / "instances"), "--build", "Synthetic"]
            with patch("tools.version.internal_version", return_value=effective), \
                    patch.object(install, "ROOT", root), patch.object(install, "list_java_processes", return_value=[]):
                with patch.object(gradle_bootstrap, "local_gradle", side_effect=produced), redirect_stdout(io.StringIO()):
                    self.assertEqual(install.main(args), 0)
                original = active.read_bytes()
                payload[0] = b"second"
                with patch.object(gradle_bootstrap, "local_gradle", side_effect=ValueError("build failed")):
                    with self.assertRaisesRegex(ValueError, "build failed"):
                        install.main(args)
                self.assertEqual(active.read_bytes(), original)
                with patch.object(gradle_bootstrap, "local_gradle", side_effect=produced), redirect_stdout(io.StringIO()):
                    self.assertEqual(install.main(args), 0)
                latest = active.read_bytes()
                self.assertNotEqual(latest, original)
                payload[0] = b"third"
                build = install._build_artifact
                def replaced_after_check(root):
                    verified = build(root)
                    payload[0] = b"independent replacement"
                    produced(root, result=verified[0].parent)
                    return verified
                with patch.object(gradle_bootstrap, "local_gradle", side_effect=produced), \
                        patch.object(install, "_build_artifact", side_effect=replaced_after_check), \
                        redirect_stderr(io.StringIO()), self.assertRaisesRegex(RuntimeError, "Staged JAR SHA-256 mismatch"):
                    install.main(args)
                self.assertEqual(active.read_bytes(), latest)
                self.assertEqual(list(mods.glob("*.jar")), [active])


if __name__ == "__main__":
    unittest.main()
