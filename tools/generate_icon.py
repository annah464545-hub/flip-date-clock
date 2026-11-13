"""App icon generator (run from anywhere):  python3 tools/generate_icon.py
Writes app/src/main/res/drawable-nodpi/ic_launcher_foreground.png and ic_launcher_monochrome.png.

A real split-flap mechanism (after the Solari patent drawing, Fig. 4/5).
Each digit = a rotor (disc on a horizontal axle) with flaps hinged on pins around the disc rim.
Upper flaps stand and lean back, lower flaps hang, their free ends meet at the top / bottom stop.
The units digit has its front upper flap 2/5 of the way over (72 deg).  View: 30 deg from the right."""
import math, numpy as np
from PIL import Image, ImageDraw, ImageFilter

from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
D = str(ROOT / 'app' / 'src' / 'main' / 'res' / 'drawable-nodpi') + '/'
SS = 3
CARD_W, CARD_H, GAP = 1.0, 1.5, 0.012
HH = CARD_H / 2
R_DISC = 0.014                         # rotor radius
FLIP = 2 / 5
YAW, CAM_D = -30.0, 4.6
FILL_W = 0.648                         # artwork width / 108dp layer = 70dp, i.e. the whole 72dp window that every mask shows
K_UP, K_LOW = 5, 5
PIN_STEP, PIN_START = 22.0, 2.5        # degrees between neighbouring pins on the rim
LEAN_STEP = 5.5                        # lean of each further flap
FLAP_T = 0.016
DISC_X = 0.07                          # the rotor discs sit just outside the flaps
C_FRONT = (0x3A, 0x3A, 0x3C); C_FLAP = (0x52, 0x52, 0x56); C_BG = (0x14, 0x14, 0x14)
C_EDGE_A, C_EDGE_B = (0xDC, 0xDC, 0xE0), (0xA8, 0xA8, 0xAE)
TENS, OLD, NEW = 0, 3, 4

def bold_mask(digit, which, grow=7):
    return Image.open(D + f'seg7_{digit}_{which}.png').split()[3].filter(ImageFilter.MaxFilter(grow))

def texture(digit, which, base, tw=480, th=360):
    m = bold_mask(digit, which) if digit is not None else None
    mh, mw = int(th * 0.94), int(tw * 0.98)
    mm = m.resize((mw, mh), Image.Resampling.LANCZOS) if m is not None else None
    g = np.linspace(0, 1, th)[:, None]
    shade = (0.82 + 0.18 * (1 - g)) if which == 't' else (0.82 + 0.18 * g)
    arr = np.zeros((th, tw, 4), np.uint8)
    for i in range(3):
        arr[:, :, i] = np.clip(base[i] * shade, 0, 255).astype(np.uint8)
    arr[:, :, 3] = 255
    img = Image.fromarray(arr, 'RGBA')
    if m is not None:
        layer = Image.new('RGBA', (mw, mh), (255, 255, 255, 255)); layer.putalpha(mm)
        img.alpha_composite(layer, ((tw - mw) // 2, int(th * 0.06) if which == 't' else 0))
    return img

def rot_y(p, deg):
    a = math.radians(deg); c, s = math.cos(a), math.sin(a)
    x, y, z = p
    return (x * c + z * s, y, -x * s + z * c)

def project(p):
    x, y, z = rot_y(p, YAW)
    k = CAM_D / (CAM_D - z)
    return (x * k, y * k, z)

def persp_coeffs(dst, src):
    A, B = [], []
    for (x, y), (u, v) in zip(dst, src):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y]); B.append(u)
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y]); B.append(v)
    return np.linalg.solve(np.array(A, float), np.array(B, float))

def make_flap(x0, x1, pin, d, length, upper, tex, edge):
    """Flap hinged at `pin` (y, z) on the rotor rim, extending in direction d=(dy, dz)."""
    far = (pin[0] + length * d[0], pin[1] + length * d[1])
    s = 1.0 if upper else -1.0
    n = (s * (-d[1]), s * d[0])
    return dict(x0=x0, x1=x1, near=pin, far=far, n=n, tex=tex, edge=edge, upper=upper)

