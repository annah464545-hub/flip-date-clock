package jp.manus.flipdateclock

import java.time.DayOfWeek

// 自動生成：tools/generate_seasonal_events.py（元の表：tools/seasonal_events.xlsx の、チェック ☑ の行）。
// 直接編集せず、表を直してから、スクリプトを実行して作り直すこと。
internal object SeasonalEventData {
    val events: List<SeasonalEvent> = listOf(
        SeasonalEvent("仕事始め", listOf(SeasonalRule.WorkStart(1, 4))),
        SeasonalEvent("節分", listOf(SeasonalRule.SolarTerm(315, -1))),
        SeasonalEvent("バレンタインデー", listOf(SeasonalRule.Fixed(2, 14))),
        SeasonalEvent("ひな祭り", listOf(SeasonalRule.Fixed(3, 3))),
        SeasonalEvent("ホワイトデー", listOf(SeasonalRule.Fixed(3, 14))),
        SeasonalEvent("エイプリルフール", listOf(SeasonalRule.Fixed(4, 1))),
        SeasonalEvent("母の日", listOf(SeasonalRule.NthWeekday(5, 2, DayOfWeek.SUNDAY))),
        SeasonalEvent("父の日", listOf(SeasonalRule.NthWeekday(6, 3, DayOfWeek.SUNDAY))),
        SeasonalEvent("夏至", listOf(SeasonalRule.SolarTerm(90, 0))),
        SeasonalEvent("七夕", listOf(SeasonalRule.Fixed(7, 7))),
        SeasonalEvent("防災の日", listOf(SeasonalRule.Fixed(9, 1))),
        SeasonalEvent("ハロウィン", listOf(SeasonalRule.Fixed(10, 31))),
        SeasonalEvent("七五三", listOf(SeasonalRule.Fixed(11, 15))),
        SeasonalEvent("冬至", listOf(SeasonalRule.SolarTerm(270, 0))),
        SeasonalEvent("クリスマス", listOf(SeasonalRule.Fixed(12, 25))),
        SeasonalEvent("大晦日", listOf(SeasonalRule.Fixed(12, 31))),
    )
}
