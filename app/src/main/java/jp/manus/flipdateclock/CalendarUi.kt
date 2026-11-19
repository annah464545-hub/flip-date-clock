package jp.manus.flipdateclock

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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
    fun addEventRows(activity: Activity, container: LinearLayout, events: List<CalEvent>, date: LocalDate) {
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
                setOnClickListener { openInCalendar(activity, e) }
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
            text = "予定をタップすると、カレンダーアプリで開きます。"
            textSize = 12f; setTextColor(0xFF888888.toInt()); setPadding(0, dp(activity, 6), 0, 0)
        })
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
