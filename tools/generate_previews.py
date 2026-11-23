#!/usr/bin/env python3
"""ウィジェット選択画面に出す「プレビュー画像」を生成する。

実際のウィジェットと同じ部品（グリフ画像・色・寸法）を使って、見た目をそのまま描く。
  ・時計 3種類：4×1 / 2×1（時刻のみ）/ 2×2（上：日付・曜日、下：時刻）
  ・カレンダー 1種類：4×6（月間。祝日＝赤文字、季節行事＝緑文字、どちらも背景なし）
ライト用は drawable-nodpi、ダーク用は drawable-night-nodpi に出力する（端末のモードに合わせて切り替わる）。

色は res/values/colors.xml と res/values-night/colors.xml から読むので、色を変えたら再生成すればよい。
寸法は layout/widget_clock.xml などの値（dp）に合わせてある。レイアウトを変えたら、ここも直すこと。

使い方: python3 tools/generate_previews.py   （Pillow と日本語フォント(Noto Sans CJK JP)が必要）
"""
import re
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
GLYPHS = RES / "drawable-nodpi"
S = 3  # 1dp = 3px（出力画像の細かさ）

FONT_REGULAR = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
FONT_BOLD = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"


# ------------------------------------------------------------------ 色
def read_colors(path: Path) -> dict:
    return {name: value for name, value in re.findall(r'<color name="([^"]+)">(#[0-9A-Fa-f]{6,8})</color>', path.read_text(encoding="utf-8"))}


def hex_to_rgba(value: str):
    value = value.lstrip("#")
    if len(value) == 6:
        value = "FF" + value
    a, r, g, b = (int(value[i:i + 2], 16) for i in (0, 2, 4, 6))
    return (r, g, b, a)


def theme(night: bool) -> dict:
    colors = read_colors(RES / "values/colors.xml")
    if night:
        colors.update(read_colors(RES / "values-night/colors.xml"))
    return {k: hex_to_rgba(v) for k, v in colors.items()}


# ------------------------------------------------------------------ 描画の部品
def px(dp: float) -> int:
    return int(round(dp * S))


_glyph_cache = {}


def glyph(name: str) -> Image.Image:
    if name not in _glyph_cache:
        _glyph_cache[name] = Image.open(GLYPHS / f"{name}.png").convert("RGBA")
    return _glyph_cache[name]


