package jp.manus.flipdateclock

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.CalendarContract
import android.provider.Settings
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.regex.Pattern

/** 「スケジュール」「本日の確認」の両方で使う、予定の表示まわりの共通部品。 */
object CalendarUi {
    private val WEEKDAYS = arrayOf("日", "月", "火", "水", "木", "金", "土")

    fun weekday(date: LocalDate): String = WEEKDAYS[date.dayOfWeek.value % 7]

    fun dateLabel(date: LocalDate): String = "${date.year}年${date.monthValue}月${date.dayOfMonth}日（${weekday(date)}）"

    fun holidayName(activity: Activity, date: LocalDate): String? =
        HolidayRepository.nameFor(activity, "${date.year}/${date.monthValue}/${date.dayOfMonth}")
            ?: JapaneseHolidays.nameFor(date)

    private fun dp(activity: Activity, value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    /** 「終日」「09:00〜10:00」のような時間の表記。前日から・翌日以降にまたがる予定にも対応。 */
    fun timeLabel(e: CalEvent, date: LocalDate): String {
        if (e.allDay) return "終日"
        val zone = ZoneId.systemDefault()
        val begin = Instant.ofEpochMilli(e.begin).atZone(zone)
        val end = Instant.ofEpochMilli(e.end).atZone(zone)
        val start = if (begin.toLocalDate() == date) "%02d:%02d".format(begin.hour, begin.minute) else "前日から"
        val finish = if (end.toLocalDate() == date) "%02d:%02d".format(end.hour, end.minute) else "翌日以降"
        return "$start〜$finish"
    }

    /** 予定を、端末のカレンダーアプリで開く。 */
    fun openInCalendar(activity: Activity, e: CalEvent) {
        try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
            activity.startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
            )
        } catch (_: Exception) {
            Toast.makeText(activity, "カレンダーアプリを開けませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    /** その日の予定の一覧を [container] に追加する。予定がなければ「予定はありません」。 */
    fun addEventRows(
        activity: Activity, container: LinearLayout, events: List<CalEvent>, date: LocalDate, onChanged: () -> Unit
    ) {
        if (events.isEmpty()) {
            container.addView(TextView(activity).apply {
                text = "予定はありません"; textSize = 14f; setTextColor(0xFF888888.toInt())
            })
            return
        }
        for (e in events) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(activity, 6), 0, dp(activity, 6))
                setOnClickListener { showEventDetail(activity, e, onChanged) }
            }
            row.addView(TextView(activity).apply {
                setBackgroundColor(e.color)
                layoutParams = LinearLayout.LayoutParams(dp(activity, 5), LinearLayout.LayoutParams.MATCH_PARENT)
                    .apply { marginEnd = dp(activity, 10) }
            })
            val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            body.addView(TextView(activity).apply { text = e.title; textSize = 16f })
            body.addView(TextView(activity).apply {
                textSize = 12f; setTextColor(0xFF888888.toInt())
                text = timeLabel(e, date) + if (e.calendarName.isNotBlank()) "　${e.calendarName}" else ""
            })
            row.addView(body)
            container.addView(row)
        }
        container.addView(TextView(activity).apply {
            text = "予定をタップすると、場所や説明などの詳細が表示されます。"
            textSize = 12f; setTextColor(0xFF888888.toInt()); setPadding(0, dp(activity, 6), 0, 0)
        })
    }

    private fun sameColor(a: Int, b: Int) = (a or 0xFF000000.toInt()) == (b or 0xFF000000.toInt())

    /** 背景色の上で読みやすい文字色（黒か白）。 */
    fun readableOn(bg: Int): Int {
        val r = (bg shr 16) and 0xFF
        val g = (bg shr 8) and 0xFF
        val b = bg and 0xFF
        return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255.0 > 0.6) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
    }

    /**
     * 色の丸いボタンの一覧。選んでいる色には「✓」と青い輪が付く。
     * [defaultLabel] を渡すと、先頭に「標準」（カレンダーの色のまま／元に戻す）のボタンが付き、押すと null が返る。
     * [selected] が null のときは、標準が選ばれている状態として表示する。
     */
    fun colorPicker(
        activity: Activity, colors: List<EventColor>, selected: Int?, defaultLabel: String?,
        onPick: (EventColor?) -> Unit
    ): View {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val tiles = ArrayList<EventColor?>()
        if (defaultLabel != null) tiles.add(null)
        tiles.addAll(colors)
        val size = dp(activity, 40)
        val margin = dp(activity, 4)
        for (rowTiles in tiles.chunked(6)) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (choice in rowTiles) {
                val isSelected = if (choice == null) selected == null else selected != null && sameColor(choice.color, selected)
                row.addView(TextView(activity).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(choice?.color ?: 0xFFEEEEEE.toInt())
                        setStroke(dp(activity, if (isSelected) 3 else 1), if (isSelected) 0xFF3482FF.toInt() else 0xFF999999.toInt())
                    }
                    if (choice == null) {
                        text = defaultLabel
                        textSize = 10f
                        setTextColor(0xFF555555.toInt())
                    } else {
                        text = if (isSelected) "✓" else ""
                        textSize = 16f
                        setTextColor(readableOn(choice.color))
                    }
                    setOnClickListener { onPick(choice) }
                }, LinearLayout.LayoutParams(size, size).apply { setMargins(margin, margin, margin, margin) })
            }
            box.addView(row)
        }
        return box
    }

    /**
     * 日本の電話番号：03-1234-5678、090-1234-5678、0120-123-456、09012345678、+81 90-1234-5678 など。
     * 日付（2026-11-20）や時刻を電話番号と取り違えないよう、「0から始まる10〜11桁」か「+81から始まる11〜12桁」に限る。
     */
    private val PHONE_PATTERN: Pattern = Pattern.compile(
        "(?<![0-9A-Za-z+])(?:\\+81[- ]?[1-9]\\d{0,3}|0\\d{1,4})[-ー‐−―]?\\d{1,4}[-ー‐−―]?\\d{3,4}(?![0-9])"
    )

    /**
     * 説明の文章のうち、URLはブラウザで開き、電話番号は電話アプリ（発信画面）で開くリンクにする。
     * メールアドレスも、メールアプリで開くリンクになる。
     */
    fun linkify(text: String): CharSequence {
        val spannable = SpannableString(text)
        Linkify.addLinks(spannable, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES)
        val phoneFilter = Linkify.MatchFilter { source, start, end ->
            val matched = source.subSequence(start, end).toString()
            val digits = matched.count { it in '0'..'9' }
            val lengthOk = if (matched.startsWith("+")) digits in 11..12 else digits in 10..11
            // URLの一部（アドレスの中の数字の並びなど）は、電話番号として扱わない
            lengthOk && spannable.getSpans(start, end, URLSpan::class.java).isEmpty()
        }
        val phoneUrl = Linkify.TransformFilter { _, url -> url.filter { it in '0'..'9' || it == '+' } }
        Linkify.addLinks(spannable, PHONE_PATTERN, "tel:", phoneFilter, phoneUrl)
        return spannable
    }

    /** 日時の表記。終日・複数日にまたがる予定にも対応。 */
    fun whenText(e: CalEvent): String {
        if (e.allDay) {
            val first = Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate()
            val endExclusive = Instant.ofEpochMilli(e.end).atZone(ZoneOffset.UTC).toLocalDate()
            val last = if (endExclusive.isAfter(first)) endExclusive.minusDays(1) else first
            return if (last == first) "${dateLabel(first)}　終日" else "${dateLabel(first)}〜${dateLabel(last)}　終日"
        }
        val zone = ZoneId.systemDefault()
        val begin = Instant.ofEpochMilli(e.begin).atZone(zone)
        val end = Instant.ofEpochMilli(e.end).atZone(zone)
        val beginTime = "%02d:%02d".format(begin.hour, begin.minute)
        val endTime = "%02d:%02d".format(end.hour, end.minute)
        return if (begin.toLocalDate() == end.toLocalDate()) {
            "${dateLabel(begin.toLocalDate())}\n$beginTime〜$endTime"
        } else {
            "${dateLabel(begin.toLocalDate())} $beginTime\n〜 ${dateLabel(end.toLocalDate())} $endTime"
        }
    }

    private val RRULE_DAYS = mapOf("MO" to "月", "TU" to "火", "WE" to "水", "TH" to "木", "FR" to "金", "SA" to "土", "SU" to "日")

    /** 繰り返しの規則（RRULE）を、「毎週（月・水）」のような読みやすい文にする。読み取れなければ「繰り返しあり」。 */
    fun describeRepeat(rule: String): String {
        if (rule.isBlank()) return ""
        val parts = rule.removePrefix("RRULE:").split(";").mapNotNull {
            val kv = it.split("=", limit = 2)
            if (kv.size == 2) kv[0].uppercase() to kv[1] else null
        }.toMap()
        val interval = parts["INTERVAL"]?.toIntOrNull() ?: 1
        var text = when (parts["FREQ"]) {
            "DAILY" -> if (interval == 1) "毎日" else "${interval}日ごと"
            "WEEKLY" -> if (interval == 1) "毎週" else "${interval}週間ごと"
            "MONTHLY" -> if (interval == 1) "毎月" else "${interval}か月ごと"
            "YEARLY" -> if (interval == 1) "毎年" else "${interval}年ごと"
            else -> return "繰り返しあり"
        }
        if (parts["FREQ"] == "WEEKLY") {
            val days = parts["BYDAY"]?.split(",")?.mapNotNull { RRULE_DAYS[it.takeLast(2)] }.orEmpty()
            if (days.isNotEmpty()) text += "（${days.joinToString("・")}）"
        }
        parts["COUNT"]?.let { text += "　${it}回" }
        parts["UNTIL"]?.let { until ->
            if (until.length >= 8) text += "　${until.substring(0, 4)}/${until.substring(4, 6)}/${until.substring(6, 8)}まで"
        }
        return text
    }

    /**
     * 予定の詳細を、アプリの中で全部表示する（日時・場所・説明・繰り返し・参加者・通知・カレンダー）。
     * 入っていない項目は出さない。ここから、色の変更と、カレンダーアプリで開く（編集する）ことができる。
     */
    fun showEventDetail(activity: Activity, e: CalEvent, onChanged: () -> Unit) {
        val info = CalendarRepository.eventInfo(activity, e.id)
        val detail = CalendarRepository.eventDetail(activity, e.id)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 12), dp(activity, 20), dp(activity, 4))
        }

        // 見出し：予定の色の帯 + タイトル
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(activity).apply {
            setBackgroundColor(e.color)
            layoutParams = LinearLayout.LayoutParams(dp(activity, 6), LinearLayout.LayoutParams.MATCH_PARENT)
                .apply { marginEnd = dp(activity, 12) }
        })
        head.addView(TextView(activity).apply { text = e.title; textSize = 20f })
        box.addView(head)

        fun row(label: String, value: String, links: Boolean = false, onClick: (() -> Unit)? = null) {
            if (value.isBlank()) return
            box.addView(TextView(activity).apply {
                text = label; textSize = 12f; setTextColor(0xFF888888.toInt()); setPadding(0, dp(activity, 14), 0, 0)
            })
            box.addView(TextView(activity).apply {
                textSize = 16f
                if (links) {
                    text = linkify(value)
                    movementMethod = LinkMovementMethod.getInstance() // 下線つきの部分をタップできるようにする
                } else {
                    text = value
                }
                if (onClick != null) setOnClickListener { onClick() }
            })
        }

        row("日時", whenText(e))
        if (detail != null) {
            row(
                if (detail.location.isNotEmpty()) "場所（タップで地図）" else "場所", detail.location,
                onClick = {
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(detail.location))))
                    } catch (_: Exception) {
                        Toast.makeText(activity, "地図アプリを開けませんでした", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            row("繰り返し", describeRepeat(detail.repeatRule))
            row("参加者", detail.attendees.joinToString("\n"))
            row("通知", detail.reminders.joinToString("\n"))
            row("説明", detail.description, links = true)
        }
        val calendarText = buildString {
            append(e.calendarName)
            if (info != null && info.accountName.isNotBlank() && info.accountName != e.calendarName) append("（${info.accountName}）")
            if (info != null && !info.writable) append("　読み取り専用")
        }
        row("カレンダー", calendarText)

        val builder = AlertDialog.Builder(activity)
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton("カレンダーアプリで開く（編集）") { _, _ -> openInCalendar(activity, e) }
            .setNegativeButton("閉じる", null)
        if (info != null && info.writable) {
            builder.setNeutralButton("色を変更") { _, _ -> showColorDialog(activity, e, info, onChanged) }
        }
        builder.show()
    }

    /** 既にある予定の色を選び直すダイアログ。選ぶとすぐに反映される。 */
    private fun showColorDialog(activity: Activity, e: CalEvent, info: EventInfo, onChanged: () -> Unit) {
        val colors = CalendarRepository.eventColorsFor(activity, info.accountName, info.accountType)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 12), dp(activity, 20), 0)
        }
        var dialog: AlertDialog? = null
        box.addView(TextView(activity).apply {
            text = "「標準」は、カレンダー本来の色に戻します。繰り返しの予定は、すべての回の色が変わります。"
            textSize = 12f
            setTextColor(0xFF888888.toInt())
            setPadding(0, 0, 0, dp(activity, 8))
        })
        // 標準の色を選んでいる印は付けない（今の色がカレンダー本来の色かどうかは、ここでは分からないため）
        box.addView(colorPicker(activity, colors, e.color, "標準") { choice ->
            val ok = CalendarRepository.setEventColor(activity, e.id, choice)
            Toast.makeText(activity, if (ok) "色を変更しました" else "色を変更できませんでした", Toast.LENGTH_SHORT).show()
            dialog?.dismiss()
            if (ok) {
                CalendarWidget.refreshAll(activity)
                onChanged()
            }
        })
        val created = AlertDialog.Builder(activity)
            .setTitle("「${e.title}」の色")
            .setView(box)
            .setNegativeButton("閉じる", null)
            .create()
        dialog = created
        created.show()
    }

    /** カレンダーの権限がないときに表示する、説明と許可ボタン。 */
    fun permissionBlock(host: MainActivity): View {
        val box = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        box.addView(TextView(host).apply {
            textSize = 14f; setPadding(0, dp(host, 8), 0, dp(host, 8))
            text = "予定を表示・追加するには、カレンダーへのアクセスの許可が必要です。\n\n" +
                "端末に登録したGoogleアカウントのカレンダーを読み書きするためだけに使い、" +
                "予定の内容をこのアプリが外部へ送信することはありません。" +
                "Googleカレンダーとの同期は、端末の同期設定に従って行われます。"
        })
        box.addView(Button(host).apply {
            text = "カレンダーへのアクセスを許可"
            setOnClickListener { host.requestCalendarPermission() }
        })
        if (host.permissionDenied) {
            box.addView(TextView(host).apply {
                textSize = 14f; setPadding(0, dp(host, 12), 0, dp(host, 4))
                text = "許可のダイアログが出ない場合は、アプリ情報の「権限」からカレンダーを許可してください。"
            })
            box.addView(Button(host).apply {
                text = "アプリ情報の設定画面を開く"
                setOnClickListener {
                    try {
                        host.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${host.packageName}"))
                        )
                    } catch (_: Exception) {
                        Toast.makeText(host, "この端末では開けませんでした", Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        return box
    }
}