UP_LEAN = [None, 3.0, 44.0, 76.0]        # degrees from vertical towards the back; [0] = front flap
LOW_LEAN = [0.0, 10.0, 22.0, 42.0, 57.0, 76.0]      # lower flaps also swing back in an arc

def unit_flaps(x0, x1, top_now, bottom_now, rotating_deg=None, stack=True):
    """Flaps hinged close to the axle (a tiny hub), fanning in an arc around it."""
    flaps = []
    R = R_DISC
    n_up = len(UP_LEAN) if stack else 1
    for k in range(n_up):
        if k == 0 and rotating_deg is not None:                # in flight, tipped towards the viewer
            th = math.radians(rotating_deg)
            pin = (R * math.cos(th), R * math.sin(th) + 0.01)
            d = (math.cos(th), math.sin(th))
            tex = texture((top_now - 1) % 10, 't', C_FLAP)
            flaps.append(make_flap(x0, x1, pin, d, HH, True, tex, C_EDGE_A)); continue
        lean = 0.0 if k == 0 else UP_LEAN[k]
        a = math.radians(lean)
        pin = (R * math.cos(a), -R * math.sin(a) + 0.012 - 0.012 * k)
        d = (math.cos(a), -math.sin(a))
        digit = (top_now + k - (1 if rotating_deg is not None else 0)) % 10
        flaps.append(make_flap(x0, x1, pin, d, HH, True, texture(digit if k <= 1 else None, 't', C_FRONT), C_EDGE_A if k % 2 == 0 else C_EDGE_B))
    n_low = len(LOW_LEAN) if stack else 1
    for k in range(n_low):
        a = math.radians(LOW_LEAN[k])
        pin = (-R * math.cos(a), -R * math.sin(a) + 0.012 - 0.012 * k)
        d = (-math.cos(a), -math.sin(a))
        flaps.append(make_flap(x0, x1, pin, d, HH, False, texture((bottom_now - k) % 10 if k == 0 else None, 'b', C_FRONT), C_EDGE_A if k % 2 == 0 else C_EDGE_B))
    return flaps, []

