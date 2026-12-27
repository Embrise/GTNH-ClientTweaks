"""Guard the migration dependency direction without loading Minecraft."""
from graphlib import TopologicalSorter
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1] / "src"
MIGRATION = ROOT / "gtnhclienttweaks" / "migration"
NON_CODE = re.compile(r'"(?:\\.|[^"\\])*"|//[^\n]*|/\*.*?\*/', re.S)


class MigrationPackages(unittest.TestCase):
    def test_business_packages(self):
        edges = TopologicalSorter()
        files = list(MIGRATION.rglob("*.java"))
        self.assertTrue(files)
        owners = {".".join(f.relative_to(ROOT).with_suffix("").parts):
                  ".".join(f.parent.relative_to(ROOT).parts) for f in files}
        for file in files:
            package = ".".join(file.parent.relative_to(ROOT).parts)
            code = NON_CODE.sub("", file.read_text(encoding="utf-8"))
            self.assertIn(f"package {package};", code, file)
            self.assertNotRegex(code, r"\b(?:gtnhclienttweaks\.ui|net\.minecraft\.client|org\.lwjgl)\.", file)
            for target in re.findall(r"\bgtnhclienttweaks\.migration(?:\.[a-z]\w*)*\.(?:[A-Z]\w*|\*)", code):
                owner = target[:-2] if target.endswith(".*") else owners.get(target)
                if owner and owner != package:
                    edges.add(package, owner)
        tuple(edges.static_order())  # CycleError names the offending packages.

    def test_screen_does_not_open_or_write_payloads(self):
        for file in (ROOT / "gtnhclienttweaks/ui/migration").glob("*.java"):
            code = NON_CODE.sub("", file.read_text(encoding="utf-8"))
            self.assertNotRegex(code, r"\b(?:DataSource|Files|ArchiveWriter|ImportSession)\.", file)
            self.assertNotRegex(code, r"\bMigrationEngine\.execute(?:Import|Export)\b", file)


    def test_shared_controls_no_composed_pages(self):
        for file in (ROOT / "gtnhclienttweaks/ui/shared").glob("*.java"):
            code = NON_CODE.sub("", file.read_text(encoding="utf-8"))
            self.assertNotRegex(code, r"\bgtnhclienttweaks\.ui\.(?!shared\b)", file)
        for file in (ROOT / "gtnhclienttweaks/ui/migration").glob("*.java"):
            code = NON_CODE.sub("", file.read_text(encoding="utf-8"))
            self.assertNotRegex(code, r"\bgtnhclienttweaks\.ui\.(?!shared\b|migration\b)", file)
        for file in (ROOT / "gtnhclienttweaks/common").glob("*.java"):
            code = NON_CODE.sub("", file.read_text(encoding="utf-8"))
            self.assertNotRegex(code, r"\bimport (?:static )?gtnhclienttweaks\.(?!common\b)", file)
