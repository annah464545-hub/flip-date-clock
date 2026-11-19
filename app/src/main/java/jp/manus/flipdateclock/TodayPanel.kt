package jp.manus.flipdateclock

import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate

/**
 * 「本日の確認」タブ：その日の予定と、ToDo（タスク）をまとめて確認する画面。
 * 「‹」「›」で前後の日、「今日」で今日に戻る。今日を表示しているときは、期限切れ・期限なしのToDoも並べる。
 */
class TodayPanel(host: MainActivity) : Panel(host) {

    private fun navButton(text: String, widthDp: Int, onClick: () -> Unit) = Button(host).apply {
        this.text = text
        minWidth = 0
        minimumWidth = 0
        setPadding(0, 0, 0, 0)
        setOnClickListener { onClick() }
    }.also { it.layoutParams = LinearLayout.LayoutParams(dp(widthDp), LinearLayout.LayoutParams.WRAP_CONTENT) }

    override fun render() {
        container.removeAllViews()
        val date = host.selectedDate
        val today = LocalDate.now()
        container.addView(header("本日の予定とタスクの確認"))

        // 日付の移動
        val nav = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nav.addView(navButton("‹", 44) { host.selectedDate = host.selectedDate.minusDays(1); render() })
        nav.addView(TextView(host).apply {
            text = CalendarUi.dateLabel(date) + if (date == today) "　今日" else ""
            textSize = 18f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(navButton("›", 44) { host.selectedDate = host.selectedDate.plusDays(1); render() })
        nav.addView(navButton("今日", 56) { host.selectedDate = LocalDate.now(); render() })
        container.addView(nav)

        CalendarUi.holidayName(host, date)?.let {
            container.addView(label(it, 14f, 4, host.getColor(R.color.widget_sun)))
        }

        // ---- 予定
        container.addView(label("予定", 16f, 20))
        if (CalendarRepository.hasReadPermission(host)) {
            CalendarUi.addEventRows(host, container, CalendarRepository.eventsOn(host, date), date)
        } else {
            container.addView(CalendarUi.permissionBlock(host))
        }

        // ---- ToDo（タスク）
        val all = TodoRepository.all(host)
        val dueToday = TodoRepository.sorted(all.filter { it.due == date })
        container.addView(label(if (date == today) "ToDo（今日が期限）" else "ToDo（この日が期限）", 16f, 24))
        if (dueToday.isEmpty()) container.addView(label("この日が期限のToDoはありません", 14f, 0, 0xFF888888.toInt()))
        dueToday.forEach { container.addView(TodoUi.row(host, it, false) { render() }) }

        if (date == today) {
            val overdue = all.filter { !it.done && it.due != null && it.due.isBefore(today) }.sortedBy { it.due }
            if (overdue.isNotEmpty()) {
                container.addView(label("期限切れのToDo（${overdue.size}件）", 16f, 24, host.getColor(R.color.widget_sun)))
                overdue.forEach { container.addView(TodoUi.row(host, it, true) { render() }) }
            }
            val noDue = all.filter { !it.done && it.due == null }.sortedBy { it.createdAt }
            if (noDue.isNotEmpty()) {
                container.addView(label("期限なしのToDo（${noDue.size}件）", 16f, 24))
                noDue.forEach { container.addView(TodoUi.row(host, it, false) { render() }) }
            }
        }
    }
}
