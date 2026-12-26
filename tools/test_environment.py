"""One owned workspace per automated verification; never discover launcher instances."""
from contextlib import contextmanager
import os
from pathlib import Path
from tempfile import TemporaryDirectory


@contextmanager
def sandbox(root, purpose):
    root = Path(root).resolve()
    candidate = root / "build" / "gradle-4a" / "project"
    # Candidate entry uses its own verification area, not the old A build/sandbox.
    if os.environ.get("CLIENTTWEAKS_TEST_SANDBOX") == str(candidate / "sandbox"):
        marker = candidate / ".owner"
        if not marker.is_file() or marker.is_symlink() or marker.resolve() != marker or marker.read_bytes() != b"GTNH-ClientTweaks Gradle 4A output v1\n":
            raise ValueError("Gradle candidate verification directory is not owned")
        base = candidate / "sandbox"
        paths = (root / "build", root / "build" / "gradle-4a", candidate, base)
    else:
        base = root / "build" / "sandbox"
        paths = (root / "build", base)
    for folder in paths:
        # Refuse existing links/reparse paths instead of writing outside the project.
        if folder.is_symlink() or folder.resolve() != folder:
            raise ValueError(f"Verification directory is not a plain project path: {folder.name}")
        folder.mkdir(exist_ok=True)
    with TemporaryDirectory(prefix=purpose + "-", dir=base) as directory:
        yield Path(directory)


def isolated_env(work, env=None):
    """Only test children lose external GTNH configuration; the caller is unchanged."""
    source = os.environ if env is None else env
    clean = {k: v for k, v in source.items()
             if not k.upper().startswith("GTNH_")
             and k.upper() not in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS",
                                   "APPDATA", "PRISMLAUNCHER_DATA_DIR", "MULTIMC_DATA_DIR", "XDG_DATA_HOME")}
    clean.update(TEMP=str(work), TMP=str(work), TMPDIR=str(work))
    return clean
