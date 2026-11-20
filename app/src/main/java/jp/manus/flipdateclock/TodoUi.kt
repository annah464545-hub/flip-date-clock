package jp.manus.flipdateclock

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.graphics.Paint
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * ToDoの追加フォームの入力途中の内容（画面を作り直しても失わないように持っておく）。
 * 期限の種類(kind)に応じて、使う日付が変わる：指定日は start、〜まではend、期間は start と end。
 */
class TodoDraft(
    var title: String = "",
    var kind: TodoItem.Kind = TodoItem.Kind.NONE,
    var start: LocalDate = LocalDate.now(),
    var end: LocalDate = LocalDate.now()
) {
    /** 保存する (開始日, 終了日) の組。 */
    fun schedule(): Pair<LocalDate?, LocalDate?> = when (kind) {
        TodoItem.Kind.NONE -> null to null
        TodoItem.Kind.ON_DAY -> start to start
        TodoItem.Kind.UNTIL -> null to end
        TodoItem.Kind.RANGE -> TodoRepository.normalize(start, end)
    }

    fun resetSchedule() {
        kind = TodoItem.Kind.NONE
        start = LocalDate.now()
        end = LocalDate.now()
    }

    companion object {
        fun fromItem(item: TodoItem): TodoDraft {
            val today = LocalDate.now()
            return TodoDraft(
                title = item.title,
                kind = item.kind,
                start = item.start ?: item.end ?: today,
                end = item.end ?: today
            )
        }
    }
}

/** 「ToDo」タブ(TodoPanel)と「本日の確認」タブ(TodayPanel)で共通に使う、ToDoの行・追加フォーム・編集ダイアログ。 */
object TodoUi {
    private val WEEKDAYS = arrayOf("日", "月", "火", "水", "木", "金", "土")

    /** 「11/25（水）」。今年以外は年も付ける。 */
    fun dateLabel(date: LocalDate): String {
        val prefix = if (date.year == LocalDate.now().year) "" else "${date.year}/"
        return "$prefix${date.monthValue}/${date.dayOfMonth}（${WEEKDAYS[date.dayOfWeek.value % 7]}）"
    }

