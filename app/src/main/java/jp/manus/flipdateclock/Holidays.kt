package jp.manus.flipdateclock

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 祝日のデータ。時計も、カレンダーも、ここの祝日を使う（Googleカレンダーの祝日カレンダーは使わない）。
 *
 * ・データの元は、内閣府の「国民の祝日」CSV。
 * ・確定していない未来の祝日は出さない。CSVに入っている年の範囲だけを、正しいものとして扱う。
 *   内閣府は、毎年2月1日ごろに、翌年までの祝日（春分の日・秋分の日を含む）を確定して、CSVを更新する。
 * ・そのため、毎年2月1日からは、「翌年まで入ったデータ」が取れるまで、毎日取りにいく。取れたら、次の2月1日まで取りにいかない。
 */
internal object HolidayRepository {
    private const val URL_CSV = "https://www8.cao.go.jp/chosei/shukujitsu/syukujitsu.csv"
    private const val PREF = "holidays"
    private const val KEY_LAST_OK_DATE = "last_ok_date" // 最後にCSVを取得できた日（年月日）
    private const val KEY_LAST_FAIL_AT = "last_fail_at" // 最後に通信に失敗した時刻
    private const val RETRY_AFTER_FAIL_MS = 60 * 60 * 1000L // 通信に失敗したときの、再試行までの間隔（1時間）
    private const val MIN_ENTRIES = 100 // 取得したCSVが、これより少なければ、壊れたデータとみなす

    private val fetching = AtomicBoolean(false)
    private val DATE_KEY = Regex("""^\d{4}/\d{1,2}/\d{1,2}$""")

    /** 保存してある祝日の一覧と、含まれている年の範囲。 */
    private class Snapshot(val names: Map<String, String>, val minYear: Int, val maxYear: Int)

    @Volatile private var snapshot: Snapshot? = null

    private fun load(context: Context): Snapshot {
        val names = HashMap<String, String>()
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).all.forEach { (key, value) ->
            if (value is String && DATE_KEY.matches(key)) names[key] = value
        }
        val years = names.keys.map { it.substringBefore('/').toInt() }
        return Snapshot(names, years.minOrNull() ?: 0, years.maxOrNull() ?: 0)
    }

    private fun current(context: Context): Snapshot = snapshot ?: load(context).also { snapshot = it }

    /** 内閣府のCSVでは、振替休日が、ただの「休日」という名前で入っている。わかりやすく直す。 */
    private fun displayName(name: String): String = if (name == "休日") "振替休日" else name

    /**
     * [date] の祝日名。祝日でなければ、また、まだ確定していない日なら null。
     * 内閣府のデータが取れていれば、その年の範囲だけ。一度も取れていないときは、現在の年までを計算式で補う。
     */
    fun nameFor(context: Context, date: LocalDate): String? {
        val snap = current(context)
        val name = if (snap.maxYear > 0) {
            if (date.year < snap.minYear || date.year > snap.maxYear) null
            else snap.names["${date.year}/${date.monthValue}/${date.dayOfMonth}"]
        } else {
            if (date.year > LocalDate.now().year) null else JapaneseHolidays.nameFor(date)
        }
        return name?.let { displayName(it) }
    }

    /**
     * 必要なときだけ、祝日データを取りにいく。呼ぶ側は、気にせず何度呼んでもよい。
     *  ・一度もデータがないとき
     *  ・毎年2月1日以降で、翌年までのデータがまだ入っていないとき（取れるまで、1日1回）
     * 通信に失敗したときは、1時間あけて、また試す。取得に失敗しても、今あるデータはそのまま残す。
     */
    fun refreshIfNeeded(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val snap = current(app)
        val today = LocalDate.now()
        val needed = snap.maxYear == 0 ||
            (!today.isBefore(LocalDate.of(today.year, 2, 1)) && snap.maxYear < today.year + 1)
        if (!needed) return
        if (prefs.getString(KEY_LAST_OK_DATE, null) == today.toString()) return // 今日はもう取った。続きは明日
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST_FAIL_AT, 0L) < RETRY_AFTER_FAIL_MS) return
        if (!fetching.compareAndSet(false, true)) return
        Thread {
            try { fetch(app, prefs) } finally { fetching.set(false) }
        }.start()
    }

    /** CSVの各行（「2026/1/1,元日」）を読み取る。日付は「年/月/日」（0埋めなし）にそろえる。 */
    private fun parse(lines: List<String>): Map<String, String> {
        val result = HashMap<String, String>()
        lines.drop(1).forEach { line ->
            val parts = line.split(',', limit = 2)
            if (parts.size != 2) return@forEach
            val ymd = parts[0].trim().replace('-', '/').split('/')
            val name = parts[1].trim().trim('"')
            if (ymd.size != 3 || name.isEmpty()) return@forEach
            val y = ymd[0].toIntOrNull() ?: return@forEach
            val m = ymd[1].toIntOrNull() ?: return@forEach
            val d = ymd[2].toIntOrNull() ?: return@forEach
            result["$y/$m/$d"] = name
        }
        return result
    }

    private fun fetch(context: Context, prefs: SharedPreferences) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(URL_CSV).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
            }
            val entries = parse(conn.inputStream.bufferedReader(Charset.forName("MS932")).readLines())
            val maxYear = entries.keys.maxOfOrNull { it.substringBefore('/').toInt() } ?: 0
            // エラーページなどを、正しいデータと取り違えて、今あるデータを消さないようにする
            if (entries.size < MIN_ENTRIES || maxYear < LocalDate.now().year) throw IllegalStateException("unexpected data")
            val edit = prefs.edit().clear()
            entries.forEach { (key, name) -> edit.putString(key, name) }
            edit.putString(KEY_LAST_OK_DATE, LocalDate.now().toString())
            edit.apply()
            snapshot = null
            val manager = AppWidgetManager.getInstance(context)
            FlipClockWidget.updateAll(context, manager, manager.getAppWidgetIds(ComponentName(context, FlipClockWidget::class.java)))
            CalendarWidget.refreshAll(context)
        } catch (_: Exception) {
            prefs.edit().putLong(KEY_LAST_FAIL_AT, System.currentTimeMillis()).apply()
        } finally {
            conn?.disconnect()
        }
    }
}

