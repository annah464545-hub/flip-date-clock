#!/usr/bin/env python3
"""Generate app glyph masks by blending official DSEG Modern font weights.

The midpoint is intentionally Light-leaning: 65% Light outline coverage plus
35% Regular outline coverage. DSEG14 assets retain natural proportions; DSEG7
assets are horizontally fitted to the tall clock-cell ratio used by the app.
Requires Pillow. Font inputs are copied unchanged under assets/source-fonts.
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


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for character in "ABCDEFGHIJKLMNOPQRSTUVWXYZ":
        save_glyph("DSEG14", character, f"seg14_{character.lower()}", 0.90)
    save_glyph("DSEG14", '"', "seg14_quote", 0.90)
    save_glyph("DSEG14", "/", "seg14_slash", 0.90)
    save_glyph("DSEG14", ":", "seg14_colon", 0.90)
    for character in "0123456789":
        # Tall, narrow 7-segment proportions match the existing clock cells.
        save_glyph("DSEG7", character, f"seg7_{character}", 0.60)
    print(f"Created 39 glyph masks at {OUTPUT} (Light {LIGHT_WEIGHT:.0%} / Regular {REGULAR_WEIGHT:.0%}).")


if __name__ == "__main__":
    main()
