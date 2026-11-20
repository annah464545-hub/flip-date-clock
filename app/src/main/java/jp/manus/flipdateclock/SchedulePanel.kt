package jp.manus.flipdateclock

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.provider.CalendarContract
import android.text.InputType
import android.view.View
import android.widget.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** 「スケジュール」タブ：予定を追加する入力画面。追加先は端末のGoogleカレンダー。 */
class SchedulePanel(host: MainActivity) : Panel(host) {
    private var date: LocalDate = host.selectedDate
    private var lastHostDate: LocalDate = host.selectedDate

    // 入力途中の内容（画面を作り直しても失わないように保持する）
    private var draftTitle = ""
    private var allDay = false
    private var startMinutes = 9 * 60
    private var endMinutes = 10 * 60
    private var selectedCalendar = 0
    private var draftColor: EventColor? = null // null は「標準」（カレンダー本来の色）
    private var titleEdit: EditText? = null

    private fun timeText(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

    /**
     * カレンダーアプリの「予定の追加」画面を、今の入力（タイトル・日付・時刻・終日）を引き継いで開く。
     * 終日の予定は、Androidの決まりに従って「UTCの0時〜翌0時」で渡す。
     * 保存先のカレンダーは、開いた先のアプリで選ぶ。保存後にこのアプリへ戻ると、一覧は自動で更新される。
     */
    private fun openCalendarEditor(title: String) {
        val begin: Long
        val end: Long
        if (allDay) {
            begin = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            end = begin + 24L * 60 * 60 * 1000
        } else {
            val base = date.atStartOfDay(ZoneId.systemDefault())
            begin = base.plusMinutes(startMinutes.toLong()).toInstant().toEpochMilli()
            end = base.plusMinutes(endMinutes.toLong()).toInstant().toEpochMilli()
        }
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
        try {
            host.startActivity(intent)
        } catch (_: Exception) {
            toast("カレンダーアプリの入力画面を開けませんでした")
        }
    }

    override fun render() {
        // ウィジェットのマスや「＋」から開かれて日付が変わったときは、入力の日付もそれに合わせる
        if (host.selectedDate != lastHostDate) {
            lastHostDate = host.selectedDate
            date = host.selectedDate
        }
        draftTitle = titleEdit?.text?.toString() ?: draftTitle
        titleEdit = null
        container.removeAllViews()
        container.addView(header("スケジュールを追加"))

        if (!CalendarRepository.hasReadPermission(host) || !CalendarRepository.hasWritePermission(host)) {
            container.addView(CalendarUi.permissionBlock(host))
            return
        }
        val calendars = CalendarRepository.writableCalendars(host)
        if (calendars.isEmpty()) {
            container.addView(label(
                "予定を書き込めるカレンダーが見つかりません。端末にGoogleアカウントを登録し、カレンダーの同期をオンにしてください。"
            ))
            return
        }
        if (selectedCalendar !in calendars.indices) selectedCalendar = 0

        val title = EditText(host).apply {
            hint = "イベントタイトルを入力してください"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(draftTitle)
        }
        titleEdit = title
        container.addView(title)

        // 日付
        container.addView(Button(host).apply {
            text = "日付　${CalendarUi.dateLabel(date)}"
            setOnClickListener {
                DatePickerDialog(host, { _, y, m, d ->
                    date = LocalDate.of(y, m + 1, d)
                    render()
                }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            }
        })

        // 時刻（終日のときは隠す）
        val timeRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        val startButton = Button(host)
        val endButton = Button(host)
        fun refreshTimeButtons() {
            startButton.text = "開始 ${timeText(startMinutes)}"
            endButton.text = "終了 ${timeText(endMinutes)}"
        }
        refreshTimeButtons()
        startButton.setOnClickListener {
            TimePickerDialog(host, { _, h, m ->
                val length = (endMinutes - startMinutes).coerceAtLeast(30)
                startMinutes = h * 60 + m
                // 終了時刻は、これまでの長さを保ったまま動かす（日をまたがない範囲で）
                endMinutes = (startMinutes + length).coerceAtMost(24 * 60 - 1)
                refreshTimeButtons()
            }, startMinutes / 60, startMinutes % 60, true).show()
        }
        endButton.setOnClickListener {
            TimePickerDialog(host, { _, h, m -> endMinutes = h * 60 + m; refreshTimeButtons() },
                endMinutes / 60, endMinutes % 60, true).show()
        }
        timeRow.addView(startButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(endButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.visibility = if (allDay) View.GONE else View.VISIBLE

        container.addView(Switch(host).apply {
            text = "終日"
            isChecked = allDay
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, checked ->
                allDay = checked
                timeRow.visibility = if (checked) View.GONE else View.VISIBLE
            }
        })
        container.addView(timeRow)

        // 追加先のカレンダー
        container.addView(label("追加先のカレンダー", 12f, 12))
        val spinner = Spinner(host)
        spinner.adapter = ArrayAdapter(host, android.R.layout.simple_spinner_item, calendars.map { it.label }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(selectedCalendar)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                // 追加先を変えたら、色の候補（アカウントごとに違う）も変わるので、色は標準に戻して作り直す
                if (position != selectedCalendar) {
                    selectedCalendar = position
                    draftColor = null
                    render()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        container.addView(spinner)

        // 予定の色（Googleカレンダーと同じ色から選ぶ。選ばなければ、カレンダー本来の色）
        val target = calendars[selectedCalendar]
        container.addView(label("色", 12f, 12))
        container.addView(CalendarUi.colorPicker(
            host, CalendarRepository.eventColorsFor(host, target.account, target.accountType), draftColor?.color, "標準"
        ) { draftColor = it; render() })

        container.addView(Button(host).apply {
            text = "予定を追加"
            setOnClickListener {
                val name = title.text.toString().trim()
                if (name.isEmpty()) { toast("タイトルを入力してください"); return@setOnClickListener }
                if (!allDay && endMinutes <= startMinutes) { toast("終了時刻は開始より後にしてください"); return@setOnClickListener }
                val calendar = calendars.getOrNull(selectedCalendar) ?: return@setOnClickListener
                val result = CalendarRepository.insertEvent(
                    host, calendar.id, name, date, allDay, startMinutes, endMinutes, draftColor
                )
                if (result == InsertResult.FAILED) {
                    toast("追加できませんでした")
                } else {
                    toast(if (result == InsertResult.OK) "予定を追加しました" else "予定を追加しました（色は設定できませんでした）")
                    draftTitle = ""
                    draftColor = null
                    render()
                    CalendarWidget.refreshAll(host)
                }
            }
        })

        // 場所・参加者・通知・繰り返しなどの詳細まで入れたいとき：入力済みのタイトルと日時を引き継いで、カレンダーアプリの入力画面を開く
        container.addView(Button(host).apply {
            text = "詳細を入力して登録（カレンダーアプリ）"
            setOnClickListener { openCalendarEditor(title.text.toString().trim()) }
        })
        container.addView(label(
            "場所・参加者・通知・繰り返しなどを入れたいときは、こちらから。ここで入力したタイトルと日時を引き継いで、" +
                "カレンダーアプリの入力画面が開きます。そこで保存すれば、登録は1回で済みます。" +
                "簡単な予定は、上の「予定を追加」で登録できます。",
            12f, 4, 0xFF888888.toInt()
        ))
        container.addView(label("追加した予定は、端末の同期設定に従ってGoogleカレンダーへ送られます。", 12f, 4, 0xFF888888.toInt()))

        // この日の予定（追加できたか、その日にほかに何があるかを確認できるように）
        container.addView(label("この日の予定（${CalendarUi.dateLabel(date)}）", 16f, 24))
        CalendarUi.addEventRows(host, container, CalendarRepository.eventsOn(host, date), date) { render() }
    }
}