/**
 * 内閣府のデータが、一度も取れていない（初回でオフラインなど）ときだけ使う、祝日の計算式。1980〜2099年向け。
 * 確定していない未来の祝日を出さないよう、呼び出し側（HolidayRepository）が、現在の年までに限っている。
 */
internal object JapaneseHolidays {
    private fun nthMonday(y: Int, m: Int, n: Int): Int =
        LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, DayOfWeek.MONDAY)).dayOfMonth

    private fun shunbun(y: Int) = (20.8431 + 0.242194 * (y - 1980) - ((y - 1980) / 4)).toInt()
    private fun shuubun(y: Int) = (23.2488 + 0.242194 * (y - 1980) - ((y - 1980) / 4)).toInt()

    private fun baseName(d: LocalDate): String? {
        val y = d.year; val m = d.monthValue; val day = d.dayOfMonth
        if (y < 1980) return null
        return when (m) {
            1 -> when {
                day == 1 -> "元日"
                y >= 2000 && day == nthMonday(y, 1, 2) -> "成人の日"
                y < 2000 && day == 15 -> "成人の日"
                else -> null
            }
            2 -> when {
                day == 11 -> "建国記念の日"
                y >= 2020 && day == 23 -> "天皇誕生日"
                else -> null
            }
            3 -> if (day == shunbun(y)) "春分の日" else null
            4 -> if (day == 29) (if (y >= 2007) "昭和の日" else if (y >= 1989) "みどりの日" else "天皇誕生日") else null
            5 -> when {
                y == 2019 && day == 1 -> "天皇の即位の日"
                day == 3 -> "憲法記念日"
                y >= 2007 && day == 4 -> "みどりの日"
                day == 5 -> "こどもの日"
                else -> null
            }
            7 -> when {
                y == 2020 -> if (day == 23) "海の日" else if (day == 24) "スポーツの日" else null
                y == 2021 -> if (day == 22) "海の日" else if (day == 23) "スポーツの日" else null
                y >= 2003 -> if (day == nthMonday(y, 7, 3)) "海の日" else null
                else -> if (day == 20) "海の日" else null
            }
            8 -> when {
                y == 2020 -> if (day == 10) "山の日" else null
                y == 2021 -> if (day == 8) "山の日" else null
                y >= 2016 -> if (day == 11) "山の日" else null
                else -> null
            }
            9 -> when {
                day == shuubun(y) -> "秋分の日"
                y >= 2003 && day == nthMonday(y, 9, 3) -> "敬老の日"
                y < 2003 && day == 15 -> "敬老の日"
                else -> null
            }
            10 -> when {
                y == 2019 && day == 22 -> "即位礼正殿の儀の行われる日"
                y == 2020 || y == 2021 -> null
                y >= 2022 && day == nthMonday(y, 10, 2) -> "スポーツの日"
                y in 2000..2019 && day == nthMonday(y, 10, 2) -> "体育の日"
                y < 2000 && day == 10 -> "体育の日"
                else -> null
            }
            11 -> when (day) { 3 -> "文化の日"; 23 -> "勤労感謝の日"; else -> null }
            else -> null
        }
    }

    fun nameFor(d: LocalDate): String? {
        baseName(d)?.let { return it }
        // 振替休日：祝日が日曜なら、その後の最初の「祝日でない日」
        var p = d.minusDays(1)
        while (baseName(p) != null) {
            if (p.dayOfWeek == DayOfWeek.SUNDAY) return "振替休日"
            p = p.minusDays(1)
        }
        // 国民の休日：前後を祝日にはさまれた平日
        if (d.dayOfWeek != DayOfWeek.SUNDAY && baseName(d.minusDays(1)) != null && baseName(d.plusDays(1)) != null) return "国民の休日"
        return null
    }
}