def tinted(img: Image.Image, color) -> Image.Image:
    """グリフ（白一色＋透明度）を、指定の色に染める。レイアウトの tint と同じ。"""
    alpha = img.split()[3]
    if color[3] != 255:
        alpha = alpha.point(lambda a: a * color[3] // 255)
    out = Image.new("RGBA", img.size, color[:3] + (0,))
    out.putalpha(alpha)
    return out


def fill(canvas: Image.Image, x, y, w, h, color):
    ImageDraw.Draw(canvas).rectangle([px(x), px(y), px(x + w) - 1, px(y + h) - 1], fill=color)


def put(canvas: Image.Image, name: str, x, y, w, h, color, mode="center"):
    """ImageView の scaleType に相当する配置。box は (x, y, w, h) [dp]。
    center=fitCenter / end=fitEnd（余白があれば下・右に寄せる）/ start=fitStart（上・左に寄せる）/ xy=fitXY"""
    g = glyph(name)
    gw, gh = g.size
    bw, bh = px(w), px(h)
    if mode == "xy":
        tw, th = bw, bh
    else:
        scale = min(bw / gw, bh / gh)
        tw, th = max(1, round(gw * scale)), max(1, round(gh * scale))
    img = tinted(g, color).resize((tw, th), Image.LANCZOS)
    ox = px(x) + (bw - tw) // 2
    oy = px(y) + (bh - th) // 2
    if mode == "end":
        ox, oy = px(x) + (bw - tw), px(y) + (bh - th)
    elif mode == "start":
        ox, oy = px(x), px(y)
    canvas.alpha_composite(img, (max(ox, 0), max(oy, 0)))


def new_canvas(w_dp, h_dp, color):
    return Image.new("RGBA", (px(w_dp), px(h_dp)), color)


# ------------------------------------------------------------------ 時計の部品
def flip_digit(canvas, digit, x, y, w, h, th):
    """時刻の1桁（幅38dp）：上半分と下半分の画像を、中央の線を挟んで並べる。"""
    half = h / 2
    put(canvas, f"seg7_{digit}_t", x, y, w, half, th["widget_text"], "end")
    put(canvas, f"seg7_{digit}_b", x, y + half, w, half, th["widget_text"], "start")
    fill(canvas, x, y + half - 0.5, w, 1, th["widget_time_panel"])  # 中央の1dpの区切り線


def time_row(canvas, panel_x, panel_w, y, h, th, text="1008"):
    """「10:08」。38dp×2 + 16dp(コロン) + 38dp×2 = 168dp を、パネルの中央に置く。"""
    total = 38 * 4 + 16
    x = panel_x + (panel_w - total) / 2
    for i, ch in enumerate(text):
        if i == 2:
            put(canvas, "seg14_colon", x, y, 16, h, th["widget_text"], "center")
            x += 16
        flip_digit(canvas, ch, x, y, 38, h, th)
        x += 38


def date_block(canvas, panel_x, panel_w, panel_y, panel_h, th, slash_w=18, day_color_key="widget_text"):
    """日付パネル：上の行（和暦 R08/11/20）と下の行（曜日 FRI）を、縦中央にそろえる。"""
    stack = 24 + 9 + 23
    top = panel_y + 3 + (panel_h - 6 - stack) / 2
    cells = [("era", "r")] + [("d", c) for c in "08"] + [("s", "/")] + [("d", c) for c in "11"] + [("s", "/")] + [("d", c) for c in "20"]
    widths = [18 if k != "s" else slash_w for k, _ in cells]
    x = panel_x + (panel_w - sum(widths)) / 2
    for (kind, ch), w in zip(cells, widths):
        if kind == "era":
            put(canvas, "seg14_r", x, top, w, 24, th["widget_text"], "center")
        elif kind == "d":
            put(canvas, f"seg7d_{ch}_t", x, top, w, 12, th["widget_text"], "end")
            put(canvas, f"seg7d_{ch}_b", x, top + 12, w, 12, th["widget_text"], "start")
        else:
            put(canvas, "seg14_slash", x, top, w, 24, th["widget_text"], "xy" if slash_w != 18 else "center")
        x += w
    # 曜日（FRI）：17×20dp のセルが3つ
    x = panel_x + (panel_w - 17 * 3) / 2
    y = top + 24 + 9 + (23 - 20) / 2
    for ch in "fri":
        put(canvas, f"seg14_{ch}", x, y, 17, 20, th[day_color_key], "center")
        x += 17


# ------------------------------------------------------------------ 時計 3種類
def render_clock_4x1(th):
    w, h = 340, 80
    c = new_canvas(w, h, th["widget_time_panel"])
    panel = (w - 2) / 2
    fill(c, 0, 0, panel, h, th["widget_date_panel"])
    date_block(c, 0, panel, 0, h, th)
    fill(c, panel, 0, 2, h, th["widget_divider"])
    time_row(c, panel + 2, panel, 0, h, th)
    return c


def render_clock_2x1(th):
    w, h = 176, 80
    c = new_canvas(w, h, th["widget_time_panel"])
    time_row(c, 0, w, 0, h, th)
    return c


def render_clock_2x2(th):
    w, h = 176, 176
    c = new_canvas(w, h, th["widget_time_panel"])
    half = h / 2
    fill(c, 0, 0, w, half, th["widget_date_panel"])
    date_block(c, 0, w, 0, half, th, slash_w=14)
    time_row(c, 0, w, half, half, th)
    return c


# ------------------------------------------------------------------ カレンダー
def font(path, size_dp):
    return ImageFont.truetype(path, px(size_dp), index=0)


def text_w(draw, text, fnt):
    return draw.textlength(text, font=fnt)


def draw_text(canvas, x, y, text, fnt, color, anchor="la"):
    ImageDraw.Draw(canvas).text((px(x), px(y)), text, font=fnt, fill=color, anchor=anchor)


def ellipsize(draw, text, fnt, max_px):
    if text_w(draw, text, fnt) <= max_px:
        return text
    while text and text_w(draw, text + "…", fnt) > max_px:
        text = text[:-1]
    return text + "…"


def mix(fg, bg, ratio):
    """fg を ratio（0〜1）の濃さで bg に重ねた色。"""
    return tuple(int(round(f * ratio + b * (1 - ratio))) for f, b in zip(fg[:3], bg[:3])) + (255,)


def readable_on(bg):
    lum = (0.299 * bg[0] + 0.587 * bg[1] + 0.114 * bg[2]) / 255.0
    return (17, 17, 17, 255) if lum > 0.6 else (255, 255, 255, 255)


def render_calendar(th):
    import calendar as pycal
    from datetime import date, timedelta
    w, h = 340, 480
    c = new_canvas(w, h, th["widget_time_panel"])
    d = ImageDraw.Draw(c)
    pad = 4
    f_title = font(FONT_BOLD, 16)
    f_small = font(FONT_REGULAR, 13)
    f_todo = font(FONT_REGULAR, 12)
    f_arrow = font(FONT_REGULAR, 24)
    f_week = font(FONT_REGULAR, 11)
    f_day = font(FONT_REGULAR, 11)
    f_chip = font(FONT_REGULAR, 9)
    ink = th["widget_text"]

    # ヘッダー（40dp）：‹ タイトル 今日 › ToDo ＋
    inner_w = w - pad * 2
    fixed = 36 + 44 + 36 + 48 + 36
    title_w = inner_w - fixed
    x = pad
    cy = pad + 20
    draw_text(c, x + 18, cy - 1, "‹", f_arrow, ink, "mm"); x += 36
    draw_text(c, x + title_w / 2, cy, "2026年11月", f_title, ink, "mm"); x += title_w
    draw_text(c, x + 22, cy, "今日", f_small, ink, "mm"); x += 44
    draw_text(c, x + 18, cy - 1, "›", f_arrow, ink, "mm"); x += 36
    draw_text(c, x + 24, cy, "ToDo", f_todo, ink, "mm"); x += 48
    draw_text(c, x + 18, cy - 1, "＋", f_arrow, th["widget_accent"], "mm")

    # 曜日（22dp）
    col_w = inner_w / 7
    wy = pad + 40
    for i, label in enumerate("日月火水木金土"):
        color = th["widget_sun"] if i == 0 else th["widget_sat"] if i == 6 else ink
        draw_text(c, pad + col_w * i + col_w / 2, wy + 11, label, f_week, color, "mm")

    # 月間グリッド（6週）
    grid_y = wy + 22
    row_h = (h - pad - grid_y) / 6
    first = date(2026, 11, 1)
    start = first - timedelta(days=(first.weekday() + 1) % 7)  # 日曜始まり
    today = date(2026, 11, 20)
    holidays = {date(2026, 11, 3): "文化の日", date(2026, 11, 23): "勤労感謝の日"}
    seasonal = {date(2026, 11, 15): ["七五三"]}  # 季節行事：緑の文字、背景なし
    # 見本の予定・ToDo（種類の見分けがつくように）
    chips = {
        date(2026, 11, 5): [("会議", (63, 81, 181, 255))],
        date(2026, 11, 12): [("歯科", (3, 155, 229, 255))],
        date(2026, 11, 14): [("▶ 出張", None)],
        date(2026, 11, 18): [("旅行の計画", (51, 182, 121, 255)), ("☐ 買い物", None)],
        date(2026, 11, 20): [("ランチ", (246, 191, 38, 255))],
        date(2026, 11, 25): [("〆 レポート", None)],
        date(2026, 11, 27): [("▶ 大掃除", None)],
    }
    for n in range(42):
        day = start + timedelta(days=n)
        r, col = divmod(n, 7)
        cx = pad + col_w * col
        cy0 = grid_y + row_h * r
        in_month = day.month == 11
        is_today = day == today
        bg = th["widget_cell_today"] if is_today else th["widget_cell"] if in_month else th["widget_cell_other"]
        stroke = th["widget_today_stroke"] if is_today else th["widget_cell_stroke"]
        sw = 1.5 if is_today else 0.5
        d.rectangle([px(cx), px(cy0), px(cx + col_w) - 1, px(cy0 + row_h) - 1], fill=bg, outline=stroke, width=max(1, px(sw)))
        # 日付の数字
        sun = day in holidays or day.weekday() == 6
        base = th["widget_sun"] if sun else th["widget_sat"] if day.weekday() == 5 else ink
        if not in_month:
            base = mix(base, bg, 0.4)  # アプリ本体と同じ、40%の濃さ
        draw_text(c, cx + 3.5, cy0 + 1.5, str(day.day), f_day, base, "la")
        # 札（祝日 → 予定 → ToDo、最大3行）
        items = []
        if day in holidays:
            items.append((holidays[day], None, th["widget_sun"]))  # 祝日：赤い文字、背景なし
        for name in seasonal.get(day, []):
            items.append((name, None, th["widget_event_green"]))  # 季節行事：緑の文字、背景なし
        for label, color in chips.get(day, []):
            if color is None:
                items.append((label, th["widget_neutral_chip"], th["widget_neutral_chip_text"]))
            else:
                items.append((label, color, readable_on(color)))
        y = cy0 + 1.5 + 13
        for label, bgc, fgc in items[:3]:
            chip_h = 11
            x0, x1 = cx + 1.5, cx + col_w - 1.5
            if bgc is not None:
                d.rectangle([px(x0), px(y), px(x1) - 1, px(y + chip_h) - 1], fill=bgc)
            tx = x0 + 2
            if label.startswith("☐ "):
                box = 6
                d.rectangle([px(tx), px(y + (chip_h - box) / 2), px(tx + box), px(y + (chip_h + box) / 2)],
                            outline=fgc, width=max(1, S // 2))
                tx += box + 2
                label = label[2:]
            text = ellipsize(d, label, f_chip, px(x1 - tx - 2))
            draw_text(c, tx, y + chip_h / 2, text, f_chip, fgc, "lm")
            y += chip_h + 1
    return c


# ------------------------------------------------------------------ 出力
JOBS = {
    "preview_clock_4x1": render_clock_4x1,
    "preview_clock_2x1": render_clock_2x1,
    "preview_clock_2x2": render_clock_2x2,
    "preview_calendar": render_calendar,
}


def main():
    for night, folder in ((False, "drawable-nodpi"), (True, "drawable-night-nodpi")):
        out_dir = RES / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        th = theme(night)
        for name, render in JOBS.items():
            img = render(th).convert("RGB")
            img.save(out_dir / f"{name}.png", optimize=True)
            print(f"{folder}/{name}.png  {img.size[0]}x{img.size[1]}")


if __name__ == "__main__":
    main()
