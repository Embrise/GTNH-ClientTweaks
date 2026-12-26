"""The current full ClientTweaks version syntax and same-track ordering."""
import re


def parse_version(value, *, allow_dev=True):
    """Return (track, base, channel, order), or None for unsupported syntax.

    The order excludes track and the development suffix; callers must first
    establish that two versions are on the same track, as before.
    """
    match = re.fullmatch(r"(\d+\.\d+(?:\.\d+)?)-(\d+\.\d+\.\d+)(?:-(beta|rc)([1-9]\d*))?(-dev[1-9]\d*)?",
                         value) if isinstance(value, str) else None
    if not match:
        return None
    track, base, stage, number, dev = match.groups()
    if dev and not allow_dev:
        return None
    rank = {None: 3, "beta": 1, "rc": 2}[stage]
    return track, base, "dev" if dev else stage or "stable", (*map(int, base.split(".")), rank, int(number or 0))
