import unittest

from tools.release_identity import ORIGIN, identity_from_item, release_identity


class ReleaseIdentityTests(unittest.TestCase):
    def test_flat_identity(self):
        for version in ("2.9-0.4.1", "2.9-0.4.1-beta3", "2.9-0.4.2-preview1", "2.9.3-1.2.3-rc2"):
            with self.subTest(version=version):
                identity = release_identity(version)
                self.assertEqual(identity.tag, "v" + version)
                self.assertEqual(identity.tag_patterns(), ("v" + version, "v" + version + "/*"))
                self.assertEqual(identity.download_url, ORIGIN + "/releases/download/v" + version +
                                 "/GTNH-ClientTweaks-" + version + ".jar")
                item = dict(version=version, fileName=identity.file_name, releaseUrl=identity.release_url,
                            downloadUrl=identity.download_url)
                self.assertEqual(identity_from_item(item), identity)

    def test_invalid_identity_and_urls(self):
        for version in ("2.9-0.4.1-beta3-dev1", "2.9-0.4.2-pre1", "0.4.1", "2.9-0.4.1-preview0"):
            with self.assertRaises(ValueError):
                release_identity(version)
        flat = release_identity("2.9-0.4.1-beta3")
        item = dict(version=flat.version, fileName=flat.file_name, releaseUrl=flat.release_url,
                    downloadUrl=flat.download_url)
        for changes in (dict(releaseUrl=ORIGIN + "/releases/tag/2.9/v0.4.1/beta3"),
                        dict(downloadUrl=flat.download_url + "?download=1"),
                        dict(downloadUrl=flat.download_url + "#asset"),
                        dict(downloadUrl=flat.download_url.replace("github.com", "example.invalid")),
                        dict(fileName="other.jar"),
                        dict(releaseUrl=flat.release_url.replace("v2.9", "%762.9"))):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                identity_from_item(dict(item, **changes))
