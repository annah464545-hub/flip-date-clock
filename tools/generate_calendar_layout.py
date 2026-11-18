#!/usr/bin/env python3
"""カレンダーウィジェット(widget_calendar.xml)を生成する。

6週 × 7日 = 42マスの月間グリッド。1マスは「日付」1つ + 「予定のチップ」3つ。
RemoteViews で使えるビューは限られる(素の View は不可)ため、TextView / LinearLayout だけで組む。
ID は cal_cell_N / cal_day_N / cal_ev_N_K (N=0..41, K=0..2)。Kotlin 側(CalendarWidget)が同じ名前で参照する。

使い方: python3 tools/generate_calendar_layout.py
"""
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "app/src/main/res/layout/widget_calendar.xml"
SLOTS = 3

HEAD = '''<?xml version="1.0" encoding="utf-8"?>
<!-- tools/generate_calendar_layout.py で生成。直接編集せず、スクリプトを直してから再生成すること。 -->
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/cal_root"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:orientation="vertical"
    android:padding="4dp"
    android:background="@color/widget_time_panel">

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="40dp"
        android:orientation="horizontal"
        android:gravity="center_vertical">
        <TextView android:id="@+id/cal_prev" android:layout_width="36dp" android:layout_height="match_parent"
            android:gravity="center" android:text="‹" android:textSize="24sp" android:textColor="@color/widget_text"
            android:background="?android:attr/selectableItemBackground" />
        <TextView android:id="@+id/cal_title" android:layout_width="0dp" android:layout_height="match_parent"
            android:layout_weight="1" android:gravity="center" android:textStyle="bold" android:textSize="16sp"
            android:textColor="@color/widget_text" android:text="" />
        <TextView android:id="@+id/cal_today" android:layout_width="44dp" android:layout_height="match_parent"
            android:gravity="center" android:text="今日" android:textSize="13sp" android:textColor="@color/widget_text"
            android:background="?android:attr/selectableItemBackground" />
        <TextView android:id="@+id/cal_next" android:layout_width="36dp" android:layout_height="match_parent"
            android:gravity="center" android:text="›" android:textSize="24sp" android:textColor="@color/widget_text"
            android:background="?android:attr/selectableItemBackground" />
        <TextView android:id="@+id/cal_todo" android:layout_width="48dp" android:layout_height="match_parent"
            android:gravity="center" android:text="ToDo" android:textSize="12sp" android:textColor="@color/widget_text"
            android:background="?android:attr/selectableItemBackground" />
        <TextView android:id="@+id/cal_add" android:layout_width="36dp" android:layout_height="match_parent"
            android:gravity="center" android:text="＋" android:textSize="24sp" android:textColor="@color/widget_accent"
            android:background="?android:attr/selectableItemBackground" />
    </LinearLayout>

    <TextView android:id="@+id/cal_notice" android:layout_width="match_parent" android:layout_height="wrap_content"
        android:visibility="gone" android:padding="6dp" android:textSize="12sp" android:textColor="@color/widget_text"
        android:background="@color/widget_notice_bg" android:text="カレンダーの権限が必要です。ここをタップして許可してください。" />

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="22dp"
        android:orientation="horizontal">
'''

WEEKDAYS = [("日", "@color/widget_sun"), ("月", "@color/widget_text"), ("火", "@color/widget_text"),
            ("水", "@color/widget_text"), ("木", "@color/widget_text"), ("金", "@color/widget_text"),
            ("土", "@color/widget_sat")]


def weekday_row() -> str:
    out = []
    for label, color in WEEKDAYS:
        out.append(
            f'        <TextView android:layout_width="0dp" android:layout_height="match_parent" android:layout_weight="1"\n'
            f'            android:gravity="center" android:text="{label}" android:textSize="11sp" android:textColor="{color}" />\n')
    return "".join(out) + "    </LinearLayout>\n\n"


def cell(n: int) -> str:
    s = (
        f'            <LinearLayout android:id="@+id/cal_cell_{n}" android:layout_width="0dp" android:layout_height="match_parent"\n'
        f'                android:layout_weight="1" android:orientation="vertical" android:padding="1dp"\n'
        f'                android:background="@drawable/calendar_cell">\n'
        f'                <TextView android:id="@+id/cal_day_{n}" android:layout_width="wrap_content" android:layout_height="wrap_content"\n'
        f'                    android:layout_marginStart="2dp" android:includeFontPadding="false" android:textSize="11sp"\n'
        f'                    android:textColor="@color/widget_text" android:text="" />\n')
    for k in range(SLOTS):
        s += (
            f'                <TextView android:id="@+id/cal_ev_{n}_{k}" android:layout_width="match_parent" android:layout_height="wrap_content"\n'
            f'                    android:layout_marginTop="1dp" android:paddingStart="2dp" android:paddingEnd="2dp"\n'
            f'                    android:includeFontPadding="false" android:maxLines="1" android:ellipsize="end" android:textSize="9sp"\n'
            f'                    android:textColor="@color/widget_text" android:visibility="gone" android:text="" />\n')
    s += '            </LinearLayout>\n'
    return s


def main() -> None:
    parts = [HEAD, weekday_row()]
    parts.append('    <LinearLayout android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1"\n'
                 '        android:orientation="vertical">\n')
    for row in range(6):
        parts.append('        <LinearLayout android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1"\n'
                     '            android:orientation="horizontal">\n')
        for col in range(7):
            parts.append(cell(row * 7 + col))
        parts.append('        </LinearLayout>\n')
    parts.append('    </LinearLayout>\n</LinearLayout>\n')
    OUT.write_text("".join(parts), encoding="utf-8")
    print(f"generated {OUT.name}")


if __name__ == "__main__":
    main()
