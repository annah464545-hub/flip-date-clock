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
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

class FlipClockWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
        scheduleMinuteRefresh(context)
        HolidayRepository.refreshIfNeeded(context)
    }
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_TIME_TICK || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == Intent.ACTION_DATE_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED || intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context)
            updateAll(context, manager, manager.getAppWidgetIds(ComponentName(context, FlipClockWidget::class.java)))
            scheduleMinuteRefresh(context)
        }
    }
    companion object {
        private const val ACTION_REFRESH = "jp.manus.flipdateclock.REFRESH"
        fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val now = Date()
            val prefs = context.getSharedPreferences("clock", Context.MODE_PRIVATE)
            val wareki = prefs.getBoolean("wareki", false)
            val locale = Locale.JAPAN
            val dateText = if (wareki) {
                val japaneseCalendarLocale = Locale("ja", "JP", "JP")
                val fmt = SimpleDateFormat("GGGGy年M月d日", japaneseCalendarLocale)
                fmt.format(now)
            } else SimpleDateFormat("yyyy年MM月dd日", locale).format(now)
            val days = arrayOf("日曜日", "月曜日", "火曜日", "水曜日", "木曜日", "金曜日", "土曜日")
            val day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
            val holiday = HolidayRepository.nameFor(context, SimpleDateFormat("yyyy/M/d", Locale.US).format(now))
            val dayText = if (holiday.isNullOrBlank()) days[day] else "${days[day]}・$holiday"
            val time = SimpleDateFormat("HH:mm", locale).format(now)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.widget_clock)
                val state = context.getSharedPreferences("widget_state_$id", Context.MODE_PRIVATE)
                setFlippingText(views, state, "date", R.id.date_flipper, R.id.date_a, R.id.date_b, dateText)
                setFlippingText(views, state, "time", R.id.time_flipper, R.id.time_a, R.id.time_b, time)
                views.setTextViewText(R.id.day_holiday, dayText)
                val open = PendingIntent.getActivity(context, 0, Intent(context, SettingsActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.time_flipper, open)
                manager.updateAppWidget(id, views)
            }
        }
        private fun setFlippingText(
            views: RemoteViews,
            state: android.content.SharedPreferences,
            key: String,
            flipperId: Int,
            firstTextId: Int,
            secondTextId: Int,
            value: String
        ) {
            val storedValue = state.getString("${key}_value", null)
            val currentSlot = state.getInt("${key}_slot", 0).coerceIn(0, 1)
            if (storedValue == null) {
                views.setTextViewText(firstTextId, value)
                views.setTextViewText(secondTextId, value)
                views.setDisplayedChild(flipperId, 0)
                state.edit().putString("${key}_value", value).putInt("${key}_slot", 0).apply()
            } else if (storedValue != value) {
                val nextSlot = 1 - currentSlot
                val nextTextId = if (nextSlot == 0) firstTextId else secondTextId
                views.setTextViewText(nextTextId, value)
                views.setDisplayedChild(flipperId, nextSlot)
                state.edit().putString("${key}_value", value).putInt("${key}_slot", nextSlot).apply()
            } else {
                val visibleTextId = if (currentSlot == 0) firstTextId else secondTextId
                views.setTextViewText(visibleTextId, value)
                views.setDisplayedChild(flipperId, currentSlot)
            }
        }
        private fun scheduleMinuteRefresh(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = PendingIntent.getBroadcast(context, 331, Intent(context, FlipClockWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val delay = 60_000L - (System.currentTimeMillis() % 60_000L)
            alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + delay, intent)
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
