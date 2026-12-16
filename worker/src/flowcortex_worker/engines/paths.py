"""Path confinement shared by the engine children."""

from __future__ import annotations

from pathlib import Path

MODEL_ROOT = Path("/app/models")


def confine(path: Path, *roots: Path) -> Path:
    """`path` resolved (symlinks followed) and proven to lie inside one of `roots`."""
    if ".." in path.parts:
        raise ValueError(f"{str(path)!r} must not contain '..'")
    resolved = path.resolve()
    if not any(resolved.is_relative_to(root.resolve()) for root in roots):
        raise ValueError(f"{str(path)!r} lies outside the allowed directories")
    return resolved
