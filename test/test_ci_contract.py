"""Static contract only: does not execute Actions or prove the runner is provisioned."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class CIContractTests(unittest.TestCase):
    def test_existing_checks_retained(self):
        s = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        for key in ("privacy", "sources", "python", "java-core"):
            self.assertRegex(s, rf"(?m)^  {key}:$")
        for cmd in ("tools/privacy_check.py history", "build.py --check-sources",
                    'unittest discover -s test -p "test_*.py"', "build.py --check-java"):
            self.assertIn(cmd, s)

    def test_local_candidate_keeps_product_verification(self):
        # Product verification remains an executable local entry.
        s = (ROOT / "build.gradle").read_text("utf8")
        for task in ("verifyFullProduct", "verifyProduct", "fullVerification"):
            self.assertIn(task, s)


if __name__ == "__main__":
    unittest.main()