def render(size=432, bg=True):
    W = size * SS
    xa0 = -(CARD_W + GAP / 2); xa1 = xa0 + CARD_W
    xb0 = GAP / 2; xb1 = xb0 + CARD_W
    fl_a, pins_a = unit_flaps(xa0, xa1, TENS, TENS, stack=False)      # the neighbouring 0: front halves only
    fl_b, pins_b = unit_flaps(xb0, xb1, NEW, OLD, rotating_deg=180 * FLIP)
    flaps = fl_a + fl_b
    discs = []

    pts = []
    for f in flaps:
        for x in (f['x0'], f['x1']):
            for (y, z) in (f['near'], f['far']):
                pts.append(project((x, y, z)))
    xs = [p[0] for p in pts]; ys = [p[1] for p in pts]
    cx = (min(xs) + max(xs)) / 2; cy = (min(ys) + max(ys)) / 2
    scale = (FILL_W * W) / (max(xs) - min(xs))
    to_px = lambda p: (((project(p)[0] - cx) * scale + W / 2), (-(project(p)[1] - cy) * scale + W / 2))

    canvas = Image.new('RGBA', (W, W), (0, 0, 0, 0))
    if bg: canvas.paste(Image.new('RGBA', (W, W), C_BG + (255,)))
    d = ImageDraw.Draw(canvas)

    def quad_tex(p3, tex):
        dst = [to_px(p) for p in p3]
        tw, th = tex.size
        co = persp_coeffs(dst, [(0, th), (tw, th), (tw, 0), (0, 0)])
        warped = tex.transform((W, W), Image.PERSPECTIVE, tuple(co), Image.Resampling.BICUBIC)
        mask = Image.new('L', (W, W), 0); ImageDraw.Draw(mask).polygon(dst, fill=255)
        canvas.paste(warped, (0, 0), mask)

    items = []
    for f in flaps:
        c = ((f['x0'] + f['x1']) / 2, (f['near'][0] + f['far'][0]) / 2, (f['near'][1] + f['far'][1]) / 2)
        items.append((rot_y(c, YAW)[2], 'flap', f))
    for dx, pins in discs:
        items.append((rot_y((dx, 0, 0), YAW)[2] + 0.02, 'disc', (dx, pins)))
    for _, kind, obj in sorted(items, key=lambda t: t[0]):
        if kind == 'flap':
            f = obj; x0, x1 = f['x0'], f['x1']; ny, nz = f['n']
            near, far = f['near'], f['far']
            if f['upper']:
                bl, br, tr, tl = (x0, *near), (x1, *near), (x1, *far), (x0, *far)
            else:
                tl, tr, br, bl = (x0, *near), (x1, *near), (x1, *far), (x0, *far)
            back = lambda p: (p[0], p[1] - ny * FLAP_T, p[2] - nz * FLAP_T)
            d.polygon([to_px(tr), to_px(br), to_px(back(br)), to_px(back(tr))], fill=f['edge'] + (255,))
            quad_tex([bl, br, tr, tl], f['tex'])
            d.line([to_px(bl), to_px(tl)], fill=(0xE4, 0xE4, 0xE8, 255), width=max(2, int(W * 0.0035)))   # left outline
            free = (tl, tr) if f['upper'] else (bl, br)
            d.line([to_px(free[0]), to_px(free[1])], fill=f['edge'] + (255,), width=max(2, int(W * 0.004)))
            d.line([to_px(br if f['upper'] else tr), to_px(tr if f['upper'] else br)], fill=f['edge'] + (255,), width=max(2, int(W * 0.0035)))
        else:
            dx, _ = obj                                        # the rotation axle: a thin rod through the unit
            p0 = to_px((dx - CARD_W, 0, 0)); p1 = to_px((dx + 0.12, 0, 0))
            d.line([p0, p1], fill=(0x9A, 0x9A, 0xA0, 255), width=max(3, int(W * 0.005)))
            r = W * 0.007; e = to_px((dx + 0.12, 0, 0))
            d.ellipse([e[0] - r, e[1] - r, e[0] + r, e[1] + r], fill=(0xD8, 0xD8, 0xDC, 255))
    return canvas.resize((size, size), Image.Resampling.LANCZOS)

def monochrome(fg: Image.Image) -> Image.Image:
    """Android 13 themed icon: only the alpha channel is used (tinted by the launcher).
    Bright parts (digits, panel edges) become opaque, the dark panel bodies stay faintly visible."""
    a = np.array(fg).astype(float)
    lum = a[:, :, :3].mean(axis=2)
    k = np.clip((lum - 40) / 215.0, 0, 1)
    alpha = a[:, :, 3] / 255.0 * (0.25 + 0.75 * k)
    out = np.zeros(a.shape, np.uint8)
    out[:, :, :3] = 255
    out[:, :, 3] = np.clip(alpha * 255, 0, 255).astype(np.uint8)
    return Image.fromarray(out, 'RGBA')

def main():
    global FILL_W
    res = ROOT / 'app' / 'src' / 'main' / 'res' / 'drawable-nodpi'
    # square / rounded-square masks: the artwork fills the whole 72dp window
    FILL_W = 0.648
    fg = render(432, bg=False)                    # 108dp adaptive layer @xxxhdpi, transparent
    fg.save(res / 'ic_launcher_foreground.png', optimize=True)
    monochrome(fg).save(res / 'ic_launcher_monochrome.png', optimize=True)
    # circular masks cut the corners of a wide artwork, so the round icon uses a smaller copy
    FILL_W = 0.50
    fg_round = render(432, bg=False)
    fg_round.save(res / 'ic_launcher_round_foreground.png', optimize=True)
    monochrome(fg_round).save(res / 'ic_launcher_round_monochrome.png', optimize=True)
    print('wrote the launcher icon layers')

if __name__ == '__main__':
    main()
