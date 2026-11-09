package jp.manus.flipdateclock

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.RemoteViews
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

class FlipClockWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
        if (ids.isNotEmpty()) scheduleMinuteRefresh(context)
        HolidayRepository.refreshIfNeeded(context)
    }
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_TIME_TICK || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == Intent.ACTION_DATE_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED ||
            intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED || intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, FlipClockWidget::class.java))
            if (ids.isNotEmpty()) {
                updateAll(context, manager, ids)
                scheduleMinuteRefresh(context)
            } else {
                cancelMinuteRefresh(context)
            }
        }
    }
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { context.getSharedPreferences("widget_state_$it", Context.MODE_PRIVATE).edit().clear().apply() }
        if (AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FlipClockWidget::class.java)).isEmpty()) cancelMinuteRefresh(context)
    }
    override fun onDisabled(context: Context) {
        cancelMinuteRefresh(context)
    }
    companion object {
        private const val ACTION_REFRESH = "jp.manus.flipdateclock.REFRESH"
        fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val now = Date()
            val prefs = context.getSharedPreferences("clock", Context.MODE_PRIVATE)
            val wareki = prefs.getBoolean("wareki", false)
            val locale = Locale.US
            val dateDigits: String
            val eraPrefix: String
            if (wareki) {
                val localDate = now.toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
                val yearOfEra: Int
                when {
                    !localDate.isBefore(LocalDate.of(2019, 5, 1)) -> { eraPrefix = "R"; yearOfEra = localDate.year - 2018 }
                    !localDate.isBefore(LocalDate.of(1989, 1, 8)) -> { eraPrefix = "H"; yearOfEra = localDate.year - 1988 }
                    !localDate.isBefore(LocalDate.of(1926, 12, 25)) -> { eraPrefix = "S"; yearOfEra = localDate.year - 1925 }
                    !localDate.isBefore(LocalDate.of(1912, 7, 30)) -> { eraPrefix = "T"; yearOfEra = localDate.year - 1911 }
                    else -> { eraPrefix = "M"; yearOfEra = localDate.year - 1867 }
                }
                dateDigits = String.format(Locale.US, "%02d%02d%02d", yearOfEra % 100, localDate.monthValue, localDate.dayOfMonth)
            } else {
                eraPrefix = "\""
                dateDigits = SimpleDateFormat("yyMMdd", locale).format(now)
            }
            val dayText = SimpleDateFormat("EEE", Locale.US).format(now).uppercase(Locale.US)
            val today = now.toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
            val holiday = HolidayRepository.nameFor(context, SimpleDateFormat("yyyy/M/d", Locale.US).format(now))
                ?: JapaneseHolidays.nameFor(today)
            // 土曜=青、日曜・祝日=赤（祝日が土曜でも赤）
            val dayColor = context.getColor(
                when {
                    holiday != null || today.dayOfWeek == java.time.DayOfWeek.SUNDAY -> R.color.widget_sun
                    today.dayOfWeek == java.time.DayOfWeek.SATURDAY -> R.color.widget_sat
                    else -> R.color.widget_text
                }
            )
            val timeDigits = SimpleDateFormat("HHmm", locale).format(now)
            val dayTextIds = intArrayOf(R.id.day_0, R.id.day_1, R.id.day_2)
            val eraNodeIds = intArrayOf(R.id.era_cell_node_tl, R.id.era_cell_node_tr, R.id.era_cell_node_bl, R.id.era_cell_node_br, R.id.era_cell_node_ml, R.id.era_cell_node_mr, R.id.era_cell_node_center)
            val dayNodeIds = arrayOf(
                intArrayOf(R.id.day_0_cell_node_tl, R.id.day_0_cell_node_tr, R.id.day_0_cell_node_bl, R.id.day_0_cell_node_br, R.id.day_0_cell_node_ml, R.id.day_0_cell_node_mr, R.id.day_0_cell_node_center),
                intArrayOf(R.id.day_1_cell_node_tl, R.id.day_1_cell_node_tr, R.id.day_1_cell_node_bl, R.id.day_1_cell_node_br, R.id.day_1_cell_node_ml, R.id.day_1_cell_node_mr, R.id.day_1_cell_node_center),
                intArrayOf(R.id.day_2_cell_node_tl, R.id.day_2_cell_node_tr, R.id.day_2_cell_node_bl, R.id.day_2_cell_node_br, R.id.day_2_cell_node_ml, R.id.day_2_cell_node_mr, R.id.day_2_cell_node_center)
            )
            val dateFlippers = intArrayOf(R.id.date_digit_0_flipper, R.id.date_digit_1_flipper, R.id.date_digit_2_flipper, R.id.date_digit_3_flipper, R.id.date_digit_4_flipper, R.id.date_digit_5_flipper)
            val dateFirst = intArrayOf(R.id.date_digit_0_a, R.id.date_digit_1_a, R.id.date_digit_2_a, R.id.date_digit_3_a, R.id.date_digit_4_a, R.id.date_digit_5_a)
            val dateSecond = intArrayOf(R.id.date_digit_0_b, R.id.date_digit_1_b, R.id.date_digit_2_b, R.id.date_digit_3_b, R.id.date_digit_4_b, R.id.date_digit_5_b)
            val timeFlippers = intArrayOf(R.id.time_digit_0_flipper, R.id.time_digit_1_flipper, R.id.time_digit_2_flipper, R.id.time_digit_3_flipper)
            val timeFirst = intArrayOf(R.id.time_digit_0_a, R.id.time_digit_1_a, R.id.time_digit_2_a, R.id.time_digit_3_a)
            val timeSecond = intArrayOf(R.id.time_digit_0_b, R.id.time_digit_1_b, R.id.time_digit_2_b, R.id.time_digit_3_b)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.widget_clock)
                val state = context.getSharedPreferences("widget_state_$id", Context.MODE_PRIVATE)
                views.setImageViewResource(R.id.era_prefix, glyph14Resource(eraPrefix.first()))
                setSegmentNodes(views, eraPrefix.first(), eraNodeIds)
                dateDigits.forEachIndexed { index, char ->
                    val digit = char.digitToIntOrNull() ?: 0
                    setFlippingDigit(views, state, "date_$index", dateFlippers[index], dateFirst[index], dateSecond[index], digit)
                }
                timeDigits.forEachIndexed { index, char ->
                    val digit = char.digitToIntOrNull() ?: 0
                    setFlippingDigit(views, state, "time_$index", timeFlippers[index], timeFirst[index], timeSecond[index], digit)
                }
                dayText.forEachIndexed { index, character ->
                    views.setImageViewResource(dayTextIds[index], glyph14Resource(character))
                    views.setInt(dayTextIds[index], "setColorFilter", dayColor)
                    setSegmentNodes(views, character, dayNodeIds[index])
                    dayNodeIds[index].forEach { views.setInt(it, "setColorFilter", dayColor) }
                }
                views.setTextViewText(R.id.holiday_name, holiday.orEmpty())
                views.setViewVisibility(R.id.holiday_name, if (holiday.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE)
                val open = PendingIntent.getActivity(context, 0, Intent(context, SettingsActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.time_flipper, open)
                manager.updateAppWidget(id, views)
            }
        }
        private fun setFlippingDigit(
            views: RemoteViews,
            state: android.content.SharedPreferences,
            key: String,
            flipperId: Int,
            firstTextId: Int,
            secondTextId: Int,
            digit: Int
        ) {
            val storedValue = if (state.contains("${key}_value")) state.getInt("${key}_value", -1) else -1
            val currentSlot = state.getInt("${key}_slot", 0).coerceIn(0, 1)
            val drawable = digitDrawable(digit)
            if (storedValue < 0) {
                // 初回：両方に同じ数字を入れるだけ（アニメーションなし）
                views.setImageViewResource(firstTextId, drawable)
                views.setImageViewResource(secondTextId, drawable)
                state.edit().putInt("${key}_value", digit).putInt("${key}_slot", 0).apply()
            } else if (storedValue != digit) {
                // 変わった桁だけ、次のスロットに新しい数字を入れてパタッとめくる
                val nextSlot = 1 - currentSlot
                val nextImageId = if (nextSlot == 0) firstTextId else secondTextId
                views.setImageViewResource(nextImageId, drawable)
                views.setDisplayedChild(flipperId, nextSlot)
                state.edit().putInt("${key}_value", digit).putInt("${key}_slot", nextSlot).apply()
            } else {
                // 変わらない桁：画像だけ合わせ、setDisplayedChild は呼ばない
                // （呼ぶと再描画のたびに全桁がパタパタ動いてしまう）
                views.setImageViewResource(firstTextId, drawable)
                views.setImageViewResource(secondTextId, drawable)
            }
        }
        private fun digitDrawable(digit: Int): Int = when (digit) {
            0 -> R.drawable.seg7_0
            1 -> R.drawable.seg7_1
            2 -> R.drawable.seg7_2
            3 -> R.drawable.seg7_3
            4 -> R.drawable.seg7_4
            5 -> R.drawable.seg7_5
            6 -> R.drawable.seg7_6
            7 -> R.drawable.seg7_7
            8 -> R.drawable.seg7_8
            else -> R.drawable.seg7_9
        }
        private fun glyph14Resource(character: Char): Int = when (character.uppercaseChar()) {
            'A' -> R.drawable.seg14_a
            'B' -> R.drawable.seg14_b
            'C' -> R.drawable.seg14_c
            'D' -> R.drawable.seg14_d
            'E' -> R.drawable.seg14_e
            'F' -> R.drawable.seg14_f
            'G' -> R.drawable.seg14_g
            'H' -> R.drawable.seg14_h
            'I' -> R.drawable.seg14_i
            'J' -> R.drawable.seg14_j
            'K' -> R.drawable.seg14_k
            'L' -> R.drawable.seg14_l
            'M' -> R.drawable.seg14_m
            'N' -> R.drawable.seg14_n
            'O' -> R.drawable.seg14_o
            'P' -> R.drawable.seg14_p
            'Q' -> R.drawable.seg14_q
            'R' -> R.drawable.seg14_r
            'S' -> R.drawable.seg14_s
            'T' -> R.drawable.seg14_t
            'U' -> R.drawable.seg14_u
            'V' -> R.drawable.seg14_v
            'W' -> R.drawable.seg14_w
            'X' -> R.drawable.seg14_x
            'Y' -> R.drawable.seg14_y
            'Z' -> R.drawable.seg14_z
            '"' -> R.drawable.seg14_quote
            else -> R.drawable.seg14_quote
        }
        private fun setSegmentNodes(views: RemoteViews, character: Char, nodeIds: IntArray) {
            val litNodes = when (character.uppercaseChar()) {
                'U' -> setOf(4, 5)
                else -> emptySet()
            }
            nodeIds.forEachIndexed { index, nodeId ->
                views.setViewVisibility(nodeId, if (index in litNodes) android.view.View.VISIBLE else android.view.View.GONE)
            }
        }
        private fun scheduleMinuteRefresh(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = PendingIntent.getBroadcast(context, 331, Intent(context, FlipClockWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val delay = 60_000L - (System.currentTimeMillis() % 60_000L)
            val triggerAt = SystemClock.elapsedRealtime() + delay
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent)
            } else {
                alarm.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent)
            }
        }
        private fun cancelMinuteRefresh(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = PendingIntent.getBroadcast(context, 331, Intent(context, FlipClockWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarm.cancel(intent)
            intent.cancel()
        }
    }
}

