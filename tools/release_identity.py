"""Map a public version to its fixed flat Git tag and actual download identity."""
from dataclasses import dataclass

from tools.version import parse_version

REPO = "Embrise/GTNH-ClientTweaks"
ORIGIN = "https://github.com/" + REPO


@dataclass(frozen=True)
class ReleaseIdentity:
    version: str
    tag: str
    file_name: str

    @property
    def release_url(self):
        return ORIGIN + "/releases/tag/" + self.tag

    @property
    def download_url(self):
        return ORIGIN + "/releases/download/" + self.tag + "/" + self.file_name

    def matches_release_url(self, url):
        return url == self.release_url

    def matches_download_url(self, url):
        return url == self.download_url

    def tag_patterns(self):
        # A real Git file/directory ref conflict can block the selected flat tag.
        return self.tag, self.tag + "/*"


def release_identity(version):
    if not parse_version(version, allow_dev=False):
        raise ValueError("Expected a non-dev version for release identity")
    return ReleaseIdentity(version, "v" + version, "GTNH-ClientTweaks-" + version + ".jar")


def identity_from_item(item):
    identity = release_identity(item["version"])
    if (item.get("fileName") != identity.file_name or not identity.matches_release_url(item.get("releaseUrl"))
            or not identity.matches_download_url(item.get("downloadUrl"))):
        raise ValueError("Manifest URLs do not match the release identity")
    return identity
