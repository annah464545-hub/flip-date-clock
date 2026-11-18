package jp.manus.flipdateclock

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * 月間カレンダーのウィジェット（4×6）。6週×7日のマスに、祝日と予定（最大3行）を表示する。
 * ・マスをタップ → その日の予定の一覧と、予定の追加画面(DayActivity)
 * ・「‹」「›」で前後の月、「今日」で今月に戻る、「＋」で予定を追加
 */
class CalendarWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, ids)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PREV -> { shiftMonth(context, -1); refreshAll(context) }
            ACTION_NEXT -> { shiftMonth(context, 1); refreshAll(context) }
            ACTION_TODAY -> { setOffset(context, 0); refreshAll(context) }
            // 日付が変わったときは、表示を今月に戻す
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                setOffset(context, 0); refreshAll(context)
            }
            // 端末の起動後・アプリの更新後・カレンダーの内容が変わったとき
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_PROVIDER_CHANGED ->
                refreshAll(context)
            else -> super.onReceive(context, intent)
        }
    }

    private class Chip(val text: String, val bg: Int, val fg: Int)

    companion object {
        private const val ACTION_PREV = "jp.manus.flipdateclock.CALENDAR_PREV"
        private const val ACTION_NEXT = "jp.manus.flipdateclock.CALENDAR_NEXT"
        private const val ACTION_TODAY = "jp.manus.flipdateclock.CALENDAR_TODAY"
        private const val PREF = "calendar"
        private const val KEY_OFFSET = "month_offset"
        private const val SLOTS = 3
        private const val CELLS = 42

        /** [cell, day, ev0, ev1, ev2] のIDを、マス番号ごとに保持する（毎回探さないため）。 */
        @Volatile private var cellIds: Array<IntArray>? = null

        /** カレンダーのウィジェットをすべて更新する。予定を追加したあとなどに呼ぶ。 */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CalendarWidget::class.java))
            if (ids.isNotEmpty()) update(context, manager, ids)
        }

        private fun currentOffset(context: Context): Int =
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY_OFFSET, 0)

        private fun setOffset(context: Context, value: Int) {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putInt(KEY_OFFSET, value.coerceIn(-240, 240)).apply()
        }

        private fun shiftMonth(context: Context, delta: Int) = setOffset(context, currentOffset(context) + delta)

        private fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val views = try {
                buildViews(context)
            } catch (_: Exception) {
                RemoteViews(context.packageName, R.layout.widget_initial_calendar)
            }
            manager.updateAppWidget(ids, views)
        }

        private fun idsOf(context: Context): Array<IntArray> {
            cellIds?.let { return it }
            val res = context.resources
            val pkg = context.packageName
            fun id(name: String) = res.getIdentifier(name, "id", pkg)
            val built = Array(CELLS) { n ->
                IntArray(2 + SLOTS) { k ->
                    when (k) {
                        0 -> id("cal_cell_$n")
                        1 -> id("cal_day_$n")
                        else -> id("cal_ev_${n}_${k - 2}")
                    }
                }
            }
            cellIds = built
            return built
        }

        private fun broadcast(context: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, code, Intent(context, CalendarWidget::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun openDay(context: Context, date: LocalDate, code: Int): PendingIntent =
            PendingIntent.getActivity(
                context, code,
                Intent(context, DayActivity::class.java)
                    .putExtra(DayActivity.EXTRA_EPOCH_DAY, date.toEpochDay())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun openTodo(context: Context, code: Int): PendingIntent =
            PendingIntent.getActivity(
                context, code,
                Intent(context, TodoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun dim(color: Int): Int = (color and 0x00FFFFFF) or 0x66000000

        /** 背景色に対して読みやすい文字色（黒か白）を選ぶ。 */
        private fun readableOn(bg: Int): Int {
            val r = (bg shr 16) and 0xFF
            val g = (bg shr 8) and 0xFF
            val b = bg and 0xFF
            return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255.0 > 0.6) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        }

        private fun holidayName(context: Context, date: LocalDate): String? =
            HolidayRepository.nameFor(context, "${date.year}/${date.monthValue}/${date.dayOfMonth}")
                ?: JapaneseHolidays.nameFor(date)

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_calendar)
            val today = LocalDate.now()
            val offset = currentOffset(context)
            val month = YearMonth.from(today).plusMonths(offset.toLong())
            // 日曜始まり：その月の1日を含む週の日曜日から42日間を並べる
            val first = month.atDay(1)
            val gridStart = first.minusDays((first.dayOfWeek.value % 7).toLong())
            val hasPermission = CalendarRepository.hasReadPermission(context)
            val events = CalendarRepository.eventsByDay(context, gridStart, gridStart.plusDays(CELLS.toLong()))
            val todos = TodoRepository.openByDay(context, gridStart, gridStart.plusDays(CELLS.toLong()))

            val sunColor = context.getColor(R.color.widget_sun)
            val satColor = context.getColor(R.color.widget_sat)
            val textColor = context.getColor(R.color.widget_text)
            val holidayChipBg = context.getColor(R.color.widget_holiday_chip)
            val neutralBg = context.getColor(R.color.widget_neutral_chip)
            val neutralFg = context.getColor(R.color.widget_neutral_chip_text)
            val ids = idsOf(context)

            views.setTextViewText(R.id.cal_title, "${month.year}年${month.monthValue}月")
            views.setOnClickPendingIntent(R.id.cal_prev, broadcast(context, ACTION_PREV, 9001))
            views.setOnClickPendingIntent(R.id.cal_next, broadcast(context, ACTION_NEXT, 9002))
            views.setOnClickPendingIntent(R.id.cal_today, broadcast(context, ACTION_TODAY, 9003))
            views.setOnClickPendingIntent(R.id.cal_todo, openTodo(context, 9102))
            views.setOnClickPendingIntent(
                R.id.cal_add, openDay(context, if (offset == 0) today else first, 9100)
            )
            if (!hasPermission) {
                views.setViewVisibility(R.id.cal_notice, View.VISIBLE)
                views.setOnClickPendingIntent(R.id.cal_notice, openDay(context, today, 9101))
            }

            for (n in 0 until CELLS) {
                val date = gridStart.plusDays(n.toLong())
                val inMonth = date.month == month.month
                val holiday = holidayName(context, date)
                val baseColor = when {
                    holiday != null || date.dayOfWeek == DayOfWeek.SUNDAY -> sunColor
                    date.dayOfWeek == DayOfWeek.SATURDAY -> satColor
                    else -> textColor
                }
                val cell = ids[n][0]
                val day = ids[n][1]
                views.setInt(
                    cell, "setBackgroundResource",
                    when {
                        date == today -> R.drawable.calendar_cell_today
                        !inMonth -> R.drawable.calendar_cell_other
                        else -> R.drawable.calendar_cell
                    }
                )
                views.setTextViewText(day, date.dayOfMonth.toString())
                views.setTextColor(day, if (inMonth) baseColor else dim(baseColor))
                views.setOnClickPendingIntent(cell, openDay(context, date, 100 + n))

                // マスの中身：祝日名 → 予定 → ToDo の順に並べ、3行に収まらなければ最後を「+N」にする
                val chips = ArrayList<Chip>()
                val dayEvents = events[date].orEmpty()
                // Googleカレンダーの「日本の祝日」カレンダーを同期している場合は同じ名前の予定が入るので、重複して出さない
                val holidayInEvents = holiday != null && dayEvents.any { it.title.contains(holiday) || holiday.contains(it.title) }
                if (holiday != null && !holidayInEvents) chips.add(Chip(holiday, holidayChipBg, sunColor))
                dayEvents.forEach { chips.add(Chip(it.title, it.color, readableOn(it.color))) }
                todos[date]?.forEach { chips.add(Chip("☐ ${it.title}", neutralBg, neutralFg)) }
                val shown = if (chips.size <= SLOTS) chips
                else chips.take(SLOTS - 1) + Chip("+${chips.size - (SLOTS - 1)}", neutralBg, neutralFg)
                for (k in 0 until SLOTS) {
                    val ev = ids[n][2 + k]
                    val chip = shown.getOrNull(k)
                    if (chip == null) {
                        views.setViewVisibility(ev, View.GONE)
                    } else {
                        views.setViewVisibility(ev, View.VISIBLE)
                        views.setTextViewText(ev, chip.text)
                        views.setTextColor(ev, chip.fg)
                        views.setInt(ev, "setBackgroundColor", chip.bg)
                    }
                }
            }
            return views
        }
    }
}
