#!/usr/bin/env python3
"""Generate app glyph masks from the official DSEG Modern fonts.

* Weight: Light/Regular outline coverage is blended (Light 30% / Regular 70%).
  Pixels covered only by the Regular outline become a semi-transparent rim,
  which is the soft "shadow" edge seen on every segment.
* Width: the empty side bearings of the font are cropped away and the glyph is
  stretched to the cell, so characters are wider and the vertical strokes a bit
  heavier than the plain font.
* Apostrophe, slash, colon and the leg of "R" are drawn by hand, but with the
  stroke thickness and shadow measured from the font's own "H" so they match
  the neighbouring characters.

Requires Pillow. Font inputs are copied unchanged under assets/source-fonts.
"""
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "assets" / "source-fonts"
OUTPUT = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"
LIGHT_WEIGHT = 0.30
REGULAR_WEIGHT = 1.0 - LIGHT_WEIGHT
# Keep decoded PNG bitmaps small for third-party launcher RemoteViews while
# retaining enough resolution for typical 2x-3x Android display densities.
EM = 240
SIDE_PAD = 24              # px kept on each side of the cropped glyph (EM=240)
ASPECT_7 = 0.70            # digits (date cell 23dp x ~33dp, time cell 32dp)
ASPECT_14 = 0.85           # letters / R / apostrophe
ASPECT_NARROW = 0.42       # slash and colon (14dp wide, digit height)
THICKEN = 1                # px (EM=240) every stroke is grown by on each side
SS = 4                     # supersampling for hand-drawn glyphs
# glyph extent of every DSEG glyph relative to the canvas centre (measured)
GLYPH_LEFT, GLYPH_RIGHT = -74, 75


def _fonts(family):
    return (ImageFont.truetype(str(SOURCE / f"{family}Modern-Light.ttf"), EM),
            ImageFont.truetype(str(SOURCE / f"{family}Modern-Regular.ttf"), EM))


def blended_mask(family: str, character: str, target_aspect: float) -> Image.Image:
    light, regular = _fonts(family)
    advances = (light.getlength(character), regular.getlength(character))
    canvas_width = round(max(advances)) + round(EM * 0.04) * 2
    masks = []
    for font, adv in ((light, advances[0]), (regular, advances[1])):
        image = Image.new("L", (canvas_width, EM), 0)
        ImageDraw.Draw(image).text(((canvas_width - adv) / 2, 0), character, font=font, fill=255)
        if THICKEN:
            image = image.filter(ImageFilter.MaxFilter(THICKEN * 2 + 1))
        masks.append(image)
    alpha = Image.blend(masks[0], masks[1], REGULAR_WEIGHT)
    centre = canvas_width / 2
    alpha = alpha.crop((round(centre + GLYPH_LEFT - SIDE_PAD), 0,
                        round(centre + GLYPH_RIGHT + SIDE_PAD), EM))
    resized = alpha.resize((round(EM * target_aspect), EM), Image.Resampling.LANCZOS)
    rgba = Image.new("RGBA", resized.size, (255, 255, 255, 0))
    rgba.putalpha(resized)
    return rgba


def save_glyph(family, character, filename, aspect):
    blended_mask(family, character, aspect).save(OUTPUT / f"{filename}.png", optimize=True)


def save_digit_halves(character):
    """Upper / lower half of a digit for the flip-clock animation.

    The widget stacks an upper-half and a lower-half image per digit; the
    upper flap folds down onto the lower half like a mechanical flip clock.
    """
    full = blended_mask("DSEG7", character, ASPECT_7)
    half = EM // 2
    full.crop((0, 0, full.width, half)).save(OUTPUT / f"seg7_{character}_t.png", optimize=True)
    full.crop((0, half, full.width, EM)).save(OUTPUT / f"seg7_{character}_b.png", optimize=True)


# ---------------------------------------------------------------- measuring
def _run(alpha, y, start, threshold):
    """Length of the pixel run above threshold beginning at the first hit."""
    xs = [x for x in range(start, alpha.width) if alpha.getpixel((x, y)) > threshold]
    if not xs:
        return 0, 0
    x0 = xs[0]
    x1 = x0
    while x1 + 1 < alpha.width and alpha.getpixel((x1 + 1, y)) > threshold:
        x1 += 1
    return x0, x1 - x0 + 1


def stem_widths():
    """(core, total) horizontal width of a vertical stroke of the 14-seg 'H'."""
    alpha = blended_mask("DSEG14", "H", ASPECT_14).split()[3]
    _, core = _run(alpha, 60, 0, 200)
    _, total = _run(alpha, 60, 0, 20)
    return core, total


