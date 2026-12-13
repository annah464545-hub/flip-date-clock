package jp.manus.flipdateclock

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** カレンダーの1件の予定（繰り返し予定は1回ごとに1件）。 */
data class CalEvent(
    val id: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val color: Int,
    val calendarName: String
)

/** 予定に付けられる色の1つ。key があるときはカレンダー側が用意した色（Googleカレンダーに同期される）。 */
data class EventColor(val key: String?, val color: Int)

/** 予定が入っているカレンダーの情報（色の候補を調べたり、書き込めるかを確かめたりするため）。 */
data class EventInfo(val calendarId: Long, val accountName: String, val accountType: String, val writable: Boolean)

/** 予定の詳細情報（場所・説明・繰り返し・参加者・通知など）。入っていない項目は空。 */
data class EventDetail(
    val location: String,
    val description: String,
    val repeatRule: String,
    val attendees: List<String>,
    val reminders: List<String>
)

/** 予定の追加結果。色だけ付けられなかった場合は OK_WITHOUT_COLOR。 */
enum class InsertResult { FAILED, OK, OK_WITHOUT_COLOR }

/** 予定を書き込めるカレンダー（Googleアカウントのカレンダーなど）。 */
data class WritableCalendar(
    val id: Long,
    val name: String,
    val account: String,
    val accountType: String,
    val isGoogle: Boolean,
    val isPrimary: Boolean
) {
    val label: String get() = if (account.isNotBlank() && account != name) "$name（$account）" else name
}

/**
 * 端末の「カレンダー・プロバイダ」を読み書きする。
 * 端末にGoogleアカウントが登録され、カレンダーの同期がオンなら、Googleカレンダーの予定がここに入ってくる。
 * ここで追加した予定も、端末の同期によってGoogleカレンダーへ送られる。
 * そのため、ログインやAPIキーは不要で、必要なのは「カレンダー」の権限だけ。
 */
