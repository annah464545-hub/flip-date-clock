package jp.manus.flipdateclock

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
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
 * ToDoの保存先。設定（SharedPreferences "clock" の task_mode）で2方式を選べる。
 *   0 = アプリ内で独自管理（従来）。このアプリだけの保存で、Googleとは同期しない。
 *       機種変更のときは、設定画面の「バックアップ」で書き出し・読み込みをする。
 *   1 = タスク用カレンダーで管理。選択したカレンダー（task_calendar_id）の終日予定として読み書きする。
 *       端末の同期でGoogleカレンダーと連動し、MuseがGoogleカレンダー経由で確認・追加した
 *       「☐ タイトル」形式の予定もタスクとして取り込む。
 * カレンダー権限がない・カレンダー未選択のときは、独自管理にフォールバックする。
 */
object TodoRepository {
    private const val PREF = "todo"
    private const val KEY = "items"
    private const val SETTINGS_PREF = "clock"
    private const val META_PREFIX = "flip-todo:"
    const val MAX_ITEMS = 5000
    const val MAX_TITLE = 500

    /** 開始・終了の組み合わせを、決まった形に整える（開始だけ → 指定日、開始が終了より後 → 入れ替え）。 */
    fun normalize(start: LocalDate?, end: LocalDate?): Pair<LocalDate?, LocalDate?> {
        if (start != null && end == null) return start to start
        if (start != null && end != null && start.isAfter(end)) return end to start
        return start to end
    }

    /** カレンダー方式で使うカレンダーID。独自管理・権限なし・未選択なら null（＝独自管理）。 */
    private fun calendarIdOrNull(context: Context): Long? {
        val prefs = context.getSharedPreferences(SETTINGS_PREF, Context.MODE_PRIVATE)
        if (prefs.getInt("task_mode", 0) != 1) return null
        // Muse連動時は「タスク」カレンダーを優先する（旧版でメインが保存されている場合の救済）
        if (prefs.getBoolean("muse_link", false)) {
            CalendarRepository.writableCalendars(context).firstOrNull { it.name == "タスク" }
                ?.let { task ->
                    // 設定で選び直さなくても、同期・表示をオンにしてMuse側のタスクが端末に届くようにする。
                    // あわせて保存先も「タスク」にそろえ、設定画面の表示と実際の読み書き先を一致させる。
                    CalendarRepository.ensureCalendarShown(context, task.id)
                    if (prefs.getLong("task_calendar_id", -1L) != task.id) {
                        prefs.edit().putLong("task_calendar_id", task.id).apply()
                    }
                    return task.id
                }
        }
        val id = prefs.getLong("task_calendar_id", -1L)
        if (id < 0) return null
        if (!CalendarRepository.hasReadPermission(context) || !CalendarRepository.hasWritePermission(context)) return null
        return id
    }

