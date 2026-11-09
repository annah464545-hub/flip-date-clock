#!/usr/bin/env python3
"""Generate app glyph masks by blending official DSEG Modern font weights.

The midpoint is intentionally Light-leaning: 65% Light outline coverage plus
35% Regular outline coverage. DSEG14 assets retain natural proportions; DSEG7
assets are horizontally fitted to the tall clock-cell ratio used by the app.
Requires Pillow. Font inputs are copied unchanged under assets/source-fonts.

The apostrophe, slash, colon and the leg of "R" are drawn by hand (they only
take their design from the font): larger, cleaner shapes that read well in a
small widget. Their canvas is 0.42 wide (14dp x ~33dp), so they span the same
height as the digits.
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "assets" / "source-fonts"
OUTPUT = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"
LIGHT_WEIGHT = 0.65
REGULAR_WEIGHT = 1.0 - LIGHT_WEIGHT
# Keep decoded PNG bitmaps small for third-party launcher RemoteViews while
# retaining enough resolution for typical 2x–3x Android display densities.
EM = 240


def blended_mask(light_path: Path, regular_path: Path, character: str, target_aspect: float) -> Image.Image:
    light = ImageFont.truetype(str(light_path), EM)
    regular = ImageFont.truetype(str(regular_path), EM)
    advances = (light.getlength(character), regular.getlength(character))
    advance = max(advances)
    side_pad = round(EM * 0.04)
    canvas_width = round(advance) + side_pad * 2
    masks = []
    for font, glyph_advance in ((light, advances[0]), (regular, advances[1])):
        image = Image.new("L", (canvas_width, EM), 0)
        draw = ImageDraw.Draw(image)
        x = (canvas_width - glyph_advance) / 2
        # DSEG Modern Light and Regular share the same em-height and baseline.
        draw.text((x, 0), character, font=font, fill=255)
        masks.append(image)
    alpha = Image.blend(masks[0], masks[1], REGULAR_WEIGHT)
    target_width = max(1, round(EM * target_aspect))
    resized = alpha.resize((target_width, EM), Image.Resampling.LANCZOS)
    rgba = Image.new("RGBA", resized.size, (255, 255, 255, 0))
    rgba.putalpha(resized)
    return rgba


def save_glyph(family: str, character: str, filename: str, target_aspect: float) -> None:
    light = SOURCE / f"{family}Modern-Light.ttf"
    regular = SOURCE / f"{family}Modern-Regular.ttf"
    blended_mask(light, regular, character, target_aspect).save(OUTPUT / f"{filename}.png", optimize=True)


SS = 4  # supersampling factor for hand-drawn glyphs
NARROW_ASPECT = 0.42  # 101x240: 14dp wide cell, same height as the digit cells


def _finish(img: Image.Image, size) -> Image.Image:
    alpha = img.resize(size, Image.Resampling.LANCZOS)
    rgba = Image.new("RGBA", size, (255, 255, 255, 0))
    rgba.putalpha(alpha)
    return rgba


def _poly(draw: ImageDraw.ImageDraw, points) -> None:
    draw.polygon([(x * SS, y * SS) for x, y in points], fill=255)


def quote_glyph() -> Image.Image:
    """Apostrophe: one tapered, slightly leaning stroke at the top of the cell."""
    size = (round(EM * 0.90), EM)
    img = Image.new("L", (size[0] * SS, size[1] * SS), 0)
    d = ImageDraw.Draw(img)
    _poly(d, [(102, 4), (126, 4), (118, 92), (107, 92)])
    return _finish(img, size)


def slash_glyph() -> Image.Image:
    """Slash: a full-height, digit-weight diagonal stroke."""
    size = (round(EM * NARROW_ASPECT), EM)
    img = Image.new("L", (size[0] * SS, size[1] * SS), 0)
    d = ImageDraw.Draw(img)
    _poly(d, [(6, 236), (24, 236), (95, 4), (77, 4)])
    return _finish(img, size)


def colon_glyph() -> Image.Image:
    """Colon: two square dots set far apart (top and bottom third)."""
    size = (round(EM * NARROW_ASPECT), EM)
    img = Image.new("L", (size[0] * SS, size[1] * SS), 0)
    d = ImageDraw.Draw(img)
    cx = size[0] / 2
    for cy in (62, 178):
        d.rounded_rectangle(
            [(cx - 12) * SS, (cy - 12) * SS, (cx + 12) * SS, (cy + 12) * SS],
            radius=4 * SS, fill=255)
    return _finish(img, size)


def r_glyph() -> Image.Image:
    """DSEG14 R with the right leg redrawn longer, down to the baseline."""
    light = SOURCE / "DSEG14Modern-Light.ttf"
    regular = SOURCE / "DSEG14Modern-Regular.ttf"
    base = blended_mask(light, regular, "R", 0.90)
    alpha = base.split()[3]
    w, h = alpha.size
    # Erase the original short leg (below the bowl, right of the stem).
    ImageDraw.Draw(alpha).rectangle([60, 140, w, h], fill=0)
    big = alpha.resize((w * SS, h * SS), Image.Resampling.LANCZOS)
    d = ImageDraw.Draw(big)
    _poly(d, [(104, 118), (124, 118), (130, 134), (176, 226), (168, 238), (154, 238), (108, 140)])
    return _finish(big, (w, h))


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for character in "ABCDEFGHIJKLMNOPQRSTUVWXYZ":
        save_glyph("DSEG14", character, f"seg14_{character.lower()}", 0.90)
    # Hand-drawn glyphs (override the plain font versions of R, ' / :).
    r_glyph().save(OUTPUT / "seg14_r.png", optimize=True)
    quote_glyph().save(OUTPUT / "seg14_quote.png", optimize=True)
    slash_glyph().save(OUTPUT / "seg14_slash.png", optimize=True)
    colon_glyph().save(OUTPUT / "seg14_colon.png", optimize=True)
    for character in "0123456789":
        # Tall, narrow 7-segment proportions match the existing clock cells.
        save_glyph("DSEG7", character, f"seg7_{character}", 0.60)
    print(f"Created 39 glyph masks at {OUTPUT} (Light {LIGHT_WEIGHT:.0%} / Regular {REGULAR_WEIGHT:.0%}).")


if __name__ == "__main__":
    main()