object CalendarRepository {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun hasReadPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * 「日本の祝日」など、祝日のカレンダーの表示名。
     * 祝日は、アプリ自身の祝日データ（確定したものだけ）で表示するので、これらのカレンダーの予定は、一覧に出さない。
     */
    private fun holidayCalendarNames(context: Context): Set<String> {
        val names = HashSet<String>()
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.OWNER_ACCOUNT),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0).orEmpty()
                    val owner = c.getString(1).orEmpty()
                    if (owner.contains("holiday@group.v.calendar.google.com", ignoreCase = true) ||
                        name.contains("祝日") || name.contains("holiday", ignoreCase = true)
                    ) names.add(name)
                }
            }
        } catch (_: Exception) {
            // 調べられなければ、何も除外しない
        }
        return names
    }

    /** [from] 〜 [toExclusive] の手前までの予定を、日付ごとにまとめて返す。権限がない・失敗したときは空。 */
    fun eventsByDay(context: Context, from: LocalDate, toExclusive: LocalDate): Map<LocalDate, List<CalEvent>> {
        if (!hasReadPermission(context)) return emptyMap()
        val zone = ZoneId.systemDefault()
        // 終日の予定は UTC の0時で保存されているため、前後に1日ずつ広めに取ってから日付で絞り込む
        val startMs = from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = toExclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, startMs)
            ContentUris.appendId(it, endMs)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_COLOR,
            CalendarContract.Instances.CALENDAR_COLOR,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME
        )
        val result = HashMap<LocalDate, MutableList<CalEvent>>()
        val hiddenCalendars = holidayCalendarNames(context)
        try {
            context.contentResolver.query(
                uri, projection, null, null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val begin = c.getLong(2)
                    val end = c.getLong(3)
                    val allDay = c.getInt(4) == 1
                    val eventColor = if (c.isNull(5)) 0 else c.getInt(5)
                    val color = (if (eventColor != 0) eventColor else c.getInt(6)) or 0xFF000000.toInt()
                    val event = CalEvent(
                        id = c.getLong(0),
                        title = c.getString(1)?.takeIf { it.isNotBlank() } ?: "（タイトルなし）",
                        begin = begin, end = end, allDay = allDay, color = color,
                        calendarName = c.getString(7).orEmpty()
                    )
                    if (event.calendarName in hiddenCalendars) continue // 祝日カレンダーの予定は出さない
                    if (event.title.startsWith("☐") || event.title.startsWith("☑")) continue // タスクはToDo側で出す
                    val firstDay: LocalDate
                    val lastDay: LocalDate // この日を含む
                    if (allDay) {
                        firstDay = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                        val endExclusive = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate()
                        lastDay = if (endExclusive.isAfter(firstDay)) endExclusive.minusDays(1) else firstDay
                    } else {
                        firstDay = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
                        // ちょうど0時に終わる予定は、その日には含めない
                        val lastInstant = if (end > begin) end - 1 else begin
                        lastDay = Instant.ofEpochMilli(lastInstant).atZone(zone).toLocalDate()
                    }
                    var day = if (firstDay.isBefore(from)) from else firstDay
                    while (!day.isAfter(lastDay) && day.isBefore(toExclusive)) {
                        result.getOrPut(day) { ArrayList() }.add(event)
                        day = day.plusDays(1)
                    }
                }
            }
        } catch (_: Exception) {
            return emptyMap()
        }
        // 各日の並び：終日の予定を先に、そのあとは開始時刻順
        result.values.forEach { list -> list.sortWith(compareBy<CalEvent> { !it.allDay }.thenBy { it.begin }) }
        return result
    }

    fun eventsOn(context: Context, date: LocalDate): List<CalEvent> =
        eventsByDay(context, date, date.plusDays(1))[date].orEmpty()

    /** 予定を書き込めるカレンダーの一覧。Googleアカウントのものを先頭に並べる。 */
    fun writableCalendars(context: Context): List<WritableCalendar> {
        if (!hasReadPermission(context)) return emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE
        )
        val list = ArrayList<WritableCalendar>()
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI, projection,
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}",
                null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1).orEmpty()
                    val account = c.getString(2).orEmpty()
                    list.add(
                        WritableCalendar(
                            id = c.getLong(0),
                            name = name,
                            account = account,
                            accountType = c.getString(3).orEmpty(),
                            isGoogle = c.getString(3) == "com.google",
                            // Googleのメインカレンダーは、表示名がアカウント名（メールアドレス）と同じ
                            isPrimary = name == account
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return list.sortedWith(compareBy<WritableCalendar> { !it.isGoogle }.thenBy { !it.isPrimary }.thenBy { it.name })
    }

    /**
     * 選んだカレンダーを端末で「同期する・表示する」状態にする。
     * 新しく作ったカレンダーは端末側で同期・表示がオフのことがあり、そのままだと
     * 予定が端末に届かなかったり、Instances（予定一覧）に現れなかったりする。
     */
    fun ensureCalendarShown(context: Context, calendarId: Long) {
        if (!hasWritePermission(context)) return
        try {
            val values = ContentValues().apply {
                put(CalendarContract.Calendars.VISIBLE, 1)
                put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            }
            context.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, calendarId),
                values, null, null
            )
        } catch (_: Exception) {
            // 変更できなくても、読み取り自体は従来どおり試みる
        }
    }

    /** 色を、書き込む値(ContentValues)に入れる。key があればそれを使い、なければ色そのものを入れる。 */
    private fun putColor(values: ContentValues, choice: EventColor) {
        if (choice.key != null) {
            values.put(CalendarContract.Events.EVENT_COLOR_KEY, choice.key)
        } else {
            values.putNull(CalendarContract.Events.EVENT_COLOR_KEY)
            values.put(CalendarContract.Events.EVENT_COLOR, choice.color)
        }
    }

    /** Googleカレンダーの色が使えない（ローカルのカレンダーなど）ときの、アプリ側で用意した色。 */
    private val FALLBACK_COLORS = listOf(
        0xFFD50000, 0xFFE67C73, 0xFFF4511E, 0xFFF6BF26, 0xFF33B679, 0xFF0B8043,
        0xFF039BE5, 0xFF3F51B5, 0xFF7986CB, 0xFF8E24AA, 0xFF616161, 0xFFA79B8E
    ).map { EventColor(null, it.toInt()) }

    /**
     * そのアカウントのカレンダーで選べる、予定の色の一覧。
     * Googleアカウントなら、Googleカレンダーと同じ色（11色）。色の情報がなければ、アプリ側の色を返す。
     */
    fun eventColorsFor(context: Context, accountName: String, accountType: String): List<EventColor> {
        if (!hasReadPermission(context)) return FALLBACK_COLORS
        val list = ArrayList<EventColor>()
        try {
            context.contentResolver.query(
                CalendarContract.Colors.CONTENT_URI,
                arrayOf(CalendarContract.Colors.COLOR_KEY, CalendarContract.Colors.COLOR),
                "${CalendarContract.Colors.ACCOUNT_NAME} = ? AND ${CalendarContract.Colors.ACCOUNT_TYPE} = ? AND " +
                    "${CalendarContract.Colors.COLOR_TYPE} = ${CalendarContract.Colors.TYPE_EVENT}",
                arrayOf(accountName, accountType), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0) ?: continue
                    list.add(EventColor(key, c.getInt(1) or 0xFF000000.toInt()))
                }
            }
        } catch (_: Exception) {
            return FALLBACK_COLORS
        }
        return if (list.isEmpty()) FALLBACK_COLORS else list.sortedBy { it.key?.toIntOrNull() ?: Int.MAX_VALUE }
    }

    private fun attendeeStatus(status: Int): String = when (status) {
        CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED -> "（参加）"
        CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED -> "（不参加）"
        CalendarContract.Attendees.ATTENDEE_STATUS_TENTATIVE -> "（未定）"
        CalendarContract.Attendees.ATTENDEE_STATUS_INVITED -> "（返信待ち）"
        else -> ""
    }

    private fun reminderText(minutes: Int, method: Int): String {
        val timing = when {
            minutes < 0 -> "標準の通知"
            minutes == 0 -> "開始時"
            minutes % 1440 == 0 -> "${minutes / 1440}日前"
            minutes % 60 == 0 -> "${minutes / 60}時間前"
            else -> "${minutes}分前"
        }
        return if (method == CalendarContract.Reminders.METHOD_EMAIL) "$timing（メール）" else timing
    }

    /** 予定の詳細情報。読み取れなかったときは null。 */
    fun eventDetail(context: Context, eventId: Long): EventDetail? {
        if (!hasReadPermission(context)) return null
        try {
            val resolver = context.contentResolver
            var location = ""
            var description = ""
            var repeatRule = ""
            resolver.query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                arrayOf(
                    CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DESCRIPTION,
                    CalendarContract.Events.RRULE
                ), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    location = c.getString(0).orEmpty().trim()
                    description = c.getString(1).orEmpty().trim()
                    repeatRule = c.getString(2).orEmpty().trim()
                }
            }
            val attendees = ArrayList<String>()
            resolver.query(
                CalendarContract.Attendees.CONTENT_URI,
                arrayOf(
                    CalendarContract.Attendees.ATTENDEE_NAME, CalendarContract.Attendees.ATTENDEE_EMAIL,
                    CalendarContract.Attendees.ATTENDEE_STATUS
                ),
                "${CalendarContract.Attendees.EVENT_ID} = ?", arrayOf(eventId.toString()), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0).orEmpty().trim()
                    val email = c.getString(1).orEmpty().trim()
                    val who = if (name.isNotEmpty() && email.isNotEmpty() && name != email) "$name <$email>" else name.ifEmpty { email }
                    if (who.isNotEmpty()) attendees.add(who + attendeeStatus(c.getInt(2)))
                }
            }
            val reminders = ArrayList<String>()
            resolver.query(
                CalendarContract.Reminders.CONTENT_URI,
                arrayOf(CalendarContract.Reminders.MINUTES, CalendarContract.Reminders.METHOD),
                "${CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()), null
            )?.use { c ->
                while (c.moveToNext()) reminders.add(reminderText(c.getInt(0), c.getInt(1)))
            }
            return EventDetail(location, description, repeatRule, attendees, reminders)
        } catch (_: Exception) {
            return null
        }
    }

    /** 予定が入っているカレンダーの情報。調べられなかったときは null。 */
    fun eventInfo(context: Context, eventId: Long): EventInfo? {
        if (!hasReadPermission(context)) return null
        try {
            var calendarId = -1L
            context.contentResolver.query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                arrayOf(CalendarContract.Events.CALENDAR_ID), null, null, null
            )?.use { if (it.moveToFirst()) calendarId = it.getLong(0) }
            if (calendarId < 0) return null
            context.contentResolver.query(
                ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, calendarId),
                arrayOf(
                    CalendarContract.Calendars.ACCOUNT_NAME,
                    CalendarContract.Calendars.ACCOUNT_TYPE,
                    CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
                ), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val writable = c.getInt(2) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR && hasWritePermission(context)
                    return EventInfo(calendarId, c.getString(0).orEmpty(), c.getString(1).orEmpty(), writable)
                }
            }
        } catch (_: Exception) {
            return null
        }
        return null
    }

    /** 予定のタイトルだけを変える（繰り返しの予定は、すべての回に反映される）。成功したら true。 */
    fun updateTitle(context: Context, eventId: Long, title: String): Boolean {
        if (!hasWritePermission(context)) return false
        val values = ContentValues().apply { put(CalendarContract.Events.TITLE, title) }
        return try {
            context.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), values, null, null
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 繰り返しでない予定の、タイトルと日時を変える。成功したら true。
     * 終日の予定は「UTCの0時〜（終了日の翌日の）0時」・タイムゾーン UTC で保存する（Androidの決まり）。
     * [endDate] は、終日の予定では「最後の日（その日を含む）」を表す。
     */
    fun updateEvent(
        context: Context, eventId: Long, title: String, allDay: Boolean,
        startDate: LocalDate, startMinutes: Int, endDate: LocalDate, endMinutes: Int
    ): Boolean {
        if (!hasWritePermission(context)) return false
        val values = ContentValues().apply {
            put(CalendarContract.Events.TITLE, title)
            if (allDay) {
                put(CalendarContract.Events.DTSTART, startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, endDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                val zone = ZoneId.systemDefault()
                put(CalendarContract.Events.DTSTART,
                    startDate.atStartOfDay(zone).plusMinutes(startMinutes.toLong()).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND,
                    endDate.atStartOfDay(zone).plusMinutes(endMinutes.toLong()).toInstant().toEpochMilli())
                put(CalendarContract.Events.ALL_DAY, 0)
                put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            }
        }
        return try {
            context.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), values, null, null
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 予定を削除する（繰り返しの予定は、すべての回が消える）。成功したら true。
     * 同期しているアカウントの予定は、端末の同期でGoogleカレンダー側からも削除される。
     */
    fun deleteEvent(context: Context, eventId: Long): Boolean {
        if (!hasWritePermission(context)) return false
        return try {
            context.contentResolver.delete(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 繰り返しの予定のうち、[beginMillis] から始まる1回分だけを取り消す。
     * Androidの決まりに従い、「その回の元の開始時刻」と「取り消し」の印を持つ例外の予定を追加する。
     */
    fun deleteOccurrence(context: Context, eventId: Long, beginMillis: Long): Boolean {
        if (!hasWritePermission(context)) return false
        val values = ContentValues().apply {
            put(CalendarContract.Events.ORIGINAL_INSTANCE_TIME, beginMillis)
            put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CANCELED)
        }
        return try {
            context.contentResolver.insert(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_EXCEPTION_URI, eventId), values
            ) != null
        } catch (_: Exception) {
            false
        }
    }

    /** 既にある予定の色を変える。[choice] が null なら、カレンダーの標準の色に戻す。 */
    fun setEventColor(context: Context, eventId: Long, choice: EventColor?): Boolean {
        if (!hasWritePermission(context)) return false
        val values = ContentValues()
        if (choice == null) {
            values.putNull(CalendarContract.Events.EVENT_COLOR_KEY)
            values.putNull(CalendarContract.Events.EVENT_COLOR)
        } else {
            putColor(values, choice)
        }
        return try {
            context.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), values, null, null
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 予定を1件追加する。色を指定したのに付けられなかったときは、色なしで追加し直す。
     * 終日の予定は「UTCの0時〜翌0時」・タイムゾーン UTC で保存する（Androidの決まり）。
     */
    fun insertEvent(
        context: Context, calendarId: Long, title: String, date: LocalDate,
        allDay: Boolean, startMinutes: Int, endMinutes: Int, color: EventColor? = null
    ): InsertResult {
        if (!hasWritePermission(context)) return InsertResult.FAILED
        fun build(withColor: Boolean) = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            if (allDay) {
                val start = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, start + DAY_MS)
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                val zone = ZoneId.systemDefault()
                val base = date.atStartOfDay(zone)
                put(CalendarContract.Events.DTSTART, base.plusMinutes(startMinutes.toLong()).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, base.plusMinutes(endMinutes.toLong()).toInstant().toEpochMilli())
                put(CalendarContract.Events.ALL_DAY, 0)
                put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            }
            if (withColor && color != null) putColor(this, color)
        }
        fun insert(withColor: Boolean): Boolean = try {
            context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, build(withColor)) != null
        } catch (_: Exception) {
            false
        }
        if (insert(color != null)) return InsertResult.OK
        // 色が原因で失敗した可能性があるので、色なしでもう一度試す
        if (color != null && insert(false)) return InsertResult.OK_WITHOUT_COLOR
        return InsertResult.FAILED
    }
}
