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

open class FlipClockWidget : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        scheduleMinuteRefresh(context)
        scheduleWatchdog(context)
    }
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // 先に次の更新を予約する（描画で例外が出ても、更新の連鎖が途切れないように）
        scheduleMinuteRefresh(context)
        scheduleWatchdog(context)
        try { updateAll(context, manager, ids) } catch (_: Exception) { }
        HolidayRepository.refreshIfNeeded(context)
    }
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action
        if (action == Intent.ACTION_TIME_TICK || action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_DATE_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_REFRESH || action == ACTION_WATCHDOG) {
            if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                KeepAliveService.startIfEnabled(context)
            }
            // ① まず次の分の更新と見張り役を予約し直す。これが「時間が止まる」不具合の対策の核心。
            scheduleMinuteRefresh(context)
            scheduleWatchdog(context)
            // ② 描画に失敗しても、予約済みなので連鎖は止まらない
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = allWidgetIds(context, manager)
                val prefs = context.getSharedPreferences("clock", Context.MODE_PRIVATE)
                if (ids.isNotEmpty()) {
                    prefs.edit().putInt("empty_count", 0).apply()
                    updateAll(context, manager, ids)
                } else {
                    // ウィジェットIDが一時的に取れない場合があるので、すぐには止めない（3回続けて空なら停止）
                    val empty = prefs.getInt("empty_count", 0) + 1
                    prefs.edit().putInt("empty_count", empty).apply()
                    if (empty >= 3) cancelMinuteRefresh(context)
                }
            } catch (_: Exception) { }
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
        private const val ACTION_WATCHDOG = "jp.manus.flipdateclock.WATCHDOG"
        /** めくり始めてからこの時間(ms)は、同じ桁への再描画を行わない（左から順に1.5秒ほどかけてめくるため） */
        private const val FLIP_GUARD_MS = 2500L
        /** 予約を張り直して、今すぐ描画する（設定画面を開いたとき・常駐サービスの毎分更新で使用）。 */
        fun kick(context: Context) {
            scheduleMinuteRefresh(context)
            scheduleWatchdog(context)
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = allWidgetIds(context, manager)
                if (ids.isNotEmpty()) updateAll(context, manager, ids)
            } catch (_: Exception) { }
        }

        private fun allWidgetIds(context: Context, manager: AppWidgetManager): IntArray =
            listOf(FlipClockWidget::class.java, DateOnlyWidget::class.java, SquareClockWidget::class.java)
                .flatMap { manager.getAppWidgetIds(ComponentName(context, it)).toList() }.toIntArray()
        fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            // 分の境目の直前(0.15秒以内)に呼ばれたら、次の分として扱う（アラームが少し早く来ても前の分を描かない）
            val nowMillis = System.currentTimeMillis()
            val now = Date(if (60_000L - nowMillis % 60_000L <= 150L) nowMillis + 150L else nowMillis)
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
            // めくる速さ（設定画面）：速さごとに別のレイアウト（アニメーション時間が違う）を使う
            val speed = prefs.getInt("flip_speed", 2).coerceIn(0, 4)
            val layoutId = if (speed == 2) R.layout.widget_clock
                else context.resources.getIdentifier("widget_clock_s$speed", "layout", context.packageName)
            ids.forEach { id ->
                val provider = manager.getAppWidgetInfo(id)?.provider?.className.orEmpty()
                val dateLabel = SimpleDateFormat("MM/dd EEE", Locale.US).format(now)
                val timeLabel = SimpleDateFormat("HH:mm", Locale.US).format(now)
                val squareLayout = provider.endsWith("SquareClockWidget")
                val dateOnly = provider.endsWith("DateOnlyWidget")
                if (squareLayout || dateOnly || provider.endsWith("WideClockWidget")) {
                    val compactLayout = when { squareLayout -> R.layout.widget_square; dateOnly -> R.layout.widget_date; else -> R.layout.widget_wide }
                    val compact = RemoteViews(context.packageName, compactLayout)
                    val open = PendingIntent.getActivity(context, 0, Intent(context, SettingsActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    compact.setOnClickPendingIntent(R.id.widget_root, open)
                    val color = context.getColor(when { holiday != null || today.dayOfWeek == java.time.DayOfWeek.SUNDAY -> R.color.widget_sun; today.dayOfWeek == java.time.DayOfWeek.SATURDAY -> R.color.widget_sat; else -> R.color.widget_text })
                    if (squareLayout) {
                        val dateFirst = prefs.getBoolean("square_date_first", true)
                        compact.setTextViewText(if (dateFirst) R.id.widget_top else R.id.widget_bottom, dateLabel)
                        compact.setTextViewText(if (dateFirst) R.id.widget_bottom else R.id.widget_top, timeLabel)
                        compact.setTextColor(if (dateFirst) R.id.widget_top else R.id.widget_bottom, color)
                    } else {
                        compact.setTextViewText(R.id.widget_date, if (dateOnly) SimpleDateFormat("MM/dd", Locale.US).format(now) else dateLabel)
                        compact.setTextColor(R.id.widget_date, color)
                        if (!dateOnly) compact.setTextViewText(R.id.widget_time, timeLabel)
                    }
                    manager.updateAppWidget(id, compact)
                    return@forEach
                }
                val views = RemoteViews(context.packageName, layoutId)
                val state = context.getSharedPreferences("widget_state_$id", Context.MODE_PRIVATE)
                views.setImageViewResource(R.id.era_prefix, glyph14Resource(eraPrefix.first()))
                setSegmentNodes(views, eraPrefix.first(), eraNodeIds)
                dateDigits.forEachIndexed { index, char ->
                    val digit = char.digitToIntOrNull() ?: 0
                    setFlippingDigit(context, views, state, "date_$index", "date_digit_$index", digit)
                }
                timeDigits.forEachIndexed { index, char ->
                    val digit = char.digitToIntOrNull() ?: 0
                    setFlippingDigit(context, views, state, "time_$index", "time_digit_$index", digit)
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
        private fun idOf(context: Context, name: String): Int =
            context.resources.getIdentifier(name, "id", context.packageName)
        /** 日付の数字は曜日の文字と同じ縦横比の専用画像(seg7d_)、時刻の数字は従来の画像(seg7_) */
        private fun halfDrawable(context: Context, family: String, digit: Int, half: String): Int =
            context.resources.getIdentifier("${family}_${digit}_$half", "drawable", context.packageName)

        /**
         * パタパタ時計の仕組み（1桁 = 上半分/下半分の静止画 + 上下2枚の「羽根」）
         *  - top / bot : 静止している上半分 / 下半分
         *  - ft        : 上半分の羽根。子0=古い上半分、子1=透明。0→1に切り替わると古い上半分が下へ畳まれる
         *  - fb        : 下半分の羽根。子0=古い下半分、子1=新しい下半分。0→1に切り替わると新しい下半分が降りてくる
         * 変わった桁では必ず「0を表示 → 1を表示」の順に切り替えるので、
         * 画面側の現在の状態（再描画や設定変更で初期化されていても）に左右されず、毎回めくれる。
         * 桁ごとの開始の遅れ（左から順にパタパタ）はアニメーション側(startOffset)で付けている。
         * 変わっていない桁には表示切替を送らない（送ると全桁が動いてしまう）。
         */
        private fun setFlippingDigit(
            context: Context,
            views: RemoteViews,
            state: android.content.SharedPreferences,
            key: String,
            prefix: String,
            digit: Int
        ) {
            val storedValue = if (state.contains("${key}_value")) state.getInt("${key}_value", -1) else -1
            val nowMs = SystemClock.elapsedRealtime()
            val flippedAt = state.getLong("${key}_at", -1_000_000L)
            val top = idOf(context, "${prefix}_top")
            val bot = idOf(context, "${prefix}_bot")
            val ft = idOf(context, "${prefix}_ft")
            val fb = idOf(context, "${prefix}_fb")
            val ft0 = idOf(context, "${prefix}_ft0")
            val ft1 = idOf(context, "${prefix}_ft1")
            val fb0 = idOf(context, "${prefix}_fb0")
            val fb1 = idOf(context, "${prefix}_fb1")
            val panel = context.getColor(if (prefix.startsWith("date")) R.color.widget_date_panel else R.color.widget_time_panel)
            val family = if (prefix.startsWith("date")) "seg7d" else "seg7"
            val newTop = halfDrawable(context, family, digit, "t")
            val newBottom = halfDrawable(context, family, digit, "b")
            if (storedValue >= 0 && storedValue != digit) {
                val oldTop = halfDrawable(context, family, storedValue, "t")
                val oldBottom = halfDrawable(context, family, storedValue, "b")
                // 奥には新しい上半分、手前には古い上半分の羽根（背景つきで隠しながら畳まれる）
                views.setImageViewResource(top, newTop)
                views.setImageViewResource(bot, oldBottom)
                views.setImageViewResource(ft0, oldTop)
                views.setInt(ft0, "setBackgroundColor", panel)
                views.setImageViewResource(ft1, R.drawable.glyph_blank)
                views.setInt(ft1, "setBackgroundColor", 0)
                views.setDisplayedChild(ft, 0)
                views.setDisplayedChild(ft, 1)
                // 新しい下半分は、上半分が畳み終わってから降りてくる
                views.setImageViewResource(fb0, oldBottom)
                views.setImageViewResource(fb1, newBottom)
                views.setDisplayedChild(fb, 0)
                views.setDisplayedChild(fb, 1)
                state.edit().putInt("${key}_value", digit).putLong("${key}_at", nowMs).apply()
            } else if (nowMs - flippedAt in 0..FLIP_GUARD_MS) {
                // めくっている最中に別の更新が来ても、動きを壊さないよう何も送らない
            } else {
                // 初回・変化なし：画像を合わせるだけ。setDisplayedChild は呼ばない
                views.setImageViewResource(top, newTop)
                views.setImageViewResource(bot, newBottom)
                views.setImageViewResource(ft0, newTop)
                views.setInt(ft0, "setBackgroundColor", 0)
                views.setImageViewResource(ft1, R.drawable.glyph_blank)
                views.setInt(ft1, "setBackgroundColor", 0)
                views.setImageViewResource(fb0, newBottom)
                views.setImageViewResource(fb1, newBottom)
                if (storedValue < 0) state.edit().putInt("${key}_value", digit).apply()
            }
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
        private fun alarmIntent(context: Context, requestCode: Int, action: String): PendingIntent =
            PendingIntent.getBroadcast(
                context, requestCode,
                Intent(context, FlipClockWidget::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        /** 次の「分」の切り替わりに合わせた更新を予約する。失敗しても必ず何らかの形で予約する。 */
        private fun scheduleMinuteRefresh(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = alarmIntent(context, 331, ACTION_REFRESH)
            // 分の境目のすぐ後(+0.05秒)にする。桁ごとにずらしてめくる分、早めに始めたい。
            val delay = 60_000L - (System.currentTimeMillis() % 60_000L) + 50L
            val triggerAt = SystemClock.elapsedRealtime() + delay
            try {
                val canExact = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()
                if (canExact) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent)
                    } else {
                        alarm.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent)
                    }
                } else {
                    alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent)
                }
            } catch (_: Exception) {
                // 正確なアラームが使えない端末でも、止まるよりは少し遅れて動く方がよい
                try { alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent) } catch (_: Exception) { }
            }
        }

        /**
         * 見張り役：毎分の更新が途切れても、10分以内に自力で復活させるための別系統のアラーム。
         * 毎分の更新のたびに予約し直されるので、通常は鳴らない。
         */
        private fun scheduleWatchdog(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = alarmIntent(context, 332, ACTION_WATCHDOG)
            val triggerAt = SystemClock.elapsedRealtime() + 10 * 60_000L
            try {
                alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, intent)
            } catch (_: Exception) { }
        }

        private fun cancelMinuteRefresh(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            listOf(alarmIntent(context, 331, ACTION_REFRESH), alarmIntent(context, 332, ACTION_WATCHDOG)).forEach {
                alarm.cancel(it)
                it.cancel()
            }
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
