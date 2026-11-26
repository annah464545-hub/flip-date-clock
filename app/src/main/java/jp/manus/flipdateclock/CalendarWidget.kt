package jp.manus.flipdateclock

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * ライト用・ダーク用の色の組。ウィジェットの色は「更新した時点のモード」で決めると、あとで端末のモードを
 * 切り替えたときに、背景（表示する側が今のモードで決める）と食い違って文字が見えなくなる。
 * そのため両方を渡し、表示する側に今のモードで選ばせる。
 */
private class Tone(val light: Int, val night: Int)

private class Chip(val text: String, val bg: Tone, val fg: Tone)

/**
 * 月間カレンダーのウィジェット（4×6）。6週×7日のマスに、祝日と予定（最大3行）を表示する。
 * ・マスをタップ → メイン画面の「本日の確認」タブで、その日の予定とToDoを表示
 * ・「‹」「›」で前後の月、「今日」で今月に戻る、「＋」で予定を追加
 */
class CalendarWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        scheduleMidnight(context)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, ids)
    }

    override fun onDisabled(context: Context) {
        cancelMidnight(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PREV -> { shiftMonth(context, -1); refreshAll(context) }
            ACTION_NEXT -> { shiftMonth(context, 1); refreshAll(context) }
            ACTION_TODAY -> { setOffset(context, 0); refreshAll(context) }
            // 0時のアラーム：日付が変わったので、今日の強調を付け替え、表示を今月に戻す
            ACTION_MIDNIGHT -> { setOffset(context, 0); refreshAll(context) }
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

    companion object {
        private const val ACTION_PREV = "jp.manus.flipdateclock.CALENDAR_PREV"
        private const val ACTION_NEXT = "jp.manus.flipdateclock.CALENDAR_NEXT"
        private const val ACTION_TODAY = "jp.manus.flipdateclock.CALENDAR_TODAY"
        private const val ACTION_MIDNIGHT = "jp.manus.flipdateclock.CALENDAR_MIDNIGHT"
        private const val KEY_RENDERED_DAY = "rendered_epoch_day" // 最後に描いたときの「今日」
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

        private fun midnightIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context, 9200, Intent(context, CalendarWidget::class.java).setAction(ACTION_MIDNIGHT),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        /**
         * 次の0時（の2秒後）に、カレンダーを描き直すアラームを予約する。同じ予約は上書きされる。
         * 30分ごとの定期更新や、日付変更の通知は、端末によっては届かないことがあるため、自前のアラームを持つ。
         * 時計と同じく、正確なアラームを使い、使えない端末では、少し遅れてもよい通常のアラームにする。
         */
        fun scheduleMidnight(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val triggerAt = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).plusSeconds(2).toInstant().toEpochMilli()
            val intent = midnightIntent(context)
            try {
                val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()
                if (canExact) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, intent)
                else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, intent)
            } catch (_: Exception) {
                try { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, intent) } catch (_: Exception) { }
            }
        }

        private fun cancelMidnight(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = midnightIntent(context)
            alarm.cancel(intent)
            intent.cancel()
        }

        /**
         * 「最後に描いた日」と「今日」が違えば、描き直す（表示は今月に戻す）。
         * 時計が毎分の更新のたびに呼ぶ。0時のアラームが届かなかったときの、保険になる。
         */
        fun refreshIfDateChanged(context: Context) {
            val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            if (prefs.getLong(KEY_RENDERED_DAY, -1L) == LocalDate.now().toEpochDay()) return
            val manager = AppWidgetManager.getInstance(context)
            if (manager.getAppWidgetIds(ComponentName(context, CalendarWidget::class.java)).isEmpty()) return
            setOffset(context, 0)
            refreshAll(context)
        }

        private fun currentOffset(context: Context): Int =
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY_OFFSET, 0)

        private fun setOffset(context: Context, value: Int) {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putInt(KEY_OFFSET, value.coerceIn(-240, 240)).apply()
        }

        private fun shiftMonth(context: Context, delta: Int) = setOffset(context, currentOffset(context) + delta)

        private fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            // 先に次の0時の更新を予約する（描画で例外が出ても、日付の切り替わりの更新が途切れないように）
            scheduleMidnight(context)
            HolidayRepository.refreshIfNeeded(context) // 必要なときだけ、祝日データを取りにいく（時計を置いていなくても更新される）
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

        /** メイン画面を、指定したタブ（と日付）で開く。 */
        private fun openApp(context: Context, tab: Int, date: LocalDate?, code: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, tab)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (date != null) intent.putExtra(MainActivity.EXTRA_EPOCH_DAY, date.toEpochDay())
            return PendingIntent.getActivity(
                context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun isNight(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        /** [night] のモードに固定した Context。色リソースを、ライト用・ダーク用それぞれで読むために使う。 */
        private fun modeContext(context: Context, night: Boolean): Context {
            val config = Configuration(context.resources.configuration)
            val mode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            return context.createConfigurationContext(config)
        }

        // Android 14 以上は、ライト用・ダーク用の両方を渡して、表示する側に選ばせられる。
        // それより古い端末では選ばせる仕組みがないので、今のモードの色を入れる（アプリを開く・次の更新で入れ替わる）。
        private fun RemoteViews.putTextColor(id: Int, tone: Tone, nightNow: Boolean) {
            if (Build.VERSION.SDK_INT >= 34) setColorInt(id, "setTextColor", tone.light, tone.night)
            else setTextColor(id, if (nightNow) tone.night else tone.light)
        }

        private fun RemoteViews.putBackgroundColor(id: Int, tone: Tone, nightNow: Boolean) {
            if (Build.VERSION.SDK_INT >= 34) setColorInt(id, "setBackgroundColor", tone.light, tone.night)
            else setInt(id, "setBackgroundColor", if (nightNow) tone.night else tone.light)
        }

        private fun dim(color: Int): Int = (color and 0x00FFFFFF) or 0x66000000

        /** 背景色に対して読みやすい文字色（黒か白）を選ぶ。 */
        private fun readableOn(bg: Int): Int {
            val r = (bg shr 16) and 0xFF
            val g = (bg shr 8) and 0xFF
            val b = bg and 0xFF
            return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255.0 > 0.6) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        }

        private fun holidayName(context: Context, date: LocalDate): String? = HolidayRepository.nameFor(context, date)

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
            val todoMarks = TodoRepository.markersByDay(context, gridStart, gridStart.plusDays(CELLS.toLong()))

            val nightNow = isNight(context)
            val lightContext = modeContext(context, false)
            val nightContext = modeContext(context, true)
            fun tone(colorRes: Int) = Tone(lightContext.getColor(colorRes), nightContext.getColor(colorRes))
            val sunTone = tone(R.color.widget_sun)
            val satTone = tone(R.color.widget_sat)
            val textTone = tone(R.color.widget_text)
            val eventGreenTone = tone(R.color.widget_event_green)
            val noBackground = Tone(0x00000000, 0x00000000) // 背景なし（文字だけ）
            val neutralBgTone = tone(R.color.widget_neutral_chip)
            val neutralFgTone = tone(R.color.widget_neutral_chip_text)
            val ids = idsOf(context)

            views.setTextViewText(R.id.cal_title, "${month.year}年${month.monthValue}月")
            views.setOnClickPendingIntent(R.id.cal_prev, broadcast(context, ACTION_PREV, 9001))
            views.setOnClickPendingIntent(R.id.cal_next, broadcast(context, ACTION_NEXT, 9002))
            views.setOnClickPendingIntent(R.id.cal_today, broadcast(context, ACTION_TODAY, 9003))
            views.setOnClickPendingIntent(R.id.cal_todo, openApp(context, MainActivity.TAB_TODO, null, 9102))
            views.setOnClickPendingIntent(
                R.id.cal_add,
                openApp(context, MainActivity.TAB_SCHEDULE, if (offset == 0) today else first, 9100)
            )
            if (!hasPermission) {
                views.setViewVisibility(R.id.cal_notice, View.VISIBLE)
                views.setOnClickPendingIntent(R.id.cal_notice, openApp(context, MainActivity.TAB_SCHEDULE, today, 9101))
            }

            for (n in 0 until CELLS) {
                val date = gridStart.plusDays(n.toLong())
                val inMonth = date.month == month.month
                val holiday = holidayName(context, date)
                val baseTone = when {
                    holiday != null || date.dayOfWeek == DayOfWeek.SUNDAY -> sunTone
                    date.dayOfWeek == DayOfWeek.SATURDAY -> satTone
                    else -> textTone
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
                views.putTextColor(day, if (inMonth) baseTone else Tone(dim(baseTone.light), dim(baseTone.night)), nightNow)
                views.setOnClickPendingIntent(cell, openApp(context, MainActivity.TAB_TODAY, date, 100 + n))

                // マスの中身：祝日名 → 季節行事 → 予定 → ToDo の順に並べ、3行に収まらなければ最後を「+N」にする
                val chips = ArrayList<Chip>()
                val dayEvents = events[date].orEmpty()
                if (holiday != null) chips.add(Chip(holiday, noBackground, sunTone)) // 祝日：赤い文字、背景なし
                SeasonalEvents.namesFor(date).forEach { chips.add(Chip(it, noBackground, eventGreenTone)) } // 季節行事：緑の文字、背景なし
                dayEvents.forEach {
                    val fg = readableOn(it.color) // 予定の色は、ライト・ダークで共通
                    chips.add(Chip(it.title, Tone(it.color, it.color), Tone(fg, fg)))
                }
                todoMarks[date]?.forEach { chips.add(Chip(it, neutralBgTone, neutralFgTone)) }
                val shown = if (chips.size <= SLOTS) chips
                else chips.take(SLOTS - 1) + Chip("+${chips.size - (SLOTS - 1)}", neutralBgTone, neutralFgTone)
                for (k in 0 until SLOTS) {
                    val ev = ids[n][2 + k]
                    val chip = shown.getOrNull(k)
                    if (chip == null) {
                        views.setViewVisibility(ev, View.GONE)
                    } else {
                        views.setViewVisibility(ev, View.VISIBLE)
                        views.setTextViewText(ev, chip.text)
                        views.putTextColor(ev, chip.fg, nightNow)
                        views.putBackgroundColor(ev, chip.bg, nightNow)
                    }
                }
            }
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putLong(KEY_RENDERED_DAY, today.toEpochDay()).apply()
            return views
        }
    }
}
