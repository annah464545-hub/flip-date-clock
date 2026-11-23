package jp.manus.flipdateclock

import android.content.Context
import org.json.JSONObject
import java.time.OffsetDateTime

/**
 * 機種変更のためのバックアップ。ToDoと、表示の設定を1つのJSONファイルにまとめて書き出し・読み込みする。
 * 予定はGoogleカレンダーに保管されているので、ここには含めない（新しい端末で同じGoogleアカウントを同期すれば戻る）。
 */
object BackupManager {
    /** 1: 期限が「due」1つだけ（開発中の初期の形式）／ 2: 開始日「start」と終了日「end」（ToDoの期限が4種類になった形式。v1.2.0以降はこれ）。 */
    const val FORMAT = 2
    const val MAX_BYTES = 4 * 1024 * 1024
    private const val APP = "patapata-clock"
    private const val PREF = "clock"

    /** 読み込み前の内容確認用。 */
    class Parsed(val settings: JSONObject?, val todos: List<TodoItem>?, val appVersion: String)

    fun export(context: Context): String {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val settings = JSONObject()
            .put("wareki", prefs.getBoolean("wareki", false))
            .put("flip_speed", prefs.getInt("flip_speed", 2).coerceIn(0, 4))
            .put("square_date_first", prefs.getBoolean("square_date_first", true))
            .put("keep_alive", prefs.getBoolean("keep_alive", false))
        val version = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        return JSONObject()
            .put("app", APP)
            .put("format", FORMAT)
            .put("app_version", version)
            .put("exported_at", OffsetDateTime.now().toString())
            .put("settings", settings)
            .put("todos", TodoRepository.toJsonArray(TodoRepository.all(context)))
            .toString(2)
    }

    /** バックアップの文字列を検査して読み取る。形式が違えば、理由つきで IllegalArgumentException を投げる。 */
    fun parse(text: String): Parsed {
        val root = try { JSONObject(text) } catch (_: Exception) { throw IllegalArgumentException("バックアップファイルの形式ではありません。") }
        if (root.optString("app") != APP) throw IllegalArgumentException("パタパタ時計&カレンダーのバックアップファイルではありません。")
        if (root.optInt("format", 0) > FORMAT) {
            throw IllegalArgumentException("より新しいバージョンのバックアップです。アプリを最新版に更新してから読み込んでください。")
        }
        val settings = root.optJSONObject("settings")
        val todos = root.optJSONArray("todos")?.let { TodoRepository.parseArray(it) }
        if (settings == null && todos == null) throw IllegalArgumentException("バックアップに読み込める内容がありません。")
        return Parsed(settings, todos, root.optString("app_version"))
    }

    /** 読み取った内容で、今の設定とToDoを置き換え、ウィジェットなどに反映する。 */
    fun apply(context: Context, parsed: Parsed) {
        parsed.settings?.let { s ->
            val edit = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            if (s.has("wareki")) edit.putBoolean("wareki", s.optBoolean("wareki"))
            if (s.has("flip_speed")) edit.putInt("flip_speed", s.optInt("flip_speed", 2).coerceIn(0, 4))
            if (s.has("square_date_first")) edit.putBoolean("square_date_first", s.optBoolean("square_date_first", true))
            if (s.has("keep_alive")) edit.putBoolean("keep_alive", s.optBoolean("keep_alive"))
            edit.apply()
        }
        parsed.todos?.let { TodoRepository.replaceAll(context, it) }
        FlipClockWidget.kick(context)
        CalendarWidget.refreshAll(context)
        if (KeepAliveService.isEnabled(context)) KeepAliveService.startIfEnabled(context) else KeepAliveService.stop(context)
    }
}
