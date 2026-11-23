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

    private fun todoRows(items: List<TodoItem>) {
        // 残り日数は、画面で見ている日を起点に数える（明日の画面なら、明日から見た残り日数）
        items.forEach { container.addView(TodoUi.row(host, it, true, host.selectedDate) { render() }) }
    }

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
        val seasonal = SeasonalEvents.namesFor(date)
        if (seasonal.isNotEmpty()) {
            container.addView(label(seasonal.joinToString("・"), 14f, 2, host.getColor(R.color.widget_event_green)))
        }

        // ---- 予定
        container.addView(label("予定", 16f, 20))
        if (CalendarRepository.hasReadPermission(host)) {
            CalendarUi.addEventRows(host, container, CalendarRepository.eventsOn(host, date), date) { render() }
        } else {
            container.addView(CalendarUi.permissionBlock(host))
        }

        // ---- ToDo（タスク）
        val all = TodoRepository.all(host)

        // 今日を見ているときだけ、期限切れを先頭に出す（見逃さないように）
        if (date == today) {
            val overdue = all.filter { it.isOverdue(today) }.sortedBy { it.end }
            if (overdue.isNotEmpty()) {
                container.addView(label("期限切れのToDo（${overdue.size}件）", 16f, 24, host.getColor(R.color.widget_sun)))
                todoRows(overdue)
            }
        }

        // その日に取り組めるToDo（指定日・〜まで・期間のうち、その日が含まれるもの）
        val active = TodoRepository.sorted(all.filter { it.activeOn(date) })
        container.addView(label(if (date == today) "今日のToDo" else "この日のToDo", 16f, 24))
        if (active.isEmpty()) {
            container.addView(label("この日に取り組むToDoはありません", 14f, 0, 0xFF888888.toInt()))
        } else {
            todoRows(active)
        }

        // 期限なしは、日付に関係ないので、今日を見ているときにだけ1か所にまとめて出す
        if (date == today) {
            val noDue = all.filter { !it.done && it.kind == TodoItem.Kind.NONE }.sortedBy { it.createdAt }
            if (noDue.isNotEmpty()) {
                container.addView(label("期限なしのToDo（${noDue.size}件）", 16f, 24))
                todoRows(noDue)
            }
        }
    }
}
