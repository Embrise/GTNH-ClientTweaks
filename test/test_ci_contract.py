"""Static contract only: does not execute Actions or prove the runner is provisioned."""
from pathlib import Path
import unittest
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


class CIContractTests(unittest.TestCase):
    def test_existing_checks_retained(self):
        s = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        for key in ("privacy", "sources", "python", "java-core"):
            self.assertRegex(s, rf"(?m)^  {key}:$")
        for cmd in ("tools/privacy_check.py history", "-m tools.checks",
                    'unittest discover -s test -p "test_*.py"', "-m tools.java_checks"):
            self.assertIn(cmd, s)

    def test_direct_check_entrypoints(self):
        # No game or Gradle dependency: exercise the actual commands, rather than
        # only comparing strings in a workflow file.
        subprocess.run([sys.executable, "-B", "-m", "tools.checks"], cwd=ROOT, check=True)
        subprocess.run([sys.executable, "-B", "-m", "tools.java_checks", "--help"], cwd=ROOT, check=True)

    def test_local_candidate_keeps_product_verification(self):
        # Product verification remains an executable local entry.
        s = (ROOT / "build.gradle").read_text("utf8")
        for task in ("verifyFullProduct", "verifyProduct", "fullVerification"):
            self.assertIn(task, s)


if __name__ == "__main__":
    unittest.main()
