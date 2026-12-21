import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from tools import packs


class PackTests(unittest.TestCase):
    def test_checked_in_catalog(self):
        data = json.loads(packs.OUTPUT.read_text(encoding="utf8"))
        packs.validate(data)
        data["versions"].pop()
        with self.assertRaises(ValueError):
            packs.validate(data)

    def test_partial_input(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / f"GT_New_Horizons_{packs.versions()[0]}_Java_17-26.zip").touch()
            with self.assertRaisesRegex(ValueError, "Missing official"):
                packs.generate(Path(tmp))

    def test_native_sections_and_lists(self):
        text = "client {\n a {\n S:skip <\n B:hidden=true\n >\n B:flag=false\n }\n}"
        self.assertEqual(dict(packs.forge_defaults(text)), {"client.a.B:flag": "false"})

    def test_multiline_mcmod_info(self):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as jar:
            jar.writestr("mcmod.info", '[{"modid":"IronChest","description":"line1\n\tline2"}]')
        self.assertEqual(packs.identities(buf.getvalue()), ["IronChest"])

    def test_forge_cfg_entries(self):
        sample = (
            "\ufeff# header\n"
            "pollution {\n"
            '    B:"Activate Pollution"=true\n'
            "}\n"
            '"alchemy potion blacklist" {\n'
            '    B:"Fire Resistance"=false\n'
            "    S:skip <\n"
            "        entry\n"
            "    >\n"
            "}\n"
        )
        self.assertEqual(packs.forge_cfg_entries(sample), {
            'pollution.B:"Activate Pollution"': "true",
            'alchemy potion blacklist.B:"Fire Resistance"': "false",
        })
        self.assertFalse(packs.forge_cfg_entries('[{"aspect":"aer"}]'))
        self.assertIsNone(packs.forge_cfg_entries("general {\n B:open=true\n"))

    def test_checked_in_cfg_catalog(self):
        cfg = packs.load_cfgs()
        packs.validate_cfgs(cfg)
        self.assertIn("config/GregTech/Pollution.cfg", cfg["files"])
        self.assertNotIn("config/defaultserverlist.cfg", cfg["files"])
        cfg["versions"].pop()
        with self.assertRaises(ValueError):
            packs.validate_cfgs(cfg)
