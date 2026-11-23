package jp.manus.flipdateclock

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/**
 * 太陽の見かけの黄経から、二十四節気などの日付（日本時間）を求める。
 * 立春＝315°、春分＝0°、夏至＝90°、秋分＝180°、冬至＝270°（入梅＝80°、半夏生＝100°）。
 * 簡易式で、誤差は十数分程度。2020〜2027年の春分・秋分・立春・夏至・冬至（40件）は、公表値と全て一致することを確認済み。
 * 境目（0時の前後十数分）にあたる年だけ、公表値と1日ずれる可能性がある。
 */
internal object SolarTerms {
    private fun julianDay(y: Int, m: Int, d: Int): Double {
        var year = y
        var month = m
        if (month <= 2) { year -= 1; month += 12 }
        val a = year / 100
        val b = 2 - a + a / 4
        return (365.25 * (year + 4716)).toInt() + (30.6001 * (month + 1)).toInt() + d + b - 1524.5
    }

    private fun mod360(x: Double): Double = ((x % 360.0) + 360.0) % 360.0

    private fun apparentLongitude(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        val l0 = 280.46646 + 36000.76983 * t + 0.0003032 * t * t
        val m = Math.toRadians(357.52911 + 35999.05029 * t - 0.0001537 * t * t)
        val c = (1.914602 - 0.004817 * t - 0.000014 * t * t) * sin(m) +
            (0.019993 - 0.000101 * t) * sin(2 * m) + 0.000289 * sin(3 * m)
        val omega = Math.toRadians(125.04 - 1934.136 * t)
        return mod360(l0 + c - 0.00569 - 0.00478 * sin(omega))
    }

    /** 探し始めの目安の日（月, 日）。 */
    private fun roughDate(longitude: Int): Pair<Int, Int> = when (longitude) {
        315 -> 2 to 4
        0 -> 3 to 20
        80 -> 6 to 11
        90 -> 6 to 21
        100 -> 7 to 2
        180 -> 9 to 23
        270 -> 12 to 22
        else -> throw IllegalArgumentException("unsupported longitude: $longitude")
    }

    /** [year] 年に、太陽の黄経が [longitude] 度になる日（日本時間）。 */
    fun dateOf(longitude: Int, year: Int): LocalDate {
        val (month, day) = roughDate(longitude)
        var jd = julianDay(year, month, day) + 0.5
        for (i in 0 until 30) {
            val diff = mod360(apparentLongitude(jd) - longitude + 180.0) - 180.0
            jd -= diff / 0.9856474
            if (abs(diff) < 1e-9) break
        }
        val jst = jd + 9.0 / 24.0 // 日本時間 = UT + 9時間
        val julianDayNumber = floor(jst + 0.5).toLong()
        return LocalDate.ofEpochDay(julianDayNumber - 2440588L) // 1970-01-01 の通日が 2440588
    }
}
