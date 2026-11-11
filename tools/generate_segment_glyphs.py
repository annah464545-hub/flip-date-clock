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
from PIL import Image, ImageDraw, ImageFilter, ImageFont, ImageOps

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
ASPECT_14 = 0.85           # letters, date digits, era letter, slash, apostrophe (all share one proportion)
ASPECT_NARROW = 0.42       # slash and colon (14dp wide, digit height)
V_THICK = 2                # px (EM=240) vertical strokes are made thicker by 2*V_THICK (all glyphs)
H_THIN = 2                 # px (EM=240) horizontal bars are made thinner by 2*H_THIN (letters + date digits only)
THICKEN = 1                # px (EM=240) every stroke is grown by on each side
LEG_BOTTOM_Y = 230           # R leg: y (EM=240) where the solid part of the leg ends
FLAT_BOTTOM_Y = 214         # T stem: y (EM=240) where the lower end is cut flat (same length as the font)
SS = 4                     # supersampling for hand-drawn glyphs
# glyph extent of every DSEG glyph relative to the canvas centre (measured)
GLYPH_LEFT, GLYPH_RIGHT = -74, 75


def _fonts(family):
    return (ImageFont.truetype(str(SOURCE / f"{family}Modern-Light.ttf"), EM),
            ImageFont.truetype(str(SOURCE / f"{family}Modern-Regular.ttf"), EM))


def _dilate_horizontally(image: Image.Image, k: int) -> Image.Image:
    """Grow every shape by k px at its left and right only: vertical strokes get thicker."""
    import numpy as np
    a = np.array(image)
    out = a.copy()
    for dx in range(1, k + 1):
        left = np.zeros_like(a); left[:, dx:] = a[:, :-dx]
        right = np.zeros_like(a); right[:, :-dx] = a[:, dx:]
        out = np.maximum(out, np.maximum(left, right))
    return Image.fromarray(out)


def _erode_vertically(image: Image.Image, k: int) -> Image.Image:
    """Shrink every shape by k px at its top and bottom only: horizontal bars get thinner."""
    import numpy as np
    a = np.array(image)
    out = a.copy()
    for dy in range(1, k + 1):
        up = np.zeros_like(a); up[dy:] = a[:-dy]
        down = np.zeros_like(a); down[:-dy] = a[dy:]
        out = np.minimum(out, np.minimum(up, down))
    return Image.fromarray(out)


def blended_mask(family: str, character: str, target_aspect: float, thin=None) -> Image.Image:
    if thin is None:
        thin = H_THIN if family == "DSEG14" else 0     # time digits (DSEG7 default) keep their look
    light, regular = _fonts(family)
    advances = (light.getlength(character), regular.getlength(character))
    canvas_width = round(max(advances)) + round(EM * 0.04) * 2
    masks = []
    for font, adv in ((light, advances[0]), (regular, advances[1])):
        image = Image.new("L", (canvas_width, EM), 0)
        ImageDraw.Draw(image).text(((canvas_width - adv) / 2, 0), character, font=font, fill=255)
        if THICKEN:
            image = image.filter(ImageFilter.MaxFilter(THICKEN * 2 + 1))
        if V_THICK:
            image = _dilate_horizontally(image, V_THICK)
        if thin:
            image = _erode_vertically(image, thin)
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


def save_date_digit_halves(character):
    """Date-row digits: same proportion as the weekday letters, thinner horizontal bars.
    (The time digits keep seg7_N / seg7_N_t / seg7_N_b unchanged.)"""
    full = blended_mask("DSEG7", character, ASPECT_14, thin=H_THIN)
    half = EM // 2
    full.crop((0, 0, full.width, half)).save(OUTPUT / f"seg7d_{character}_t.png", optimize=True)
    full.crop((0, half, full.width, EM)).save(OUTPUT / f"seg7d_{character}_b.png", optimize=True)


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

    def stroke(self, p0, p1, weight=0.8, shadow_dx=None):
        """Straight stroke from tip p0 to tip p1 with pointed (chamfered) ends.

        Like the segments of the font, the ends are cut at 45 degrees instead
        of being flat. Thickness is the font's stem thickness (80% for diagonals,
        which look heavier than vertical strokes), measured perpendicular to the
        stroke. The shadow copy is thicker and nudged to the right.
        """
        for img, extra, shift in ((self.light, 0, 0), (self.regular, self.grow, self.grow / 2 if shadow_dx is None else shadow_dx)):
            half = (self.core * weight + extra) / 2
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
    g = Layered(round(EM * ASPECT_14))
    cx = g.size[0] / 2
    g.stroke((cx + 5, 2), (cx - 5, 96))
    return g.result()


