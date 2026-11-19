package jp.manus.flipdateclock

import android.app.AlertDialog
import android.widget.Button
import java.time.LocalDate

/**
 * 「ToDo」タブ：ToDoの追加・完了のチェック・編集・削除。
 * 未完了のToDoは、状況ごとに「期限切れ／いま取り組めるもの／これから／期限なし」の順に並べる。
 */
class TodoPanel(host: MainActivity) : Panel(host) {
    private val draft = TodoDraft()

    private fun section(title: String, items: List<TodoItem>, color: Int? = null) {
        if (items.isEmpty()) return
        container.addView(label("$title（${items.size}件）", 16f, 24, color))
        items.forEach { container.addView(TodoUi.row(host, it, true) { render() }) }
    }

    override fun render() {
        container.removeAllViews()
        container.addView(header("ToDo"))
        container.addView(label(
            "ToDoはこのアプリの中だけに保存されます（Googleとは同期しません）。機種変更のときは、「設定」タブの「バックアップ」で書き出してください。",
            12f, 0, 0xFF888888.toInt()
        ))
        container.addView(TodoUi.addForm(host, draft) { render() })

        val today = LocalDate.now()
        val all = TodoRepository.all(host)
        val open = all.filter { !it.done }
        val overdue = open.filter { it.isOverdue(today) }.sortedBy { it.end }
        val active = open.filter { it.activeOn(today) }.sortedBy { it.end }
        val upcoming = open.filter { val s = it.effectiveStart; s != null && s.isAfter(today) }.sortedBy { it.effectiveStart }
        val noDue = open.filter { it.kind == TodoItem.Kind.NONE }.sortedBy { it.createdAt }
        val done = all.filter { it.done }.sortedByDescending { it.createdAt }

        if (all.isEmpty()) {
            container.addView(label("ToDoはまだありません", 14f, 24, 0xFF888888.toInt()))
            return
        }
        section("期限切れ", overdue, host.getColor(R.color.widget_sun))
        section("いま取り組めるもの", active)
        section("これから", upcoming)
        section("期限なし", noDue)
        if (open.isEmpty()) container.addView(label("未完了のToDoはありません", 14f, 24, 0xFF888888.toInt()))

        if (done.isNotEmpty()) {
            section("完了済み", done)
            container.addView(Button(host).apply {
                text = "完了済みをすべて削除"
                setOnClickListener {
                    AlertDialog.Builder(host)
                        .setMessage("完了済みの${done.size}件を削除しますか？")
                        .setPositiveButton("削除") { _, _ ->
                            TodoRepository.clearDone(host)
                            CalendarWidget.refreshAll(host)
                            render()
                        }
                        .setNegativeButton("キャンセル", null)
                        .show()
                }
            })
        }
    }
}
