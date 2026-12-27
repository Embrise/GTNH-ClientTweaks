"""ClientTweaks version syntax and same-track ordering."""

import re

PREVIEW_CHANNELS = ("pre", "preview", "beta", "rc")
_MAX_COMPONENT = 2**31 - 1
_VERSION = re.compile(
    r"(\d+\.\d+(?:\.\d+)?)-(\d+\.\d+\.\d+)(?:-(pre|preview|beta|rc)([1-9]\d*))?(?:-dev([1-9]\d*))?",
    re.ASCII,
)


def parse_version(value, *, allow_dev=True):
    """Return (track, base, channel, same-track order), or None if invalid.

    Development builds without a stage precede all previews. Within one
    stage/number, development builds precede its public release; an explicit
    release flag avoids conflating the largest dev number with the release.
    """
    if not isinstance(value, str) or len(value) > 100:
        return None
    match = _VERSION.fullmatch(value)
    if not match:
        return None
    track, base, stage, number, dev = match.groups()
    if dev and not allow_dev:
        return None
    base_parts = tuple(map(int, base.split(".")))
    number, dev_number = int(number or 0), int(dev or 0)
    if any(part > _MAX_COMPONENT for part in (*map(int, track.split(".")), *base_parts, number, dev_number)):
        return None
    rank = {"pre": 1, "preview": 1, "beta": 2, "rc": 3}.get(stage, 0 if dev else 4)
    return track, base, "dev" if dev else stage or "stable", (*base_parts, rank, number, int(not dev), dev_number)

def internal_version(version):
    parsed = parse_version(version)
    if parsed is None:
        raise ValueError("Invalid source machine version")
    effective = version if parsed[2] == "dev" else version + "-dev1"
    if parse_version(effective) is None:
        raise ValueError("Invalid derived internal version")
    return effective
