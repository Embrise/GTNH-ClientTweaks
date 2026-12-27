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
        self.assertIn("config/GregTech/Pollution.cfg", data["defaults"])
        self.assertIn('pollution.B:"Activate Pollution"', data["defaults"]["config/GregTech/Pollution.cfg"])
        self.assertIn("config/SpiceOfLife.cfg", data["defaults"])
        self.assertIn(" main .B:food.modifier.enabled", data["defaults"]["config/SpiceOfLife.cfg"])
        data["versions"].pop()
        with self.assertRaises(ValueError):
            packs.validate(data)

    def test_registered_key_defaults_require_explicit_evidence(self):
        data = json.loads(packs.OUTPUT.read_text(encoding="utf8"))
        known = packs.registered_key_defaults(["2.9.0", "2.9.3", "2.9.999"])
        self.assertEqual(known["key_key.openCompendium"], {"2.9.0": "25", "2.9.3": "0"})
        self.assertTrue(all("2.9.999" not in values for values in known.values()))
        data["defaults"]["options.txt"]["key_key.openCompendium"] = "25"
        with self.assertRaisesRegex(ValueError, "registration key defaults"):
            packs.validate(data)
        self.assertEqual({}, packs.registered_key_defaults(["2.9.999"]))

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
            '" main " {\n'
            "    B:food.modifier.enabled=true\n"
            "    S:skip <\n"
            "        entry\n"
            "    >\n"
            "}\n"
        )
        self.assertEqual(packs.forge_cfg_entries(sample), {
            'pollution.B:"Activate Pollution"': "true",
            " main .B:food.modifier.enabled": "true",
        })
        self.assertFalse(packs.forge_cfg_entries('[{"aspect":"aer"}]'))
        self.assertIsNone(packs.forge_cfg_entries("general {\n B:open=true\n"))