private object HolidayRepository {
    private const val URL_CSV = "https://www8.cao.go.jp/chosei/shukujitsu/syukujitsu.csv"
    private const val PREF = "holidays"
    fun nameFor(context: Context, key: String): String? = context.getSharedPreferences(PREF, 0).getString(key, null)
    fun refreshIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREF, 0)
        val last = prefs.getLong("fetched_at", 0L)
        if (System.currentTimeMillis() - last < 24 * 60 * 60 * 1000L) return
        Executors.newSingleThreadExecutor().execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(URL_CSV).openConnection() as HttpURLConnection).apply { connectTimeout = 12000; readTimeout = 12000 }
                val data = conn.inputStream.bufferedReader(java.nio.charset.Charset.forName("MS932")).readLines().drop(1)
                val editor = context.getSharedPreferences(PREF, 0).edit().clear()
                data.forEach { line ->
                    val parts = line.split(',', limit = 2)
                    if (parts.size == 2) {
                        val date = parts[0].trim().replace('-', '/')
                        val name = parts[1].trim().trim('"')
                        if (date.isNotEmpty() && name.isNotEmpty()) editor.putString(date, name)
                    }
                }
                editor.putLong("fetched_at", System.currentTimeMillis()).apply()
                val manager = AppWidgetManager.getInstance(context)
                FlipClockWidget.updateAll(context, manager, manager.getAppWidgetIds(ComponentName(context, FlipClockWidget::class.java)))
            } catch (_: Exception) {
                // Keep the last successfully cached official dataset when offline.
            } finally { conn?.disconnect() }
        }
    }
}

/** 内閣府CSVが未取得（オフライン等）でも祝日を判定できるようにするための計算式。1980〜2099年向け。 */
private object JapaneseHolidays {
    private fun nthMonday(y: Int, m: Int, n: Int): Int =
        LocalDate.of(y, m, 1).with(java.time.temporal.TemporalAdjusters.dayOfWeekInMonth(n, java.time.DayOfWeek.MONDAY)).dayOfMonth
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
                y == 2019 && day == 1 -> "休日（祝日扱い）"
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
                y == 2019 && day == 22 -> "休日（祝日扱い）"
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
            if (p.dayOfWeek == java.time.DayOfWeek.SUNDAY) return "休日（振替休日）"
            p = p.minusDays(1)
        }
        // 国民の休日：前後を祝日にはさまれた平日
        if (d.dayOfWeek != java.time.DayOfWeek.SUNDAY &&
            baseName(d.minusDays(1)) != null && baseName(d.plusDays(1)) != null) return "休日（国民の休日）"
        return null
    }
}
