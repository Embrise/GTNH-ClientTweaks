"""Static contract only: does not execute Actions or prove the runner is provisioned."""
from pathlib import Path
import re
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

    def test_manual_candidate_has_no_automatic_outbound_artifact(self):
        s = (ROOT / ".github/workflows/candidate-offline.yml").read_text(encoding="utf-8")
        # Avoid a third-party YAML dependency for the portable Python suite.
        # This explicitly tests the intended checked-in schema and safety guard,
        # not arbitrary YAML or real repository permissions.
        event_block = s.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertRegex(event_block, r"(?m)^  workflow_dispatch:$")
        self.assertNotRegex(event_block, r"(?m)^  (push|pull_request|pull_request_target|schedule):")
        self.assertEqual(event_block.count("default: false"), 2)
        self.assertIn("github.event_name == 'workflow_dispatch'", s)
        self.assertIn("github.ref == 'refs/heads/2.9'", s)
        self.assertIn("inputs.run_candidate == true", s)
        self.assertIn("vars.CT_GRADLE_APPROVED_COMMIT == github.sha", s)
        self.assertRegex(s, r"(?m)^  contents: read$")
        self.assertNotRegex(s, r"(?im)^\s+[\w-]+: write$")
        self.assertIn("persist-credentials: false", s)
        self.assertNotIn("JDK21_HOME", s)
        self.assertNotRegex(s, r"(?i)(?:actions/cache|upload-artifact|download-artifact|secrets\.|self-hosted)")
        self.assertNotRegex(s, r"(?im)^\s*run:.*\b(?:git push|gh release|curl|wget)\b")
        self.assertIn('gradle4a.py --seed-cache "$APPROVED_CACHE" --seed-wrapper "$APPROVED_WRAPPER"', s)
        self.assertIn("gradle4a.py build", s)
        self.assertIn('gradle4a.py fullVerification --pack-dir "$APPROVED_PACK_DIR"', s)
        self.assertIn('test -d "$APPROVED_PACK_DIR"', s)


if __name__ == "__main__":
    unittest.main()
