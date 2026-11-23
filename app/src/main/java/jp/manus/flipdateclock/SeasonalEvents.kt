package jp.manus.flipdateclock

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** 行事の日付の決め方。 */
internal sealed class SeasonalRule {
    /** [year] 年の、この行事の日付。 */
    abstract fun dateIn(year: Int): LocalDate

    /** 毎年同じ月日（バレンタインデー 2/14 など）。 */
    class Fixed(private val month: Int, private val day: Int) : SeasonalRule() {
        override fun dateIn(year: Int): LocalDate = LocalDate.of(year, month, day)
    }

    /** 第◯◯曜日（母の日＝5月第2日曜 など）。 */
    class NthWeekday(private val month: Int, private val nth: Int, private val dayOfWeek: DayOfWeek) : SeasonalRule() {
        override fun dateIn(year: Int): LocalDate =
            LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(nth, dayOfWeek))
    }

    /** その月日以降の、最初の平日（仕事始め＝1/4。土日なら、次の月曜）。 */
    class WorkStart(private val month: Int, private val day: Int) : SeasonalRule() {
        override fun dateIn(year: Int): LocalDate {
            var date = LocalDate.of(year, month, day)
            while (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) date = date.plusDays(1)
            return date
        }
    }

    /** 太陽の黄経で決まる日（立春・夏至・冬至など）から、[offsetDays] 日ずらした日（節分＝立春の前日 など）。 */
    class SolarTerm(private val longitude: Int, private val offsetDays: Int) : SeasonalRule() {
        override fun dateIn(year: Int): LocalDate = SolarTerms.dateOf(longitude, year).plusDays(offsetDays.toLong())
    }
}

/** 季節行事1つ。[name] を、[rules] のいずれかに当たる日に表示する（針供養 2/8 と 12/8 のように、複数の日がある行事もある）。 */
internal class SeasonalEvent(val name: String, val rules: List<SeasonalRule>)

/**
 * カレンダーに緑の文字で表示する、季節行事。何を表示するかは、元の表（tools/seasonal_events.xlsx）の
 * チェック（☑）で決まり、tools/generate_seasonal_events.py が SeasonalEventData.kt に書き出す。
 */
internal object SeasonalEvents {
    private val tables = HashMap<Int, Map<LocalDate, List<String>>>()

    @Synchronized
    private fun table(year: Int): Map<LocalDate, List<String>> = tables.getOrPut(year) {
        val map = HashMap<LocalDate, MutableList<String>>()
        for (event in SeasonalEventData.events) {
            for (rule in event.rules) {
                val date = try { rule.dateIn(year) } catch (_: Exception) { continue }
                val names = map.getOrPut(date) { ArrayList() }
                if (event.name !in names) names.add(event.name)
            }
        }
        map
    }

    /** [date] の季節行事の名前（なければ空）。 */
    fun namesFor(date: LocalDate): List<String> = table(date.year)[date].orEmpty()
}
