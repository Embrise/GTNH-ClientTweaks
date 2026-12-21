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
