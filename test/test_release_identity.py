import unittest
from urllib.parse import quote

from tools.release_identity import ORIGIN, identity_from_item, identity_from_tag, release_identity


class ReleaseIdentityTests(unittest.TestCase):
    def test_two_exact_identities(self):
        for version, suffix in (("2.9-0.4.1", "stable"), ("2.9-0.4.1-beta3", "beta3"),
                                ("2.9-0.4.2-pre1", "pre1"), ("2.9-0.4.2-preview1", "preview1"), ("2.9.3-1.2.3-rc2", "rc2")):
            with self.subTest(version=version):
                track, base, *_ = version.split("-")
                flat = release_identity(version)
                layered = release_identity(version, layered=True)
                self.assertEqual(flat.tag, "v" + version)
                self.assertEqual(flat.release_url, ORIGIN + "/releases/tag/v" + version)
                self.assertEqual(flat.download_url, ORIGIN + "/releases/download/v" + version +
                                 "/GTNH-ClientTweaks-" + version + ".jar")
                self.assertEqual(layered.tag, track + "/v" + base + "/" + suffix)
                self.assertEqual(flat.file_name, layered.file_name)
                self.assertEqual(flat.alternate_tag, layered.tag)
                self.assertEqual(layered.alternate_tag, flat.tag)
                for identity in (flat, layered):
                    self.assertEqual(identity_from_tag(version, identity.tag), identity)
                    item = dict(version=version, fileName=identity.file_name, releaseUrl=identity.release_url,
                                downloadUrl=identity.download_url)
                    self.assertEqual(identity_from_item(item), identity)
                    item["releaseUrl"] = ORIGIN + "/releases/tag/" + quote(identity.tag, safe="")
                    item["downloadUrl"] = ORIGIN + "/releases/download/" + quote(identity.tag, safe="") + "/" + identity.file_name
                    self.assertEqual(identity_from_item(item), identity)

    def test_preview_spelling_conflicts_but_urls_stay_exact(self):
        for spelling in ("pre", "preview"):
            version = "2.9-0.4.2-" + spelling + "1"
            other = "preview" if spelling == "pre" else "pre"
            for layered in (False, True):
                identity = release_identity(version, layered=layered)
                self.assertIn("v2.9-0.4.2-" + other + "1", identity.tag_patterns())
                self.assertIn("2.9/v0.4.2/" + other + "1", identity.tag_patterns())
                self.assertNotEqual(identity, release_identity("2.9-0.4.2-" + other + "1", layered=layered))

    def test_wrong_identity_or_url_never_becomes_a_tag(self):
        version = "2.9-0.4.1-beta3"
        flat, layered = release_identity(version), release_identity(version, layered=True)
        for tag in (layered.tag + "-history", "2.9/v0.4.1", "wrong", None):
            with self.assertRaises(ValueError):
                identity_from_tag(version, tag)
        for version in ("2.9-0.4.1-beta3-dev1", "2.9-0.4.2-pre1-dev1", "0.4.1", "2.9-0.4.1-pre0"):
            with self.assertRaises(ValueError):
                release_identity(version)
        item = dict(version=flat.version, fileName=flat.file_name, releaseUrl=flat.release_url,
                    downloadUrl=flat.download_url)
        for changes in (
            dict(releaseUrl=layered.release_url),
            dict(downloadUrl=flat.download_url + "?download=1"),
            dict(downloadUrl=flat.download_url + "#asset"),
            dict(downloadUrl=flat.download_url.replace("github.com", "example.invalid")),
            dict(downloadUrl=flat.download_url.replace(flat.file_name, "other.jar")),
            dict(fileName="other.jar"),
            dict(releaseUrl=flat.release_url.replace("v2.9", "%762.9")),
        ):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                identity_from_item(dict(item, **changes))
