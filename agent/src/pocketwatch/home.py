"""Where the agent keeps its state, and how that state is kept private.

Everything (certificate, token, devices, actions, pair.png, paired marker) lives in one folder: the
PW_HOME environment variable if set (tests, side-by-side runs), else ~/.pocketwatch.
"""
import os
import subprocess
from pathlib import Path


def home() -> Path:
    override = os.environ.get("PW_HOME")
    return Path(override) if override else Path.home() / ".pocketwatch"


def state_file(name: str) -> Path:
    return home() / name


def restrict(path: Path):
    """Limit a file or folder to the current user (Windows ACL; chmod elsewhere)."""
    if os.name == "nt":
        subprocess.run(
            ["icacls", str(path), "/inheritance:r", "/grant:r", f"{os.environ.get('USERNAME', '')}:(F)"],
            capture_output=True, check=False,
        )
    else:
        os.chmod(path, 0o700 if path.is_dir() else 0o600)


def ensure_home() -> Path:
    folder = home()
    folder.mkdir(parents=True, exist_ok=True)
    restrict(folder)
    return folder