    private fun dp(activity: Activity, value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private fun changed(activity: Activity) {
        CalendarWidget.refreshAll(activity)
    }

    /** 残り日数の起点の呼び名。今日を起点にしているときは「今日」、見ている別の日が起点のときは「この日」。 */
    private fun baseName(base: LocalDate): String = if (base == LocalDate.now()) "今日" else "この日"

    /** 終了日までの残りを、起点を文字で明示して表す：「今日から あと3日」「この日まで」「今日より3日超過」。 */
    private fun remaining(end: LocalDate, base: LocalDate): String {
        val who = baseName(base)
        val d = ChronoUnit.DAYS.between(base, end)
        return when {
            d == 0L -> "${who}まで"
            d > 0 -> "${who}から あと${d}日"
            else -> "${who}より${-d}日超過"
        }
    }

    /**
     * 期限の表示。上段が日付、下段が残り日数。期限なしは null（何も表示しない）。
     * 残り日数は [base]（画面で見ている日。「ToDo」タブでは今日）を起点に数え、起点も文字で書く。
     * 明日の画面で「あと1日」と出て、今日から1日後と取り違えることがないようにするため。
     */
    fun scheduleText(item: TodoItem, base: LocalDate): Pair<String, String>? {
        val end = item.end ?: return null
        val who = baseName(base)
        return when (item.kind) {
            TodoItem.Kind.NONE -> null
            TodoItem.Kind.ON_DAY -> {
                val d = ChronoUnit.DAYS.between(base, end)
                dateLabel(end) to when {
                    d == 0L -> "${who}が当日"
                    d > 0 -> "${who}から あと${d}日"
                    else -> "${who}より${-d}日超過"
                }
            }
            TodoItem.Kind.UNTIL -> "${dateLabel(end)}まで" to remaining(end, base)
            TodoItem.Kind.RANGE -> {
                val start = item.start ?: end
                val tail = if (base.isBefore(start)) "${who}から 開始まであと${ChronoUnit.DAYS.between(base, start)}日" else remaining(end, base)
                "${dateLabel(start)}〜${dateLabel(end)}" to tail
            }
        }
    }

    /** 画面のテーマ（ライト・ダーク）に合わせた色を取り出す。 */
    private fun themeColor(activity: Activity, attr: Int, fallback: Int): Int {
        val value = TypedValue()
        if (!activity.theme.resolveAttribute(attr, value, true)) return fallback
        return try { if (value.resourceId != 0) activity.getColor(value.resourceId) else value.data } catch (_: Exception) { fallback }
    }

    /**
     * ToDoの1行。チェックで完了を切り替え、本文をタップで編集する。
     * [baseDate] は、残り日数の起点にする日（画面で見ている日）。指定しなければ今日。
     */
    fun row(
        activity: Activity, item: TodoItem, showSchedule: Boolean,
        baseDate: LocalDate = LocalDate.now(), onChanged: () -> Unit
    ): View {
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
        body.addView(TextView(activity).apply {
            text = item.title
            textSize = 16f
            if (item.done) {
                paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                setTextColor(0xFF999999.toInt())
            }
        })
        val schedule = if (showSchedule) scheduleText(item, baseDate) else null
        if (schedule != null) {
            val secondary = themeColor(activity, android.R.attr.textColorSecondary, 0xFF888888.toInt())
            body.addView(TextView(activity).apply {
                textSize = 13f
                text = schedule.first
                setTextColor(secondary)
            })
            body.addView(TextView(activity).apply {
                textSize = 12f
                text = schedule.second
                val start = item.effectiveStart
                setTextColor(
                    when {
                        item.isOverdue(baseDate) -> activity.getColor(R.color.widget_sun)
                        start != null && start.isAfter(baseDate) -> 0xFF999999.toInt() // まだ始まっていない
                        else -> secondary
                    }
                )
            })
        }
        row.addView(body, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun pickDate(activity: Activity, initial: LocalDate, onPicked: (LocalDate) -> Unit) {
        DatePickerDialog(activity, { _, y, m, d -> onPicked(LocalDate.of(y, m + 1, d)) },
            initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
    }

    /**
     * 期限の入力欄。「期限なし／指定日／〜まで／期間」の4つから選び、選んだ種類に合わせて日付の欄が変わる。
     * 入力した内容は [draft] に書き込まれる。
     */
    fun scheduleEditor(activity: Activity, draft: TodoDraft): View {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val kinds = listOf(
            TodoItem.Kind.NONE to "期限なし",
            TodoItem.Kind.ON_DAY to "指定日",
            TodoItem.Kind.UNTIL to "〜まで",
            TodoItem.Kind.RANGE to "期間"
        )
        val ids = kinds.map { View.generateViewId() }
        val group = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        kinds.forEachIndexed { i, (_, name) ->
            group.addView(
                RadioButton(activity).apply { id = ids[i]; text = name; textSize = 13f },
                RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        group.check(ids[kinds.indexOfFirst { it.first == draft.kind }.coerceAtLeast(0)])
        box.addView(group)

        val detail = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        box.addView(detail)

        fun caption(text: String) = TextView(activity).apply {
            this.text = text
            textSize = 12f
            setTextColor(0xFF888888.toInt())
            setPadding(0, dp(activity, 4), 0, 0)
        }

        lateinit var refresh: () -> Unit
        fun dateButton(date: LocalDate, prefix: String, onPicked: (LocalDate) -> Unit) = Button(activity).apply {
            text = "$prefix${dateLabel(date)}"
            setOnClickListener { pickDate(activity, date) { onPicked(it); refresh() } }
        }
        refresh = {
            detail.removeAllViews()
            when (draft.kind) {
                TodoItem.Kind.NONE -> detail.addView(caption("いつまでに、という期限は設けません。"))
                TodoItem.Kind.ON_DAY -> {
                    detail.addView(dateButton(draft.start, "実施する日　") { draft.start = it })
                    detail.addView(caption("その日だけのToDoです。"))
                }
                TodoItem.Kind.UNTIL -> {
                    detail.addView(dateButton(draft.end, "締め切り　") { draft.end = it })
                    detail.addView(caption("入力した日から始められて、この日までに終えるToDoです。"))
                }
                TodoItem.Kind.RANGE -> {
                    val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    row.addView(
                        dateButton(draft.start, "") { draft.start = it; if (draft.end.isBefore(it)) draft.end = it },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(TextView(activity).apply { text = "〜"; textSize = 16f; gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(dp(activity, 28), LinearLayout.LayoutParams.WRAP_CONTENT))
                    row.addView(
                        dateButton(draft.end, "") { draft.end = it; if (draft.start.isAfter(it)) draft.start = it },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    detail.addView(row)
                    detail.addView(caption("開始日から終了日までに行うToDoです。"))
                }
            }
        }
        refresh()
        group.setOnCheckedChangeListener { _, checkedId ->
            val index = ids.indexOf(checkedId)
            if (index >= 0) { draft.kind = kinds[index].first; refresh() }
        }
        return box
    }

    /** ToDoの追加フォーム（内容・期限・追加ボタン）。追加できたら [onAdded] を呼ぶ。 */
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
        box.addView(scheduleEditor(activity, draft))

        box.addView(Button(activity).apply {
            text = "ToDoを追加"
            setOnClickListener {
                val (start, end) = draft.schedule()
                if (TodoRepository.add(activity, draft.title, start, end)) {
                    draft.title = ""
                    draft.resetSchedule()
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
        val draft = TodoDraft.fromItem(item)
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
        box.addView(scheduleEditor(activity, draft))

        AlertDialog.Builder(activity)
            .setTitle("ToDoを編集")
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                val title = edit.text.toString().trim().take(TodoRepository.MAX_TITLE)
                if (title.isEmpty()) {
                    Toast.makeText(activity, "ToDoの内容を入力してください", Toast.LENGTH_SHORT).show()
                } else {
                    val (start, end) = draft.schedule()
                    TodoRepository.update(activity, item.copy(title = title, start = start, end = end))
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
