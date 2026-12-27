"""Keep CI check capabilities connected to executable local entrypoints; not hosted CI evidence."""
from pathlib import Path
import unittest
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


class CIContractTests(unittest.TestCase):
    def test_existing_checks_retained(self):
        s = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        for cmd in ("tools/privacy_check.py history", "-m tools.checks",
                    'unittest discover -s test -p "test_*.py"', "-m tools.java_checks"):
            self.assertIn(cmd, s)

    def test_direct_check_entrypoints(self):
        # No game or Gradle dependency: exercise the actual commands, rather than
        # only comparing strings in a workflow file.
        subprocess.run([sys.executable, "-B", "-m", "tools.checks"], cwd=ROOT, check=True)
        subprocess.run([sys.executable, "-B", "-m", "tools.java_checks", "--help"], cwd=ROOT, check=True)



if __name__ == "__main__":
    unittest.main()
