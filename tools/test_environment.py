"""One owned workspace per automated verification; never discover launcher instances."""
from contextlib import contextmanager
import os
from pathlib import Path
from tempfile import TemporaryDirectory


@contextmanager
def sandbox(root, purpose):
    root = Path(root).resolve()
    base = root / "build" / "sandbox"
    for folder in (root / "build", base):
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
