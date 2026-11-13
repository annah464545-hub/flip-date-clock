#!/usr/bin/env python3
"""Generate the widget layouts and flip animations from tools/widget_clock_template.xml.

The speed setting (settings screen) switches between 5 layouts, because a
RemoteViews cannot change animation timings at run time.

Flip timing is per 2-digit unit (year / month / day / hour / minute): the tens
digits of every unit start together, and the units digits start STAGGER_MS
later. Digits that do not change simply do not move.

Edit DURATIONS_MS / STAGGER_MS and run:  python3 tools/generate_layouts.py
(Keep DURATIONS_MS in sync with the labels in SettingsActivity.kt.)
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app" / "src" / "main" / "res"
TEMPLATE = ROOT / "tools" / "widget_clock_template.xml"
DURATIONS_MS = [80, 120, 170, 260, 400]   # speed 0..4 (2 = normal -> widget_clock.xml)
STAGGER_MS = 100                           # units digit starts this much later than the tens digit
KIND = ["十の位", "一の位"]
POSITIONS = 2                              # 0 = tens digit, 1 = units digit

OUT = '''<!-- 上半分のパタン：中央線を軸に上半分が下へ畳まれる（速さ{speed} {d}ms / {kind}は{off}ms遅れ） -->
<set xmlns:android="http://schemas.android.com/apk/res/android" android:shareInterpolator="false" android:fillAfter="true">
    <scale
        android:fromXScale="1.0" android:toXScale="1.0"
        android:fromYScale="1.0" android:toYScale="0.0"
        android:pivotX="50%" android:pivotY="100%"
        android:interpolator="@android:anim/accelerate_interpolator"
        android:startOffset="{off}" android:duration="{d}" />
</set>
'''
IN = '''<!-- 下半分のパタン：上半分が畳み終わった後、中央線から下半分が降りて着地する（速さ{speed} {d}ms / {kind}は{off}ms遅れ） -->
<set xmlns:android="http://schemas.android.com/apk/res/android" android:shareInterpolator="false" android:fillAfter="true">
    <scale
        android:fromXScale="1.0" android:toXScale="1.0"
        android:fromYScale="0.0" android:toYScale="1.0"
        android:pivotX="50%" android:pivotY="0%"
        android:interpolator="@android:anim/decelerate_interpolator"
        android:startOffset="{start}" android:duration="{d}" />
</set>
'''

def main():
    template = TEMPLATE.read_text(encoding="utf-8")
    (RES / "anim").mkdir(parents=True, exist_ok=True)
    for speed, d in enumerate(DURATIONS_MS):
        for pos in range(POSITIONS):
            off = STAGGER_MS * pos  # tens: 0, units: STAGGER_MS
            (RES / "anim" / f"widget_fold_out_s{speed}_p{pos}.xml").write_text(
                OUT.format(speed=speed, d=d, kind=KIND[pos], off=off), encoding="utf-8")
            (RES / "anim" / f"widget_fold_in_s{speed}_p{pos}.xml").write_text(
                IN.format(speed=speed, d=d, kind=KIND[pos], off=off, start=off + d), encoding="utf-8")

        def fill(match):
            block = match.group(0)
            pos = int(re.search(r"(?:date|time)_digit_(\d)_top", block).group(1)) % 2  # even index = tens digit
            return (block.replace("@anim/@@OUT@@", f"@anim/widget_fold_out_s{speed}_p{pos}")
                         .replace("@anim/@@IN@@", f"@anim/widget_fold_in_s{speed}_p{pos}"))

        text = re.sub(r'<FrameLayout android:layout_width="\d+dp" android:layout_height="(?:match_parent|\d+dp)">\s*'
                      r'<LinearLayout.*?</LinearLayout>\s*<ImageView[^>]*/>\s*</FrameLayout>',
                      fill, template, flags=re.S)
        name = "widget_clock.xml" if speed == 2 else f"widget_clock_s{speed}.xml"
        (RES / "layout" / name).write_text(text, encoding="utf-8")
    print("generated", len(DURATIONS_MS), "layouts and", len(DURATIONS_MS) * POSITIONS * 2, "animations")

if __name__ == "__main__":
    main()
