package jp.manus.flipdateclock

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings
import android.view.View
import android.widget.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 1日分の画面。その日の予定の一覧と、予定の追加フォームを表示する。
 * カレンダーの権限がまだないときは、許可を求める。
 * ウィジェットのマスや「＋」をタップすると開く。
 */
class DayActivity : Activity() {
    private lateinit var date: LocalDate
    private lateinit var container: LinearLayout

    // 追加フォームの入力状態（画面を作り直しても失わないように保持する）
    private var draftTitle = ""
    private var draftAllDay = false
    private var startMinutes = 9 * 60
    private var endMinutes = 10 * 60
    private var selectedCalendar = 0
    private var titleEdit: EditText? = null
    private var permissionDenied = false
    private val todoDraft = TodoDraft()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun hasPermission() = CalendarRepository.hasReadPermission(this) && CalendarRepository.hasWritePermission(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        date = LocalDate.ofEpochDay(intent.getLongExtra(EXTRA_EPOCH_DAY, LocalDate.now().toEpochDay()))
        todoDraft.due = date
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(container) })
    }

    override fun onResume() {
        super.onResume()
        render()
        // 設定アプリで権限を許可して戻ってきた場合も、ウィジェットに反映する
        CalendarWidget.refreshAll(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        permissionDenied = !(grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED })
        render()
        CalendarWidget.refreshAll(this)
    }

    private fun weekdayJa(d: LocalDate) = arrayOf("日", "月", "火", "水", "木", "金", "土")[d.dayOfWeek.value % 7]

    private fun timeText(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

    private fun render() {
        draftTitle = titleEdit?.text?.toString() ?: draftTitle
        container.removeAllViews()

        container.addView(TextView(this).apply {
            text = "← 戻る"; textSize = 16f; setPadding(0, 0, 0, dp(12))
            setOnClickListener { finish() }
        })
        container.addView(TextView(this).apply {
            text = "${date.year}年${date.monthValue}月${date.dayOfMonth}日（${weekdayJa(date)}）"
            textSize = 24f
        })
        val holiday = HolidayRepository.nameFor(this, "${date.year}/${date.monthValue}/${date.dayOfMonth}")
            ?: JapaneseHolidays.nameFor(date)
        if (holiday != null) {
            container.addView(TextView(this).apply {
                text = holiday; textSize = 14f; setTextColor(getColor(R.color.widget_sun))
            })
        }

        // 予定（カレンダーの権限が必要）→ ToDo（権限不要）→ 予定の追加フォーム
        if (hasPermission()) renderEvents() else renderPermission()
        renderTodos()
        if (hasPermission()) renderForm()
    }

    private fun renderTodos() {
        container.addView(TextView(this).apply { text = "ToDo（この日が期限）"; textSize = 16f; setPadding(0, dp(24), 0, dp(4)) })
        val todos = TodoRepository.dueOn(this, date)
        if (todos.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "この日が期限のToDoはありません"; textSize = 14f; setTextColor(0xFF888888.toInt())
            })
        }
        todos.forEach { container.addView(TodoUi.row(this, it, false) { render() }) }
        container.addView(TodoUi.addForm(this, todoDraft) { render() })
        container.addView(Button(this).apply {
            text = "ToDo一覧を開く"
            setOnClickListener { startActivity(Intent(this@DayActivity, TodoActivity::class.java)) }
        })
    }

    private fun renderPermission() {
        container.addView(TextView(this).apply {
            textSize = 14f; setPadding(0, dp(20), 0, dp(8))
            text = "予定を表示・追加するには、カレンダーへのアクセスの許可が必要です。\n\n" +
                "端末に登録したGoogleアカウントのカレンダーを読み書きするためだけに使い、" +
                "予定の内容をこのアプリが外部へ送信することはありません。" +
                "Googleカレンダーとの同期は、端末の同期設定に従って行われます。"
        })
        container.addView(Button(this).apply {
            text = "カレンダーへのアクセスを許可"
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), 11)
            }
        })
        if (permissionDenied) {
            container.addView(TextView(this).apply {
                textSize = 14f; setPadding(0, dp(12), 0, dp(4))
                text = "許可のダイアログが出ない場合は、アプリ情報の「権限」からカレンダーを許可してください。"
            })
            container.addView(Button(this).apply {
                text = "アプリ情報の設定画面を開く"
                setOnClickListener {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } catch (_: Exception) { toast("この端末では開けませんでした") }
                }
            })
        }
    }

    private fun renderEvents() {
        container.addView(TextView(this).apply { text = "予定"; textSize = 16f; setPadding(0, dp(20), 0, dp(4)) })
        val events = CalendarRepository.eventsOn(this, date)
        if (events.isEmpty()) {
            container.addView(TextView(this).apply { text = "予定はありません"; textSize = 14f; setTextColor(0xFF888888.toInt()) })
            return
        }
        val zone = ZoneId.systemDefault()
        for (e in events) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener { openInCalendar(e) }
            }
            row.addView(TextView(this).apply {
                setBackgroundColor(e.color)
                layoutParams = LinearLayout.LayoutParams(dp(5), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(10) }
            })
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            body.addView(TextView(this).apply { text = e.title; textSize = 16f })
            body.addView(TextView(this).apply {
                textSize = 12f; setTextColor(0xFF666666.toInt())
                text = timeLabel(e, zone) + if (e.calendarName.isNotBlank()) "　${e.calendarName}" else ""
            })
            row.addView(body)
            container.addView(row)
        }
        container.addView(TextView(this).apply {
            text = "予定をタップすると、カレンダーアプリで開きます。"
            textSize = 12f; setTextColor(0xFF888888.toInt()); setPadding(0, dp(6), 0, 0)
        })
    }

    private fun timeLabel(e: CalEvent, zone: ZoneId): String {
        if (e.allDay) return "終日"
        val begin = Instant.ofEpochMilli(e.begin).atZone(zone)
        val end = Instant.ofEpochMilli(e.end).atZone(zone)
        val start = if (begin.toLocalDate() == date) "%02d:%02d".format(begin.hour, begin.minute) else "前日から"
        val finish = if (end.toLocalDate() == date) "%02d:%02d".format(end.hour, end.minute) else "翌日以降"
        return "$start〜$finish"
    }

    private fun openInCalendar(e: CalEvent) {
        try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
            startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
            )
        } catch (_: Exception) {
            toast("カレンダーアプリを開けませんでした")
        }
    }

    private fun renderForm() {
        container.addView(TextView(this).apply { text = "予定を追加"; textSize = 16f; setPadding(0, dp(28), 0, dp(4)) })
        val calendars = CalendarRepository.writableCalendars(this)
        if (calendars.isEmpty()) {
            container.addView(TextView(this).apply {
                textSize = 14f
                text = "予定を書き込めるカレンダーが見つかりません。端末にGoogleアカウントを登録し、" +
                    "カレンダーの同期をオンにしてください。"
            })
            return
        }
        if (selectedCalendar !in calendars.indices) selectedCalendar = 0

        val title = EditText(this).apply {
            hint = "予定のタイトル"; setSingleLine(true); setText(draftTitle)
        }
        titleEdit = title
        container.addView(title)

        val timeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val startButton = Button(this)
        val endButton = Button(this)
        fun refreshTimeButtons() {
            startButton.text = "開始 ${timeText(startMinutes)}"
            endButton.text = "終了 ${timeText(endMinutes)}"
        }
        refreshTimeButtons()
        startButton.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                val length = (endMinutes - startMinutes).coerceAtLeast(30)
                startMinutes = h * 60 + m
                // 終了時刻は、これまでの長さを保ったまま動かす（日をまたがない範囲で）
                endMinutes = (startMinutes + length).coerceAtMost(24 * 60 - 1)
                refreshTimeButtons()
            }, startMinutes / 60, startMinutes % 60, true).show()
        }
        endButton.setOnClickListener {
            TimePickerDialog(this, { _, h, m -> endMinutes = h * 60 + m; refreshTimeButtons() },
                endMinutes / 60, endMinutes % 60, true).show()
        }
        timeRow.addView(startButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(endButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val allDay = CheckBox(this).apply {
            text = "終日"; isChecked = draftAllDay
            setOnCheckedChangeListener { _, checked ->
                draftAllDay = checked
                timeRow.visibility = if (checked) View.GONE else View.VISIBLE
            }
        }
        container.addView(allDay)
        timeRow.visibility = if (draftAllDay) View.GONE else View.VISIBLE
        container.addView(timeRow)

        container.addView(TextView(this).apply { text = "追加先のカレンダー"; textSize = 12f; setPadding(0, dp(12), 0, 0) })
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, calendars.map { it.label }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(selectedCalendar)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { selectedCalendar = position }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        container.addView(spinner)

        container.addView(Button(this).apply {
            text = "この日に予定を追加"
            setOnClickListener {
                val name = title.text.toString().trim()
                if (name.isEmpty()) { toast("タイトルを入力してください"); return@setOnClickListener }
                if (!draftAllDay && endMinutes <= startMinutes) { toast("終了時刻は開始より後にしてください"); return@setOnClickListener }
                val calendar = calendars.getOrNull(selectedCalendar) ?: return@setOnClickListener
                val ok = CalendarRepository.insertEvent(
                    this@DayActivity, calendar.id, name, date, draftAllDay, startMinutes, endMinutes
                )
                if (ok) {
                    toast("予定を追加しました")
                    draftTitle = ""
                    titleEdit = null
                    render()
                    CalendarWidget.refreshAll(this@DayActivity)
                } else {
                    toast("追加できませんでした")
                }
            }
        })
        container.addView(TextView(this).apply {
            textSize = 12f; setTextColor(0xFF888888.toInt()); setPadding(0, dp(8), 0, 0)
            text = "追加した予定は、端末の同期設定に従ってGoogleカレンダーへ送られます。"
        })
    }

    companion object {
        const val EXTRA_EPOCH_DAY = "epoch_day"
    }
}