def slash_glyph():
    """Slash: the diagonal of the font's N, mirrored left-right (the other diagonal of the 14-segment cell).

    It is cut out of the real N glyph (the two vertical strokes at x<=52 and x>=152 are removed), so the
    wedge shape, thickness and shadow are exactly N's, only reversed.
    """
    import numpy as np
    n = np.array(blended_mask("DSEG14", "N", ASPECT_14).split()[3])
    n[:, :53] = 0
    n[:, 152:] = 0
    n[n < 24] = 0                          # faint rim of the removed verticals
    mirrored = ImageOps.mirror(Image.fromarray(n))
    rgba = Image.new("RGBA", mirrored.size, (255, 255, 255, 0))
    rgba.putalpha(mirrored)
    return rgba


def colon_glyph():
    g = Layered(round(EM * ASPECT_NARROW))
    cx = g.size[0] / 2 - g.grow / 2
    size = g.core * 1.5
    for cy in (64, 176):
        g.dot(cx, cy, size)
    return g.result()


def s_glyph(aspect: float) -> Image.Image:
    """DSEG14 S without its two diagonal segments (reads as a plain '5' with a split middle bar)."""
    base = blended_mask("DSEG14", "S", aspect)
    alpha = base.split()[3]
    w, h = alpha.size
    d = ImageDraw.Draw(alpha)
    # coordinates measured on the 204px wide glyph, kept as fractions of the width
    for x0, x1, y0, y1 in ((52, 100, 22, 106),      # upper-left diagonal
                           (100, 152, 130, 218)):   # lower-right diagonal
        d.rectangle([w * x0 / 204, y0, w * x1 / 204, y1], fill=0)
    # the middle bars: take the diagonal-free ones from E, which clears the left-over tips
    box = (round(w * 56 / 204), 96, round(w * 152 / 204), 138)
    e_alpha = blended_mask("DSEG14", "E", aspect).split()[3]
    alpha.paste(e_alpha.crop(box), box)
    rgba = Image.new("RGBA", (w, h), (255, 255, 255, 0))
    rgba.putalpha(alpha)
    return rgba


def r_glyph(aspect: float) -> Image.Image:
    """DSEG14 R whose leg (the font's own lower-right diagonal) is stretched down to near the baseline."""
    base = blended_mask("DSEG14", "R", aspect)
    alpha = base.split()[3]
    w, h = alpha.size
    x0 = round(w * 96 / 204)
    region = alpha.crop((x0, 129, w, h))
    tail = region.point(lambda v: 255 if v > 30 else 0).getbbox()      # leg including its soft shadow
    core = region.point(lambda v: 255 if v > 128 else 0).getbbox()     # solid part only
    top = 129 + tail[1]
    tail_bottom = 129 + tail[3]
    core_bottom = 129 + core[3]
    factor = (LEG_BOTTOM_Y - top) / (core_bottom - top)
    leg = alpha.crop((x0, top, w, tail_bottom))
    ImageDraw.Draw(alpha).rectangle([x0, top, w, tail_bottom], fill=0)
    alpha.paste(leg.resize((w - x0, round(leg.height * factor)), Image.Resampling.LANCZOS), (x0, top))
    rgba = Image.new("RGBA", (w, h), (255, 255, 255, 0))
    rgba.putalpha(alpha)
    return rgba


def _lighten(a, b):
    from PIL import ImageChops
    return ImageChops.lighter(a, b)


