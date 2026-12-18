#!/usr/bin/env python3
"""Generate ListenUpIcons.kt from Material Symbols Rounded SVGs.

Source: the Google material-design-icons repository (Apache-2.0), pinned at the commit below. Download
  symbols/web/<name>/materialsymbolsrounded/<name>_24px.svg        (FILL 0, outline)
  symbols/web/<name>/materialsymbolsrounded/<name>_fill1_24px.svg  (FILL 1, filled)
at that commit into a directory of their own (flat: <name>.svg, <name>_fill1.svg), then run:

  python3 -I tools/scripts/generate-listenup-icons.py <svg-dir> [<mapping>] [<output.kt>]

Pinned upstream commit: 10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7
Bumping it is a deliberate visual change. Stdlib only. A mapped name with no SVG, or an SVG with more
than one plain <path>, fails the run; nothing is guessed.

Most symbols at the pin draw on the 960-unit grid (viewBox "0 -960 960 960"); a few older ones (auto_awesome)
still draw on the 24-unit grid with no viewBox at all. Each glyph keeps its own grid; any other viewBox fails the run.
"""

import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
DEFAULT_MAPPING = REPO / "tools/scripts/listenup-icons.txt"
DEFAULT_OUTPUT = (
    REPO / "app/sharedUI/src/commonMain/kotlin/com/calypsan/listenup/client/design/icons/ListenUpIcons.kt"
)
PATH_RE = re.compile(r'<path\s+d="([^"]+)"\s*/>')
SVG_RE = re.compile(r"<svg\b[^>]*>")
SYMBOLS_GRID = 'viewBox="0 -960 960 960"'
WRAP = 100

HEADER = """\
// Generated -- do not edit. Run tools/scripts/generate-listenup-icons.py.
// Glyphs: Material Symbols Rounded, weight 400, grade 0, optical size 24 (Apache-2.0),
// Google material-design-icons @ 10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7.
package com.calypsan.listenup.client.design.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's glyphs, drawn from Material Symbols Rounded. `X` is the outline (FILL 0) and `XFilled` the filled
 * (FILL 1) form; directional glyphs mirror in right-to-left layouts.
 */
object ListenUpIcons {
"""

FOOTER = """\
}

private const val SYMBOLS_VIEWPORT = 960f

/** The 24-unit grid a few older symbols upstream still draw on, with no viewBox: already Compose's `0 0 24 24`. */
private const val LEGACY_VIEWPORT = 24f

/**
 * Symbols draw in a `0 -960 960 960` viewBox; the group shifts it into Compose's `0 0 960 960`. A glyph
 * [onLegacyGrid] draws on the older 24-unit grid instead, which needs no shift.
 */
private fun symbol(
    name: String,
    autoMirror: Boolean,
    pathData: String,
    onLegacyGrid: Boolean = false,
): ImageVector {
    val viewport = if (onLegacyGrid) LEGACY_VIEWPORT else SYMBOLS_VIEWPORT
    return ImageVector
        .Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = viewport,
            viewportHeight = viewport,
            autoMirror = autoMirror,
        ).apply {
            addGroup(translationY = if (onLegacyGrid) 0f else SYMBOLS_VIEWPORT)
            addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
            clearGroup()
        }.build()
}
"""


def wrap(d: str, seen: set[str]) -> list[str]:
    """Split path data into pieces of about WRAP characters; the pieces are concatenated, so any boundary is safe.

    The width shrinks until no piece repeats one already written, because detekt flags a repeated string literal
    and an outline and its filled sibling usually open with the same stretch of path.
    """
    for width in range(WRAP, WRAP - 40, -1):
        pieces = [d[i : i + width] for i in range(0, len(d), width)]
        if not seen.intersection(pieces) and len(set(pieces)) == len(pieces):
            break
    else:
        sys.exit("could not split path data without repeating a literal")
    seen.update(pieces)
    return pieces


def read_mapping(path: Path) -> list[tuple[str, str, int, bool]]:
    rows = []
    for raw in path.read_text().splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        kotlin, symbol, fill, mirror = (cell.strip() for cell in line.split("|"))
        if fill not in ("0", "1") or mirror not in ("true", "false"):
            sys.exit(f"bad mapping line: {raw!r}")
        rows.append((kotlin, symbol, int(fill), mirror == "true"))
    names = [r[0] for r in rows]
    if len(set(names)) != len(names):
        sys.exit("duplicate Kotlin names in mapping")
    return rows


def on_legacy_grid(name: str, text: str) -> bool:
    """Whether the SVG draws on the older 24-unit grid; any grid but that and the 960-unit one fails the run."""
    tag = SVG_RE.search(text)
    if tag is None:
        sys.exit(f"{name}: no <svg> element")
    if SYMBOLS_GRID in tag.group(0):
        return False
    if "viewBox" not in tag.group(0) and 'width="24"' in tag.group(0) and 'height="24"' in tag.group(0):
        return True
    sys.exit(f"{name}: unexpected grid {tag.group(0)!r}")


def cache_field_name(kotlin_name: str) -> str:
    """Derive a lowerCamelCase backing-field identifier for `kotlin_name`."""
    return kotlin_name[0].lower() + kotlin_name[1:]


def main() -> None:
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    svg_dir = Path(sys.argv[1])
    mapping = Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT_MAPPING
    output = Path(sys.argv[3]) if len(sys.argv) > 3 else DEFAULT_OUTPUT

    body, constants, unmapped, cache_fields = [], {}, [], set()
    for kotlin, symbol, fill, mirror in read_mapping(mapping):
        svg = svg_dir / (f"{symbol}_fill1.svg" if fill else f"{symbol}.svg")
        if not svg.is_file():
            unmapped.append(f"{kotlin} -> {svg.name}")
            continue
        text = svg.read_text()
        paths = PATH_RE.findall(text)
        if len(paths) != 1 or "transform" in text:
            sys.exit(f"{svg.name}: expected exactly one plain <path>, found {len(paths)}")
        legacy = on_legacy_grid(svg.name, text)
        field = cache_field_name(kotlin)
        if field in cache_fields:
            sys.exit(f"duplicate cache field {field!r} for {kotlin!r}")
        cache_fields.add(field)
        const = f"PATH_{symbol.upper()}" + ("_FILL" if fill else "")
        constants[const] = paths[0]
        body.append(
            f"    private var {field}: ImageVector? = null\n\n"
            f"    val {kotlin}: ImageVector\n"
            f"        get() =\n"
            f"            {field}\n"
            f"                ?: symbol(\n"
            f'                    name = "{kotlin}",\n'
            f"                    autoMirror = {str(mirror).lower()},\n"
            f"                    pathData = {const},\n"
            + ("                    onLegacyGrid = true,\n" if legacy else "")
            + f"                ).also {{ {field} = it }}\n"
        )
    if unmapped:
        sys.exit("unmapped:\n  " + "\n  ".join(unmapped))
    pieces, seen = [], set()
    for const, d in constants.items():
        # Continuation pieces indent twice, as the Kotlin formatter leaves them, so the output needs no format pass.
        literal = " +\n        ".join(f'"{c}"' for c in wrap(d, seen))
        pieces.append(f"private const val {const} =\n    {literal}\n")
    output.write_text(HEADER + "\n".join(body) + FOOTER + "\n" + "\n".join(pieces))
    print(f"wrote {len(body)} icons to {output}")


if __name__ == "__main__":
    main()
