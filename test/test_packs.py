import json
import tempfile
import unittest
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