def center_stem_glyph(character: str, aspect: float = None) -> Image.Image:
    """T / I / D of DSEG14 with the centre stem redrawn as two ordinary segments.

    The font's centre stem tapers to a needle over about 20% of the height on
    each side of the middle, which looks like a big cut in a small widget.
    Here the stem is two segments with the same short 45-degree ends as the
    vertical segments of the digits, separated by a small gap at the middle.
    """
    import numpy as np
    base = blended_mask("DSEG14", character, aspect or ASPECT_14)
    alpha = base.split()[3]
    w, h = alpha.size
    arr = np.array(alpha)
    widths = [(arr[y] > 128).sum() for y in range(h)]
    probe = 70                                   # a row inside the plain part of the stem
    lo, hi = int(w * 0.3), int(w * 0.7)           # only the centre stem (D also has a right-hand vertical)
    xs = np.where(arr[probe, lo:hi] > 128)[0] + lo
    cx = (xs.min() + xs.max()) / 2
    core = np.where(arr[probe, lo:hi] > 200)[0] + lo
    # shadow side: where the soft rim sits relative to the solid core
    shadow_dx = (xs.max() - core.max()) - (core.min() - xs.min())
    shadow_dx = max(-4, min(4, shadow_dx / 2))
    top_bar = next(y for y in range(h) if widths[y] < 90 and y > 5)       # first narrow row under the top bar
    bottom_bar = next((y for y in range(h - 1, 0, -1) if widths[y] < 90), h - 1) if character in "ID" else None
    half_w = (xs.max() - xs.min()) / 2 + 6
    ImageDraw.Draw(alpha).rectangle(
        [cx - half_w, top_bar + 10, cx + half_w, (bottom_bar - 14) if bottom_bar else h], fill=0)
    layers = Layered(w)
    layers.core, layers.total = layers.core, layers.total
    gap = 5
    # the pointed end starts deep inside the bar so that it is not visible there
    layers.stroke((cx, max(0, top_bar - 22)), (cx, h / 2 - gap), weight=1.0, shadow_dx=shadow_dx)
    # T: the free bottom end is cut flat (horizontally) like the font; I: the end hides in the bottom bar
    lower_end = min(h - 1, bottom_bar + 22) if bottom_bar else 260
    layers.stroke((cx, h / 2 + gap), (cx, lower_end), weight=1.0, shadow_dx=shadow_dx)
    from PIL import ImageChops
    stem = layers.result().split()[3]
    if not bottom_bar:
        ImageDraw.Draw(stem).rectangle([0, FLAT_BOTTOM_Y, w, h], fill=0)   # flat cut of the T's lower end
    out = ImageChops.lighter(alpha, stem)
    rgba = Image.new("RGBA", (w, h), (255, 255, 255, 0))
    rgba.putalpha(out)
    return rgba


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for character in "ABCDEFGHIJKLMNOPQRSTUVWXYZ":
        save_glyph("DSEG14", character, f"seg14_{character.lower()}", ASPECT_14)
    for character in "0123456789":
        save_glyph("DSEG7", character, f"seg7_{character}", ASPECT_7)
        save_digit_halves(character)
        save_date_digit_halves(character)
    # Hand-drawn glyphs (override the plain font versions of R, ' / :).
    quote_glyph().save(OUTPUT / "seg14_quote.png", optimize=True)
    slash_glyph().save(OUTPUT / "seg14_slash.png", optimize=True)
    colon_glyph().save(OUTPUT / "seg14_colon.png", optimize=True)
    for character in "TID":
        center_stem_glyph(character).save(OUTPUT / f"seg14_{character.lower()}.png", optimize=True)
    s_glyph(ASPECT_14).save(OUTPUT / "seg14_s.png", optimize=True)
    r_glyph(ASPECT_14).save(OUTPUT / "seg14_r.png", optimize=True)
    core, total = stem_widths()
    print(f"Created 59 glyph masks + 20 date digit halves (stem core {core}px / total {total}px).")


if __name__ == "__main__":
    main()