    private fun localAll(context: Context): List<TodoItem> =
        parseArray(context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null))

    @Synchronized
    fun all(context: Context): List<TodoItem> {
        val calendarId = calendarIdOrNull(context) ?: return localAll(context)
        return calendarAll(context, calendarId)
    }

    /**
     * タスク用カレンダーの予定をタスクとして読み込む。
     * 説明欄が flip-todo: で始まる予定（このアプリが書いたもの）と、
     * タイトルが ☐ / ☑ で始まる予定（MuseなどがGoogleカレンダーから追加したもの）だけを取り込む。
     */
    private fun calendarAll(context: Context, calendarId: Long): List<TodoItem> {
        val result = ArrayList<TodoItem>()
        try {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(
                    CalendarContract.Events._ID,
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.DESCRIPTION,
                    CalendarContract.Events.DTSTART,
                    CalendarContract.Events.ALL_DAY
                ),
                "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0" +
                    " AND ${CalendarContract.Events.RRULE} IS NULL",
                arrayOf(calendarId.toString()),
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { c ->
                while (c.moveToNext() && result.size < MAX_ITEMS) {
                    val eventId = c.getLong(0)
                    val rawTitle = c.getString(1).orEmpty().trim()
                    val description = c.getString(2).orEmpty().trim()
                    val dtStart = c.getLong(3)
                    val allDay = c.getInt(4) == 1
                    val titleDone = rawTitle.startsWith("☑")
                    val title = rawTitle.removePrefix("☐").removePrefix("☑").trim().take(MAX_TITLE)
                    if (title.isEmpty()) continue
                    if (description.startsWith(META_PREFIX)) {
                        val meta = try {
                            JSONObject(description.removePrefix(META_PREFIX))
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        val (start, end) = normalize(date(meta, "start"), date(meta, "end"))
                        result.add(
                            TodoItem(
                                eventId.toString(), title, start, end,
                                meta.optBoolean("done", titleDone),
                                meta.optLong("created", dtStart)
                            )
                        )
                    } else if (rawTitle.startsWith("☐") || titleDone) {
                        // 説明欄のない「☐ タイトル」形式は、予定日を指定日として取り込む
                        val day = if (allDay) {
                            Instant.ofEpochMilli(dtStart).atZone(ZoneOffset.UTC).toLocalDate()
                        } else {
                            Instant.ofEpochMilli(dtStart).atZone(ZoneId.systemDefault()).toLocalDate()
                        }
                        result.add(TodoItem(eventId.toString(), title, day, day, titleDone, dtStart))
                    }
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    /** タスクを終日予定として書き込むための値。説明欄にメタデータJSONを入れる。 */
    private fun eventValues(calendarId: Long?, item: TodoItem): ContentValues {
        val dtStartDate = item.start ?: item.end ?: LocalDate.now()
        val dtEndDate = (item.end ?: dtStartDate).plusDays(1)
        val meta = JSONObject()
            .put("start", item.start?.toString() ?: JSONObject.NULL)
            .put("end", item.end?.toString() ?: JSONObject.NULL)
            .put("done", item.done)
            .put("created", item.createdAt)
        return ContentValues().apply {
            if (calendarId != null) put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, (if (item.done) "☑ " else "☐ ") + item.title)
            put(CalendarContract.Events.DESCRIPTION, META_PREFIX + meta.toString())
            put(CalendarContract.Events.DTSTART, dtStartDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            put(CalendarContract.Events.DTEND, dtEndDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            put(CalendarContract.Events.ALL_DAY, 1)
            put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        }
    }

    private fun insertEvent(context: Context, calendarId: Long, item: TodoItem): Boolean = try {
        context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues(calendarId, item)) != null
    } catch (_: Exception) {
        false
    }

    private fun updateEvent(context: Context, item: TodoItem): Boolean {
        val eventId = item.id.toLongOrNull() ?: return false
        return try {
            context.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                eventValues(null, item), null, null
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    private fun deleteEvent(context: Context, id: String): Boolean {
        val eventId = id.toLongOrNull() ?: return false
        return try {
            context.contentResolver.delete(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    /** 表示順：未完了は終了日の近い順（期限なしは最後）、完了済みは新しい順。 */
    fun sorted(items: List<TodoItem>): List<TodoItem> {
        val open = items.filter { !it.done }
            .sortedWith(compareBy<TodoItem> { it.end == null }.thenBy { it.end }.thenBy { it.createdAt })
        val done = items.filter { it.done }.sortedByDescending { it.createdAt }
        return open + done
    }

    private fun localReplaceAll(context: Context, items: List<TodoItem>) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, toJsonArray(items.take(MAX_ITEMS)).toString()).apply()
    }

    /** 全件置き換え（バックアップの読み込み用）。カレンダー方式では予定を入れ替える。 */
    @Synchronized
    fun replaceAll(context: Context, items: List<TodoItem>) {
        val calendarId = calendarIdOrNull(context)
        if (calendarId == null) {
            localReplaceAll(context, items)
            return
        }
        calendarAll(context, calendarId).forEach { deleteEvent(context, it.id) }
        items.take(MAX_ITEMS).forEach { insertEvent(context, calendarId, it) }
    }

    @Synchronized
    fun add(context: Context, title: String, start: LocalDate?, end: LocalDate?): Boolean {
        val clean = title.trim().take(MAX_TITLE)
        val items = all(context)
        if (clean.isEmpty() || items.size >= MAX_ITEMS) return false
        val (s, e) = normalize(start, end)
        val item = TodoItem(UUID.randomUUID().toString(), clean, s, e, false, System.currentTimeMillis())
        val calendarId = calendarIdOrNull(context)
        if (calendarId != null) return insertEvent(context, calendarId, item)
        localReplaceAll(context, items + item)
        return true
    }

    @Synchronized
    fun update(context: Context, updated: TodoItem) {
        val (s, e) = normalize(updated.start, updated.end)
        val fixed = updated.copy(start = s, end = e, title = updated.title.trim().take(MAX_TITLE))
        if (calendarIdOrNull(context) != null) {
            updateEvent(context, fixed)
            return
        }
        localReplaceAll(context, localAll(context).map { if (it.id == fixed.id) fixed else it })
    }

    @Synchronized
    fun setDone(context: Context, id: String, done: Boolean) {
        if (calendarIdOrNull(context) != null) {
            all(context).firstOrNull { it.id == id }?.let { updateEvent(context, it.copy(done = done)) }
            return
        }
        localReplaceAll(context, localAll(context).map { if (it.id == id) it.copy(done = done) else it })
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        if (calendarIdOrNull(context) != null) {
            deleteEvent(context, id)
            return
        }
        localReplaceAll(context, localAll(context).filter { it.id != id })
    }

    /** 完了済みをすべて消し、消した件数を返す。 */
    @Synchronized
    fun clearDone(context: Context): Int {
        val items = all(context)
        if (calendarIdOrNull(context) != null) {
            return items.filter { it.done }.count { deleteEvent(context, it.id) }
        }
        val remaining = items.filter { !it.done }
        localReplaceAll(context, remaining)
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