# ---------------------------------------------------- hand-drawn primitives
class Layered:
    """A hand-drawn glyph: a 'light' core plus a 'regular' shadow outline."""

    def __init__(self, width):
        self.size = (width, EM)
        self.light = Image.new("L", (width * SS, EM * SS), 0)
        self.regular = Image.new("L", (width * SS, EM * SS), 0)
        self.core, self.total = stem_widths()
        # Shadow = same shape, thicker by (total - core), pushed to lower-right.
        self.grow = max(2, round((self.total - self.core) * 0.6))

    def stroke(self, p0, p1):
        """Straight stroke from tip p0 to tip p1 with pointed (chamfered) ends.

        Like the segments of the font, the ends are cut at 45 degrees instead
        of being flat. Thickness is the font's stem thickness (80% for diagonals,
        which look heavier than vertical strokes), measured perpendicular to the
        stroke. The shadow copy is thicker and nudged to the right.
        """
        for img, extra, shift in ((self.light, 0, 0), (self.regular, self.grow, self.grow / 2)):
            half = (self.core * 0.8 + extra) / 2
            (x0, y0), (x1, y1) = p0, p1
            length = math.hypot(x1 - x0, y1 - y0)
            ux, uy = (x1 - x0) / length, (y1 - y0) / length
            nx, ny = -uy, ux
            c = half  # chamfer length along the stroke
            pts = [
                (x0, y0),
                (x0 + ux * c + nx * half, y0 + uy * c + ny * half),
                (x1 - ux * c + nx * half, y1 - uy * c + ny * half),
                (x1, y1),
                (x1 - ux * c - nx * half, y1 - uy * c - ny * half),
                (x0 + ux * c - nx * half, y0 + uy * c - ny * half),
            ]
            ImageDraw.Draw(img).polygon([((x + shift) * SS, y * SS) for x, y in pts], fill=255)

    def dot(self, cx, cy, size):
        for img, extra, shift in ((self.light, 0, 0), (self.regular, self.grow, self.grow / 2)):
            s = size + extra
            ImageDraw.Draw(img).rounded_rectangle(
                [(cx - size / 2 + shift - (extra / 2 if False else 0)) * SS, (cy - size / 2) * SS,
                 (cx - size / 2 + shift + s) * SS, (cy - size / 2 + s) * SS],
                radius=2 * SS, fill=255)

    def result(self):
        alpha = Image.blend(self.light, self.regular, REGULAR_WEIGHT)
        alpha = alpha.resize(self.size, Image.Resampling.LANCZOS)
        rgba = Image.new("RGBA", self.size, (255, 255, 255, 0))
        rgba.putalpha(alpha)
        return rgba


def quote_glyph():
    g = Layered(round(EM * ASPECT_7))
    cx = g.size[0] / 2
    g.stroke((cx + 5, 2), (cx - 5, 96))
    return g.result()


def slash_glyph():
    """Slash: two diagonal segments (upper / lower) whose tips meet at the centre."""
    g = Layered(round(EM * ASPECT_NARROW))
    w = g.size[0]
    m = (g.core + g.grow) / 2 + 2
    top, bottom = (w - m, 1), (m, 239)
    centre = ((top[0] + bottom[0]) / 2, (top[1] + bottom[1]) / 2)
    g.stroke(top, centre)
    g.stroke(centre, bottom)
    return g.result()


def colon_glyph():
    g = Layered(round(EM * ASPECT_NARROW))
    cx = g.size[0] / 2 - g.grow / 2
    size = g.core * 1.5
    for cy in (64, 176):
        g.dot(cx, cy, size)
    return g.result()


def r_glyph():
    """DSEG14 R with the right leg redrawn longer, down to the baseline."""
    base = blended_mask("DSEG14", "R", ASPECT_7)
    alpha = base.split()[3]
    w, h = alpha.size
    # locate stem and bowl to place the leg
    stem_x, stem_core = _run(alpha, 200, 0, 200)
    right = max(x for x in range(w) if alpha.getpixel((x, 60)) > 200)
    centre_x = w / 2 + 2
    bar_y = max(y for y in range(h) if alpha.getpixel((int(centre_x - 20), y)) > 200 and y < 150)
    ImageDraw.Draw(alpha).rectangle([stem_x + stem_core + 14, bar_y + 3, w, h], fill=0)
    layers = Layered(w)
    # 脚は中央の横棒から少し切り離す（他のセグメント同士と同じ隙間）
    layers.stroke((centre_x, bar_y + 9), (right - 6, 239))
    leg = layers.result().split()[3]
    out = Image.new("L", (w, h), 0)
    out.paste(alpha)
    out = Image.composite(Image.new("L", (w, h), 255), out, Image.eval(leg, lambda v: 255 if v > 250 else 0))
    # keep semi-transparent shadow of the leg too
    out = Image.merge("L", [Image.fromarray(__import__("numpy").maximum(
        __import__("numpy").array(out), __import__("numpy").array(leg)))]) if False else _lighten(out, leg)
    rgba = Image.new("RGBA", (w, h), (255, 255, 255, 0))
    rgba.putalpha(out)
    return rgba


def _lighten(a, b):
    from PIL import ImageChops
    return ImageChops.lighter(a, b)


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for character in "ABCDEFGHIJKLMNOPQRSTUVWXYZ":
        save_glyph("DSEG14", character, f"seg14_{character.lower()}", ASPECT_14)
    for character in "0123456789":
        save_glyph("DSEG7", character, f"seg7_{character}", ASPECT_7)
        save_digit_halves(character)
    # Hand-drawn glyphs (override the plain font versions of R, ' / :).
    r_glyph().save(OUTPUT / "seg14_r.png", optimize=True)
    quote_glyph().save(OUTPUT / "seg14_quote.png", optimize=True)
    slash_glyph().save(OUTPUT / "seg14_slash.png", optimize=True)
    colon_glyph().save(OUTPUT / "seg14_colon.png", optimize=True)
    core, total = stem_widths()
    print(f"Created 59 glyph masks (stem core {core}px / total {total}px).")


if __name__ == "__main__":
    main()
