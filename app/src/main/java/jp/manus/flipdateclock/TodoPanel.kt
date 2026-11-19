package jp.manus.flipdateclock

import android.app.AlertDialog
import android.widget.Button

/** 「ToDo」タブ：ToDoの追加・完了のチェック・編集・削除。 */
class TodoPanel(host: MainActivity) : Panel(host) {
    private val draft = TodoDraft()

    override fun render() {
        container.removeAllViews()
        container.addView(header("ToDo"))
        container.addView(label(
            "ToDoはこのアプリの中だけに保存されます（Googleとは同期しません）。機種変更のときは、「設定」タブの「バックアップ」で書き出してください。",
            12f, 0, 0xFF888888.toInt()
        ))
        container.addView(TodoUi.addForm(host, draft) { render() })

        val items = TodoRepository.sorted(TodoRepository.all(host))
        val open = items.filter { !it.done }
        val done = items.filter { it.done }

        container.addView(label("未完了（${open.size}件）", 16f, 24))
        if (open.isEmpty()) container.addView(label("未完了のToDoはありません", 14f, 0, 0xFF888888.toInt()))
        open.forEach { container.addView(TodoUi.row(host, it, true) { render() }) }

        if (done.isNotEmpty()) {
            container.addView(label("完了済み（${done.size}件）", 16f, 24))
            done.forEach { container.addView(TodoUi.row(host, it, true) { render() }) }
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
