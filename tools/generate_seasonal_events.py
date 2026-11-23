#!/usr/bin/env python3
"""季節行事の表（tools/seasonal_events.xlsx）から、アプリが表示する行事のデータ（SeasonalEventData.kt）を生成する。

・表の「チェック」列が ☑ の行だけが、カレンダーに緑の文字で表示される。
・表示名は、「行事・記載内容」の（ ）より前の部分（例：「七夕（しちせき）」→「七夕」）。
・日付の決め方は、「時期・日付の目安」の文字ごとに、下の RULES で決めている。
  新しい行事にチェックを入れたいときは、その行の日付の文字が RULES にあれば、表を更新して、このスクリプトを実行するだけ。
  RULES にない行にチェックを入れると、エラーで知らせる（日付の決め方を追加する必要がある）。

使い方:  python3 tools/generate_seasonal_events.py     （openpyxl が必要）
"""
import re
import sys
import warnings
from datetime import datetime, timedelta
from pathlib import Path

import openpyxl

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "tools/seasonal_events.xlsx"
OUT = ROOT / "app/src/main/java/jp/manus/flipdateclock/SeasonalEventData.kt"

F = lambda m, d: f"SeasonalRule.Fixed({m}, {d})"
NTH = lambda m, n, dow: f"SeasonalRule.NthWeekday({m}, {n}, DayOfWeek.{dow})"
SOLAR = lambda lon, off=0: f"SeasonalRule.SolarTerm({lon}, {off})"

# 「時期・日付の目安」の文字 → 日付の決め方（複数あれば、そのどれにも表示する）
RULES = {
    "1月4日頃": ["SeasonalRule.WorkStart(1, 4)"],          # 仕事始め：1/4。土日なら次の月曜
    "1月7日": [F(1, 7)],
    "1月11日": [F(1, 11)],
    "1月15日": [F(1, 15)],
    "2月3日頃": [SOLAR(315, -1)],                           # 節分：立春の前日
    "2月4日頃": [SOLAR(315)],                               # 立春：太陽の黄経315°
    "2月8日（または12月8日）": [F(2, 8), F(12, 8)],
    "2月14日": [F(2, 14)],
    "3月3日": [F(3, 3)],
    "3月14日": [F(3, 14)],
    "4月1日": [F(4, 1)],
    "4月8日": [F(4, 8)],
    "5月2日頃": [SOLAR(315, 87)],                           # 八十八夜：立春から88日目
    "5月5日": [F(5, 5)],
    "5月第2日曜": [NTH(5, 2, "SUNDAY")],
    "6月1日": [F(6, 1)],
    "6月11日頃": [SOLAR(80)],                               # 入梅：太陽の黄経80°
    "6月第3日曜": [NTH(6, 3, "SUNDAY")],
    "6月21日頃": [SOLAR(90)],                               # 夏至：太陽の黄経90°
    "6月30日": [F(6, 30)],
    "7月2日頃": [SOLAR(100)],                               # 半夏生：太陽の黄経100°
    "7月7日": [F(7, 7)],
    "8月15日": [F(8, 15)],
    "8月23日・24日頃": [F(8, 23), F(8, 24)],
    "9月1日": [F(9, 1)],
    "9月9日": [F(9, 9)],
    "10月1日": [F(10, 1)],
    "10月31日": [F(10, 31)],
    "11月15日": [F(11, 15)],
    "12月13日": [F(12, 13)],
    "12月22日頃": [SOLAR(270)],                             # 冬至：太陽の黄経270°
    "12月25日": [F(12, 25)],                                # クリスマス（表では、Excelが日付に自動変換している）
    "12月31日": [F(12, 31)],
}
# まだ日付の決め方を作っていない行事（旧暦・曜日の巡り・期間など）。チェックを入れるとエラーになる：
#   お彼岸（春・秋）、土用の丑の日、お盆、十五夜、十三夜、酉の市


def date_text(value) -> str:
    """日付の目安の文字。Excelが日付に自動変換してしまったセル（クリスマス）は、「◯月◯日」に戻す。"""
    if isinstance(value, datetime):
        return f"{value.month}月{value.day}日"
    text = str(value).strip()
    if re.fullmatch(r"\d{5}", text):  # Excelの日付のシリアル値（例：46381 → 12月25日）
        d = datetime(1899, 12, 30) + timedelta(days=int(text))
        return f"{d.month}月{d.day}日"
    return text


def short_name(name: str) -> str:
    return re.split(r"[（(]", str(name).strip())[0]


def main() -> int:
    warnings.simplefilter("ignore")
    sheet = openpyxl.load_workbook(SRC)["行事一覧"]
    events, errors = [], []
    for row_no, row in enumerate(sheet.iter_rows(min_row=2, values_only=True), start=2):
        check, _season, _month, when, name = row[0], row[1], row[2], row[3], row[4]
        if str(check).strip() != "☑" or not name:
            continue
        key = date_text(when)
        rules = RULES.get(key)
        if rules is None:
            errors.append(f"  {row_no}行目「{name}」: 日付の決め方（{key}）が、RULES にありません")
            continue
        events.append((short_name(name), rules))
    if errors:
        print("エラー：チェックが入っているのに、日付の決め方がない行があります。\n" + "\n".join(errors), file=sys.stderr)
        return 1

    lines = [
        "package jp.manus.flipdateclock",
        "",
        "import java.time.DayOfWeek",
        "",
        "// 自動生成：tools/generate_seasonal_events.py（元の表：tools/seasonal_events.xlsx の、チェック ☑ の行）。",
        "// 直接編集せず、表を直してから、スクリプトを実行して作り直すこと。",
        "internal object SeasonalEventData {",
        "    val events: List<SeasonalEvent> = listOf(",
    ]
    for name, rules in events:
        lines.append(f'        SeasonalEvent("{name}", listOf({", ".join(rules)})),')
    lines += ["    )", "}", ""]
    OUT.write_text("\n".join(lines), encoding="utf-8")
    print(f"{len(events)} 件の行事を書き出しました → {OUT.relative_to(ROOT)}")
    for name, rules in events:
        print(f"  ・{name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
