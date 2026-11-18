package jp.manus.flipdateclock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** ToDo 1件。期限(due)は日付だけで、なくてもよい。 */
data class TodoItem(
    val id: String,
    val title: String,
    val due: LocalDate?,
    val done: Boolean,
    val createdAt: Long
)

/**
 * ToDoの保存先。このアプリだけの独自仕様で、Googleとは同期しない。
 * 機種変更のときは、設定画面の「バックアップ」で書き出し・読み込みをする。
 */
object TodoRepository {
    private const val PREF = "todo"
    private const val KEY = "items"
    const val MAX_ITEMS = 5000
    const val MAX_TITLE = 500

    @Synchronized
    fun all(context: Context): List<TodoItem> =
        parseArray(context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null))

    /** 表示順：未完了は期限の近い順（期限なしは最後）、完了済みは新しい順。 */
    fun sorted(items: List<TodoItem>): List<TodoItem> {
        val open = items.filter { !it.done }
            .sortedWith(compareBy<TodoItem> { it.due == null }.thenBy { it.due }.thenBy { it.createdAt })
        val done = items.filter { it.done }.sortedByDescending { it.createdAt }
        return open + done
    }

    @Synchronized
    fun replaceAll(context: Context, items: List<TodoItem>) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, toJsonArray(items.take(MAX_ITEMS)).toString()).apply()
    }

    @Synchronized
    fun add(context: Context, title: String, due: LocalDate?): Boolean {
        val clean = title.trim().take(MAX_TITLE)
        val items = all(context)
        if (clean.isEmpty() || items.size >= MAX_ITEMS) return false
        replaceAll(
            context,
            items + TodoItem(UUID.randomUUID().toString(), clean, due, false, System.currentTimeMillis())
        )
        return true
    }

    @Synchronized
    fun update(context: Context, updated: TodoItem) {
        replaceAll(context, all(context).map { if (it.id == updated.id) updated else it })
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

    /** その日が期限のToDo（完了済みも含む）。 */
    fun dueOn(context: Context, date: LocalDate): List<TodoItem> =
        sorted(all(context).filter { it.due == date })

    /** [from] 〜 [toExclusive] の手前までに期限がある、未完了のToDoを日付ごとにまとめる。 */
    fun openByDay(context: Context, from: LocalDate, toExclusive: LocalDate): Map<LocalDate, List<TodoItem>> =
        all(context)
            .filter { !it.done && it.due != null && !it.due.isBefore(from) && it.due.isBefore(toExclusive) }
            .sortedBy { it.createdAt }
            .groupBy { it.due!! }

    fun toJsonArray(items: List<TodoItem>): JSONArray {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("due", it.due?.toString() ?: JSONObject.NULL)
                    .put("done", it.done)
                    .put("created", it.createdAt)
            )
        }
        return array
    }

    private fun parseArray(text: String?): List<TodoItem> =
        try { parseArray(JSONArray(text ?: "[]")) } catch (_: Exception) { emptyList() }

    /** JSONから読み込む。壊れた項目は飛ばし、足りない値は補う（バックアップの読み込みにも使う）。 */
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
            val due = if (o.isNull("due")) null else try { LocalDate.parse(o.optString("due")) } catch (_: Exception) { null }
            result.add(TodoItem(id, title, due, o.optBoolean("done", false), o.optLong("created", System.currentTimeMillis())))
        }
        return result
    }
}
