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

/** 予定を書き込めるカレンダー（Googleアカウントのカレンダーなど）。 */
data class WritableCalendar(
    val id: Long,
    val name: String,
    val account: String,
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
        try {
            context.contentResolver.query(
                uri, projection, "${CalendarContract.Instances.VISIBLE} = 1", null,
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
     * 予定を1件追加する。成功したら true。
     * 終日の予定は「UTCの0時〜翌0時」・タイムゾーン UTC で保存する（Androidの決まり）。
     */
    fun insertEvent(
        context: Context, calendarId: Long, title: String, date: LocalDate,
        allDay: Boolean, startMinutes: Int, endMinutes: Int
    ): Boolean {
        if (!hasWritePermission(context)) return false
        val values = ContentValues().apply {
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
        }
        return try {
            context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values) != null
        } catch (_: Exception) {
            false
        }
    }
}
