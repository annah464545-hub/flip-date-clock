package jp.manus.flipdateclock

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.*

/** ToDoの一覧画面。追加・完了のチェック・編集・削除ができる。 */
class TodoActivity : Activity() {
    private lateinit var container: LinearLayout
    private val draft = TodoDraft()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(container) })
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        container.removeAllViews()
        container.addView(TextView(this).apply {
            text = "← 戻る"; textSize = 16f; setPadding(0, 0, 0, dp(12))
            setOnClickListener { finish() }
        })
        container.addView(TextView(this).apply { text = "ToDo"; textSize = 24f })
        container.addView(TextView(this).apply {
            textSize = 12f; setTextColor(0xFF888888.toInt()); setPadding(0, dp(2), 0, dp(8))
            text = "ToDoはこのアプリの中だけに保存されます（Googleとは同期しません）。機種変更のときは、設定画面の「バックアップ」で書き出してください。"
        })
        container.addView(TodoUi.addForm(this, draft) { render() })

        val items = TodoRepository.sorted(TodoRepository.all(this))
        val open = items.filter { !it.done }
        val done = items.filter { it.done }

        container.addView(TextView(this).apply { text = "未完了（${open.size}件）"; textSize = 16f; setPadding(0, dp(24), 0, dp(4)) })
        if (open.isEmpty()) {
            container.addView(TextView(this).apply { text = "未完了のToDoはありません"; textSize = 14f; setTextColor(0xFF888888.toInt()) })
        }
        open.forEach { container.addView(TodoUi.row(this, it, true) { render() }) }

        if (done.isNotEmpty()) {
            container.addView(TextView(this).apply { text = "完了済み（${done.size}件）"; textSize = 16f; setPadding(0, dp(24), 0, dp(4)) })
            done.forEach { container.addView(TodoUi.row(this, it, true) { render() }) }
            container.addView(Button(this).apply {
                text = "完了済みをすべて削除"
                setOnClickListener {
                    AlertDialog.Builder(this@TodoActivity)
                        .setMessage("完了済みの${done.size}件を削除しますか？")
                        .setPositiveButton("削除") { _, _ ->
                            TodoRepository.clearDone(this@TodoActivity)
                            CalendarWidget.refreshAll(this@TodoActivity)
                            render()
                        }
                        .setNegativeButton("キャンセル", null)
                        .show()
                }
            })
        }
    }
}
