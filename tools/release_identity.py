"""Map a non-dev release version to its exact tag and public artifact locations."""

from dataclasses import dataclass
from urllib.parse import quote

from tools.version import parse_version

REPO = "Embrise/GTNH-ClientTweaks"
ORIGIN = "https://github.com/" + REPO


@dataclass(frozen=True)
class ReleaseIdentity:
    version: str
    tag: str
    alternate_tag: str
    file_name: str

    @property
    def layered(self):
        return "/" in self.tag

    @property
    def release_url(self):
        return ORIGIN + "/releases/tag/" + self.tag

    @property
    def download_url(self):
        return ORIGIN + "/releases/download/" + self.tag + "/" + self.file_name

    def matches_release_url(self, url):
        return url in (self.release_url, ORIGIN + "/releases/tag/" + quote(self.tag, safe=""))

    def matches_download_url(self, url):
        return url in (self.download_url,
                       ORIGIN + "/releases/download/" + quote(self.tag, safe="") + "/" + self.file_name)

    def tag_patterns(self):
        # Exact selected/alternate names plus Git's file/directory ref conflicts.
        parts = self.tag.split("/")
        parents = ["/".join(parts[:i]) for i in range(1, len(parts))]
        # Preserve both public spellings as distinct physical identities with
        # one ordering identity: either spelling blocks another publication.
        track, base, channel, _ = parse_version(self.version, allow_dev=False)
        alias = ()
        if channel in ("pre", "preview"):
            phase = self.version.split("-", 2)[2]
            other = ("preview" if channel == "pre" else "pre") + phase[len(channel):]
            alias = ("v" + track + "-" + base + "-" + other, track + "/v" + base + "/" + other)
        return (self.tag, self.alternate_tag, *alias, *parents, self.tag + "/*")


def release_identity(version, *, layered=False):
    parsed = parse_version(version, allow_dev=False)
    if not parsed:
        raise ValueError("Expected a non-dev version for release identity")
    track, base, channel, _ = parsed
    phase = "stable" if channel == "stable" else version.split("-", 2)[2]
    flat = "v" + version
    nested = track + "/v" + base + "/" + phase
    return ReleaseIdentity(version, nested if layered else flat, flat if layered else nested,
                           "GTNH-ClientTweaks-" + version + ".jar")


def identity_from_tag(version, tag):
    for layered in (False, True):
        identity = release_identity(version, layered=layered)
        if tag == identity.tag:
            return identity
    raise ValueError("Release tag differs from the supported identity for this version")


def identity_from_item(item):
    """Identify only our two exact URL/name pairs, never trust arbitrary URLs as refs."""
    for layered in (False, True):
        identity = release_identity(item["version"], layered=layered)
        if (item.get("fileName") == identity.file_name and identity.matches_release_url(item.get("releaseUrl"))
                and identity.matches_download_url(item.get("downloadUrl"))):
            return identity
    raise ValueError("Manifest URLs do not match a supported release identity")
