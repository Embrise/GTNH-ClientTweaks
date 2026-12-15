"""Unit tests for install.py using temporary synthetic instances."""
import hashlib
import io
import json
from contextlib import redirect_stdout
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import install


def _make_instance(base, dir_name, display_name=None, mods_rel=".minecraft/mods", jars=()):
    inst_dir = Path(base) / dir_name
    mods_dir = inst_dir / mods_rel
    mods_dir.mkdir(parents=True, exist_ok=True)
    if display_name is not None:
        (inst_dir / "instance.cfg").write_text(
            f"[General]\nname={display_name}\n", encoding="utf-8"
        )
    for name in jars:
        (mods_dir / name).write_bytes(b"old-jar:" + name.encode("utf-8"))
    return inst_dir, mods_dir


class InstallTests(unittest.TestCase):
    def test_resolve_instances_dir_direct_and_asm_fallback(self):
        with tempfile.TemporaryDirectory() as tmp:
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

            fallback = install.resolve_instances_dir(
                root=root, env={}, settings={"GTNH_ASM": str(asm)}
            )
            self.assertEqual(fallback, instances)

            with self.assertRaises(ValueError):
                install.resolve_instances_dir(root=root, env={}, settings={})

    def test_discover_and_match_instances(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            _make_instance(
                base,
                "GT_New_Horizons_2.9.0_Java_17-26",
                "GTNH290",
                jars=("GTNH-ClientTweaks-2.9-0.3.0-dev13.jar",),
            )
            _make_instance(base, "GT_New_Horizons_2.9.3_Java_17-26", "GTNH293")
            (base / "not_an_instance").mkdir()

            found = install.discover_instances(base)
            self.assertEqual([i["name"] for i in found], ["GTNH290", "GTNH293"])
            self.assertEqual(found[0]["existing"], ["GTNH-ClientTweaks-2.9-0.3.0-dev13.jar"])

            self.assertEqual(install.match_instance(found, "293")["name"], "GTNH293")
            self.assertEqual(install.match_instance(found, "2.9.3")["name"], "GTNH293")
            self.assertEqual(install.match_instance(found, "gtnh293")["name"], "GTNH293")
            self.assertEqual(
                install.match_instance(found, "GT_New_Horizons_2.9.0_Java_17-26")["name"],
                "GTNH290",
            )

            with self.assertRaises(ValueError):
                install.match_instance(found, "GTNH")
            with self.assertRaises(ValueError):
                install.match_instance(found, "999")

    def test_find_running_pids(self):
        with tempfile.TemporaryDirectory() as tmp:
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
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            src_jar = base / "GTNH-ClientTweaks-2.9-0.3.0-dev14.jar"
            payload = b"fresh-mod-payload"
            src_jar.write_bytes(payload)
            expected_sha = hashlib.sha256(payload).hexdigest().upper()

            _, mods_fresh = _make_instance(base / "insts", "InstFresh", "GTNH290")
            _, mods_old = _make_instance(
                base / "insts",
                "InstOld",
                "GTNH293",
                jars=("GTNH-ClientTweaks-2.9-0.3.0-dev13.jar", "OtherMod-1.0.jar"),
            )
            _, mods_disabled = _make_instance(
                base / "insts",
                "InstDisabled",
                "GTNH292",
                jars=("GTNH-ClientTweaks-2.9-0.3.0-dev12.jar.disabled",),
            )
            instances = {i["name"]: i for i in install.discover_instances(base / "insts")}

            res_fresh = install.install_to_instance(src_jar, len(payload), expected_sha, instances["GTNH290"])
            self.assertEqual(res_fresh["removed"], [])
            self.assertEqual([p.name for p in mods_fresh.iterdir()], [src_jar.name])

            res_old = install.install_to_instance(src_jar, len(payload), expected_sha, instances["GTNH293"])
            self.assertEqual(res_old["removed"], ["GTNH-ClientTweaks-2.9-0.3.0-dev13.jar"])
            self.assertEqual(res_old["sha256"], expected_sha)
            self.assertEqual(
                sorted(p.name for p in mods_old.iterdir()),
                [src_jar.name, "OtherMod-1.0.jar"],
            )

            with self.assertRaises(ValueError):
                install.install_to_instance(src_jar, len(payload), expected_sha, instances["GTNH292"])
            self.assertTrue((mods_disabled / "GTNH-ClientTweaks-2.9-0.3.0-dev12.jar.disabled").is_file())

    def test_main_blocks_when_running_and_list_works(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            insts = root / "instances"
            d290, mods290 = _make_instance(
                insts,
                "GT_New_Horizons_2.9.0_Java_17-26",
                "GTNH290",
                jars=("GTNH-ClientTweaks-2.9-0.3.0-dev13.jar",),
            )
            d293, mods293 = _make_instance(
                insts,
                "GT_New_Horizons_2.9.3_Java_17-26",
                "GTNH293",
                jars=("GTNH-ClientTweaks-2.9-0.3.0-dev13.jar",),
            )
            (root / "mcmod.info").write_text(
                json.dumps([{"version": "2.9-0.3.0-dev14"}]), encoding="utf-8"
            )
            (root / "build").mkdir()
            (root / "build" / "GTNH-ClientTweaks-2.9-0.3.0-dev14.jar").write_bytes(b"dev14")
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

                rc_blocked = install.main(["290", "293"])
                self.assertEqual(rc_blocked, 1)
                self.assertTrue((mods290 / "GTNH-ClientTweaks-2.9-0.3.0-dev13.jar").is_file())
                self.assertFalse((mods290 / "GTNH-ClientTweaks-2.9-0.3.0-dev14.jar").exists())
                self.assertTrue((mods293 / "GTNH-ClientTweaks-2.9-0.3.0-dev13.jar").is_file())


if __name__ == "__main__":
    unittest.main()
