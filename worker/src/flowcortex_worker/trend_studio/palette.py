"""Role label colour palette and source-background tints."""

from __future__ import annotations

from collections.abc import Sequence

PALETTE: tuple[tuple[int, int, int], ...] = (
    (255, 255, 255),
    (40, 110, 255),
    (40, 200, 70),
    (255, 0, 0),
    (255, 0, 165),
    (245, 210, 0),
    (0, 0, 255),
    (235, 0, 255),
    (175, 5, 55),
    (120, 35, 130),
    (255, 155, 255),
    (100, 130, 0),
    (0, 240, 185),
    (170, 230, 0),
    (105, 15, 190),
    (0, 245, 0),
    (255, 105, 155),
    (0, 150, 255),
    (205, 65, 205),
    (170, 225, 110),
    (5, 140, 60),
    (0, 65, 160),
    (255, 85, 75),
    (165, 10, 100),
    (150, 115, 220),
    (255, 0, 105),
    (0, 70, 255),
    (170, 185, 10),
    (165, 100, 255),
    (255, 100, 0),
)

COLOUR_NAMES: tuple[str, ...] = (
    "white",
    "blue",
    "green",
    "red",
    "hot pink",
    "yellow",
    "deep blue",
    "magenta",
    "crimson",
    "purple",
    "light pink",
    "olive",
    "turquoise",
    "lime",
    "violet",
    "bright green",
    "rose",
    "sky blue",
    "orchid",
    "pale green",
    "dark green",
    "navy",
    "coral",
    "wine",
    "lavender",
    "raspberry",
    "cobalt",
    "chartreuse",
    "periwinkle",
    "orange",
)

MAX_ROLES = len(PALETTE)

SOURCE_TINTS: tuple[tuple[int, int, int], ...] = (
    (225, 225, 225),
    (185, 205, 230),
    (230, 205, 180),
)
SOURCE_TINT_NAMES: tuple[str, ...] = ("light grey", "light blue-grey", "light warm grey")

_COLOUR_BY_RGB: dict[tuple[int, int, int], str] = dict(
    zip(PALETTE, COLOUR_NAMES, strict=True)
)


def colour_name(rgb: Sequence[int]) -> str | None:
    """Return the English palette colour name for an exact RGB triple, or None."""
    if isinstance(rgb, (bytes, bytearray)) or len(rgb) != 3:
        return None
    if any(type(channel) is not int for channel in rgb):
        return None
    return _COLOUR_BY_RGB.get((rgb[0], rgb[1], rgb[2]))
