package jp.manus.flipdateclock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * ToDo 1件。期限の持ち方は、開始日(start)と終了日(end)の組み合わせで4種類。
 *   ① 期限なし　　　　　　：start も end もなし
 *   ② 指定日のみ　　　　　：start と end が同じ日
 *   ③ 〜◯日まで　　　　　：end だけ決まっている（入力した日から始められる）
 *   ④ ◯日〜◯日　　　　　：start と end の両方が決まっている
 */
data class TodoItem(
    val id: String,
    val title: String,
    val start: LocalDate?,
    val end: LocalDate?,
    val done: Boolean,
    val createdAt: Long
) {
    enum class Kind { NONE, ON_DAY, UNTIL, RANGE }

    val kind: Kind
        get() = when {
            end == null -> Kind.NONE
            start == null -> Kind.UNTIL
            start == end -> Kind.ON_DAY
            else -> Kind.RANGE
        }

    /** 入力した日（③で、始められる日の目安にする）。 */
    private val createdDate: LocalDate
        get() = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).toLocalDate()

    /** 実際に取りかかれる最初の日。③は入力した日から。期限なしは null。 */
    val effectiveStart: LocalDate?
        get() {
            val e = end ?: return null
            return start ?: (if (createdDate.isAfter(e)) e else createdDate)
        }

    /** [date] がこのToDoの取り組める期間に入っているか。 */
    fun activeOn(date: LocalDate): Boolean {
        val s = effectiveStart ?: return false
        val e = end ?: return false
        return !date.isBefore(s) && !date.isAfter(e)
    }

    /** 未完了のまま、終了日を過ぎているか。 */
    fun isOverdue(today: LocalDate): Boolean = !done && end != null && end.isBefore(today)
}

/**
 * ToDoの保存先。このアプリだけの独自仕様で、Googleとは同期しない。
 * 機種変更のときは、設定画面の「バックアップ」で書き出し・読み込みをする。
 */
object TodoRepository {
    private const val PREF = "todo"
    private const val KEY = "items"
    const val MAX_ITEMS = 5000
    const val MAX_TITLE = 500

    /** 開始・終了の組み合わせを、決まった形に整える（開始だけ → 指定日、開始が終了より後 → 入れ替え）。 */
    fun normalize(start: LocalDate?, end: LocalDate?): Pair<LocalDate?, LocalDate?> {
        if (start != null && end == null) return start to start
        if (start != null && end != null && start.isAfter(end)) return end to start
        return start to end
    }

    @Synchronized
    fun all(context: Context): List<TodoItem> =
        parseArray(context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null))

    /** 表示順：未完了は終了日の近い順（期限なしは最後）、完了済みは新しい順。 */
    fun sorted(items: List<TodoItem>): List<TodoItem> {
        val open = items.filter { !it.done }
            .sortedWith(compareBy<TodoItem> { it.end == null }.thenBy { it.end }.thenBy { it.createdAt })
        val done = items.filter { it.done }.sortedByDescending { it.createdAt }
        return open + done
    }

    @Synchronized
    fun replaceAll(context: Context, items: List<TodoItem>) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, toJsonArray(items.take(MAX_ITEMS)).toString()).apply()
    }

    @Synchronized
    fun add(context: Context, title: String, start: LocalDate?, end: LocalDate?): Boolean {
        val clean = title.trim().take(MAX_TITLE)
        val items = all(context)
        if (clean.isEmpty() || items.size >= MAX_ITEMS) return false
        val (s, e) = normalize(start, end)
        replaceAll(
            context,
            items + TodoItem(UUID.randomUUID().toString(), clean, s, e, false, System.currentTimeMillis())
        )
        return true
    }

    @Synchronized
    fun update(context: Context, updated: TodoItem) {
        val (s, e) = normalize(updated.start, updated.end)
        val fixed = updated.copy(start = s, end = e)
        replaceAll(context, all(context).map { if (it.id == fixed.id) fixed else it })
    }

    @Synchronized
    fun setDone(context: Context, id: String, done: Boolean) {
        replaceAll(context, all(context).map { if (it.id == id) it.copy(done = done) else it })
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        replaceAll(context, all(context).filter { it.id != id })
    }

    /** 完了済みをすべて消し、消した件数を返す。 */
    @Synchronized
    fun clearDone(context: Context): Int {
        val items = all(context)
        val remaining = items.filter { !it.done }
        replaceAll(context, remaining)
        return items.size - remaining.size
    }

    /**
     * カレンダーウィジェットのマスに出す札の文字を、日付ごとにまとめて返す（未完了のみ）。
     * 札が増えすぎないよう、期間のあるものは節目の日だけに出す。
     *   ☐ 指定日　　　〆 終了日（〜まで・期間の最終日）　　▶ 期間の開始日
     */
    fun markersByDay(context: Context, from: LocalDate, toExclusive: LocalDate): Map<LocalDate, List<String>> {
        val result = HashMap<LocalDate, MutableList<String>>()
        fun put(day: LocalDate?, text: String) {
            if (day != null && !day.isBefore(from) && day.isBefore(toExclusive)) result.getOrPut(day) { ArrayList() }.add(text)
        }
        all(context).filter { !it.done }.sortedBy { it.createdAt }.forEach {
            when (it.kind) {
                TodoItem.Kind.NONE -> {}
                TodoItem.Kind.ON_DAY -> put(it.end, "☐ ${it.title}")
                TodoItem.Kind.UNTIL -> put(it.end, "〆 ${it.title}")
                TodoItem.Kind.RANGE -> { put(it.start, "▶ ${it.title}"); put(it.end, "〆 ${it.title}") }
            }
        }
        return result
    }

    fun toJsonArray(items: List<TodoItem>): JSONArray {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("start", it.start?.toString() ?: JSONObject.NULL)
                    .put("end", it.end?.toString() ?: JSONObject.NULL)
                    .put("done", it.done)
                    .put("created", it.createdAt)
            )
        }
        return array
    }

    private fun parseArray(text: String?): List<TodoItem> =
        try { parseArray(JSONArray(text ?: "[]")) } catch (_: Exception) { emptyList() }

    private fun date(o: JSONObject, key: String): LocalDate? =
        if (o.isNull(key)) null else try { LocalDate.parse(o.optString(key)) } catch (_: Exception) { null }

    /**
     * JSONから読み込む。壊れた項目は飛ばし、足りない値は補う（バックアップの読み込みにも使う）。
     * 旧版の保存形式（期限 "due" だけ）は、「〜◯日まで」として読み替える。
     */
    fun parseArray(array: JSONArray): List<TodoItem> {
        val seen = HashSet<String>()
        val result = ArrayList<TodoItem>()
        for (i in 0 until minOf(array.length(), MAX_ITEMS)) {
            val o = array.optJSONObject(i) ?: continue
            val title = o.optString("title", "").trim().take(MAX_TITLE)
            if (title.isEmpty()) continue
            var id = o.optString("id", "")
            if (id.isBlank() || !seen.add(id)) {
                id = UUID.randomUUID().toString()
                seen.add(id)
            }
            val (start, end) = normalize(date(o, "start"), date(o, "end") ?: date(o, "due"))
            result.add(TodoItem(id, title, start, end, o.optBoolean("done", false), o.optLong("created", System.currentTimeMillis())))
        }
        return result
    }
}
