package jp.manus.flipdateclock

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.graphics.Paint
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import java.time.LocalDate

/** ToDoの追加フォームの入力途中の内容（画面を作り直しても失わないように持っておく）。 */
class TodoDraft(var title: String = "", var due: LocalDate? = null)

/** 「ToDo」タブ(TodoPanel)と「本日の確認」タブ(TodayPanel)で共通に使う、ToDoの行・追加フォーム・編集ダイアログ。 */
object TodoUi {
    private val WEEKDAYS = arrayOf("日", "月", "火", "水", "木", "金", "土")

    fun dueLabel(date: LocalDate): String {
        val prefix = if (date.year == LocalDate.now().year) "" else "${date.year}/"
        return "$prefix${date.monthValue}/${date.dayOfMonth}（${WEEKDAYS[date.dayOfWeek.value % 7]}）"
    }

    private fun dp(activity: Activity, value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private fun changed(activity: Activity) {
        CalendarWidget.refreshAll(activity)
    }

    /** ToDoの1行。チェックで完了を切り替え、本文をタップで編集する。 */
    fun row(activity: Activity, item: TodoItem, showDue: Boolean, onChanged: () -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
        }
        val check = CheckBox(activity)
        check.isChecked = item.done
        check.setOnCheckedChangeListener { _, checked ->
            TodoRepository.setDone(activity, item.id, checked)
            changed(activity)
            onChanged()
        }
        row.addView(check)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(activity, 6), 0, dp(activity, 6))
            setOnClickListener { showEditDialog(activity, item, onChanged) }
        }
        val title = TextView(activity).apply {
            text = item.title
            textSize = 16f
            if (item.done) {
                paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                setTextColor(0xFF999999.toInt())
            }
        }
        body.addView(title)
        val due = item.due
        if (showDue && due != null) {
            body.addView(TextView(activity).apply {
                textSize = 12f
                text = "期限 ${dueLabel(due)}"
                val overdue = !item.done && due.isBefore(LocalDate.now())
                setTextColor(if (overdue) activity.getColor(R.color.widget_sun) else 0xFF666666.toInt())
            })
        }
        row.addView(body, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun pickDate(activity: Activity, initial: LocalDate?, onPicked: (LocalDate) -> Unit) {
        val base = initial ?: LocalDate.now()
        DatePickerDialog(activity, { _, y, m, d -> onPicked(LocalDate.of(y, m + 1, d)) },
            base.year, base.monthValue - 1, base.dayOfMonth).show()
    }

    /** ToDoの追加フォーム（タイトル・期限・追加ボタン）。追加できたら [onAdded] を呼ぶ。 */
    fun addForm(activity: Activity, draft: TodoDraft, onAdded: () -> Unit): View {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val edit = EditText(activity).apply {
            hint = "ToDoの内容"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(draft.title)
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { draft.title = s?.toString().orEmpty() }
        })
        box.addView(edit)

        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val dueButton = Button(activity)
        fun refreshDue() { dueButton.text = draft.due?.let { "期限 ${dueLabel(it)}" } ?: "期限なし" }
        refreshDue()
        dueButton.setOnClickListener { pickDate(activity, draft.due) { draft.due = it; refreshDue() } }
        val clearButton = Button(activity).apply {
            text = "期限なし"
            setOnClickListener { draft.due = null; refreshDue() }
        }
        row.addView(dueButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        row.addView(clearButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row)

        box.addView(Button(activity).apply {
            text = "ToDoを追加"
            setOnClickListener {
                val ok = TodoRepository.add(activity, draft.title, draft.due)
                if (ok) {
                    draft.title = ""
                    changed(activity)
                    onAdded()
                } else {
                    Toast.makeText(activity, "ToDoの内容を入力してください", Toast.LENGTH_SHORT).show()
                }
            }
        })
        return box
    }

    /** 編集ダイアログ。内容と期限の変更、削除ができる。 */
    fun showEditDialog(activity: Activity, item: TodoItem, onChanged: () -> Unit) {
        var due = item.due
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), 0)
        }
        val edit = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(item.title)
            setSelection(text.length)
        }
        box.addView(edit)
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val dueButton = Button(activity)
        fun refreshDue() { dueButton.text = due?.let { "期限 ${dueLabel(it)}" } ?: "期限なし（タップで設定）" }
        refreshDue()
        dueButton.setOnClickListener { pickDate(activity, due) { due = it; refreshDue() } }
        row.addView(dueButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        row.addView(Button(activity).apply {
            text = "なし"
            setOnClickListener { due = null; refreshDue() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row)

        AlertDialog.Builder(activity)
            .setTitle("ToDoを編集")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val title = edit.text.toString().trim().take(TodoRepository.MAX_TITLE)
                if (title.isEmpty()) {
                    Toast.makeText(activity, "ToDoの内容を入力してください", Toast.LENGTH_SHORT).show()
                } else {
                    TodoRepository.update(activity, item.copy(title = title, due = due))
                    changed(activity)
                    onChanged()
                }
            }
            .setNeutralButton("削除") { _, _ ->
                AlertDialog.Builder(activity)
                    .setMessage("「${item.title}」を削除しますか？")
                    .setPositiveButton("削除") { _, _ ->
                        TodoRepository.delete(activity, item.id)
                        changed(activity)
                        onChanged()
                    }
                    .setNegativeButton("キャンセル", null)
                    .show()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }
}
