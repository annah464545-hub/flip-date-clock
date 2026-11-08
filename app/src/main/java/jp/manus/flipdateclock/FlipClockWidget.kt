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
            val holiday = HolidayRepository.nameFor(context, SimpleDateFormat("yyyy/M/d", Locale.US).format(now))
            val timeDigits = SimpleDateFormat("HHmm", locale).format(now)
            val dayIds = intArrayOf(R.id.day_0, R.id.day_1, R.id.day_2)
            val dateFlippers = intArrayOf(R.id.date_digit_0_flipper, R.id.date_digit_1_flipper, R.id.date_digit_2_flipper, R.id.date_digit_3_flipper, R.id.date_digit_4_flipper, R.id.date_digit_5_flipper)
            val dateFirst = intArrayOf(R.id.date_digit_0_a, R.id.date_digit_1_a, R.id.date_digit_2_a, R.id.date_digit_3_a, R.id.date_digit_4_a, R.id.date_digit_5_a)
            val dateSecond = intArrayOf(R.id.date_digit_0_b, R.id.date_digit_1_b, R.id.date_digit_2_b, R.id.date_digit_3_b, R.id.date_digit_4_b, R.id.date_digit_5_b)
            val timeFlippers = intArrayOf(R.id.time_digit_0_flipper, R.id.time_digit_1_flipper, R.id.time_digit_2_flipper, R.id.time_digit_3_flipper)
            val timeFirst = intArrayOf(R.id.time_digit_0_a, R.id.time_digit_1_a, R.id.time_digit_2_a, R.id.time_digit_3_a)
            val timeSecond = intArrayOf(R.id.time_digit_0_b, R.id.time_digit_1_b, R.id.time_digit_2_b, R.id.time_digit_3_b)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.widget_clock)
                val state = context.getSharedPreferences("widget_state_$id", Context.MODE_PRIVATE)
                views.setImageViewResource(R.id.era_prefix, if (eraPrefix == "\"") R.drawable.glyph_quote else glyphDrawable(eraPrefix[0]))
                dateDigits.forEachIndexed { index, char ->
                    val digit = char.digitToIntOrNull() ?: 0
                    setFlippingDigit(views, state, "date_$index", dateFlippers[index], dateFirst[index], dateSecond[index], digit)
                }
                timeDigits.forEachIndexed { index, char ->
                    val digit = char.digitToIntOrNull() ?: 0
                    setFlippingDigit(views, state, "time_$index", timeFlippers[index], timeFirst[index], timeSecond[index], digit)
                }
                dayText.forEachIndexed { index, char -> views.setImageViewResource(dayIds[index], glyphDrawable(char)) }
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
                views.setImageViewResource(firstTextId, drawable)
                views.setImageViewResource(secondTextId, drawable)
                views.setDisplayedChild(flipperId, 0)
                state.edit().putInt("${key}_value", digit).putInt("${key}_slot", 0).apply()
            } else if (storedValue != digit) {
                val nextSlot = 1 - currentSlot
                val nextImageId = if (nextSlot == 0) firstTextId else secondTextId
                views.setImageViewResource(nextImageId, drawable)
                views.setDisplayedChild(flipperId, nextSlot)
                state.edit().putInt("${key}_value", digit).putInt("${key}_slot", nextSlot).apply()
            } else {
                val visibleImageId = if (currentSlot == 0) firstTextId else secondTextId
                views.setImageViewResource(visibleImageId, drawable)
                views.setDisplayedChild(flipperId, currentSlot)
            }
        }
        private fun digitDrawable(digit: Int): Int = when (digit) {
            0 -> R.drawable.digit_0
            1 -> R.drawable.digit_1
            2 -> R.drawable.digit_2
            3 -> R.drawable.digit_3
            4 -> R.drawable.digit_4
            5 -> R.drawable.digit_5
            6 -> R.drawable.digit_6
            7 -> R.drawable.digit_7
            8 -> R.drawable.digit_8
            else -> R.drawable.digit_9
        }
        private fun glyphDrawable(character: Char): Int = when (character.uppercaseChar()) {
            'A' -> R.drawable.glyph_a
            'B' -> R.drawable.glyph_b
            'C' -> R.drawable.glyph_c
            'D' -> R.drawable.glyph_d
            'E' -> R.drawable.glyph_e
            'F' -> R.drawable.glyph_f
            'G' -> R.drawable.glyph_g
            'H' -> R.drawable.glyph_h
            'I' -> R.drawable.glyph_i
            'J' -> R.drawable.glyph_j
            'K' -> R.drawable.glyph_k
            'L' -> R.drawable.glyph_l
            'M' -> R.drawable.glyph_m
            'N' -> R.drawable.glyph_n
            'O' -> R.drawable.glyph_o
            'P' -> R.drawable.glyph_p
            'Q' -> R.drawable.glyph_q
            'R' -> R.drawable.glyph_r
            'S' -> R.drawable.glyph_s
            'T' -> R.drawable.glyph_t
            'U' -> R.drawable.glyph_u
            'V' -> R.drawable.glyph_v
            'W' -> R.drawable.glyph_w
            'X' -> R.drawable.glyph_x
            'Y' -> R.drawable.glyph_y
            'Z' -> R.drawable.glyph_z
            else -> R.drawable.glyph_quote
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
