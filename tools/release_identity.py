"""New public release identity and exact read-only historical manifest identity."""
from dataclasses import dataclass

from tools.version import release_tag, release_version_from_tag

REPO = "Embrise/GTNH-ClientTweaks"
ORIGIN = "https://github.com/" + REPO


@dataclass(frozen=True)
class ReleaseIdentity:
    version: str
    tag: str

    @property
    def file_name(self):
        return "GTNH-ClientTweaks-" + self.version + ".jar"

    @property
    def release_url(self):
        return ORIGIN + "/releases/tag/" + self.tag

    @property
    def download_url(self):
        return ORIGIN + "/releases/download/" + self.tag + "/" + self.file_name

    def tag_patterns(self):
        # The same version must not be issued again under a different tag name.
        return self.tag, self.tag + "/*", "v" + self.version


def release_identity(version):
    return ReleaseIdentity(version, release_tag(version))


def identity_from_item(item):
    # A published v1 entry is authoritative for that release's real address.
    prefix = ORIGIN + "/releases/tag/"
    url = item.get("releaseUrl")
    tag = url[len(prefix):] if isinstance(url, str) and url.startswith(prefix) else ""
    version = release_version_from_tag(tag)
    if version is None or version != item.get("version"):
        raise ValueError("Manifest URLs do not match the release identity")
    identity = ReleaseIdentity(version, tag)
    if (item.get("fileName") != identity.file_name or item.get("releaseUrl") != identity.release_url
            or item.get("downloadUrl") != identity.download_url):
        raise ValueError("Manifest URLs do not match the release identity")
    return identity
