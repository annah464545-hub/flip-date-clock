package jp.manus.flipdateclock

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate

/**
 * アプリのメイン画面。上のタブで「スケジュール」「ToDo」「本日の確認」「設定」を切り替える。
 * 各タブの中身は Panel を継承したクラス（SchedulePanel など）が受け持つ。
 */
class MainActivity : Activity() {
    /** 「本日の確認」と「スケジュール」が共通で使う、選択中の日付。 */
    var selectedDate: LocalDate = LocalDate.now()

    /** カレンダーの権限を一度断られたか（断られたら、設定画面への案内を出す）。 */
    var permissionDenied = false

    private lateinit var panels: List<Panel>
    private lateinit var tabLabels: List<TextView>
    private lateinit var tabBars: List<TextView>
    private lateinit var content: FrameLayout
    private var current = TAB_TODAY
    private var resumed = false

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 画面を開く（ウィジェットをタップする）たびに、更新の予約を張り直す。止まったときの復活にもなる。
        FlipClockWidget.kick(this)

        panels = listOf(SchedulePanel(this), TodoPanel(this), TodayPanel(this), SettingsPanel(this))

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // ---- タブの帯（Xiaomiのカレンダーのように、上に並べる）
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(12), dp(8), 0)
        }
        val labels = ArrayList<TextView>()
        val bars = ArrayList<TextView>()
        TAB_NAMES.forEachIndexed { index, name ->
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val label = TextView(this).apply {
                text = name
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(10))
                setOnClickListener { select(index) }
            }
            val underline = TextView(this)
            cell.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            cell.addView(underline, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3)))
            bar.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            labels.add(label)
            bars.add(underline)
        }
        tabLabels = labels
        tabBars = bars
        root.addView(bar)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        if (intent.getBooleanExtra(EXTRA_OPEN_ALARMS, false)) {
            openAlarms()
        }
        if (savedInstanceState != null) {
            current = savedInstanceState.getInt(STATE_TAB, TAB_TODAY)
            selectedDate = LocalDate.ofEpochDay(savedInstanceState.getLong(STATE_DATE, selectedDate.toEpochDay()))
        } else {
            handleIntent(intent)
        }
        select(current)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_ALARMS, false)) {
            openAlarms()
        }
        handleIntent(intent)
        select(current)
    }

    /** ウィジェットなどからの呼び出しで、開くタブと日付を決める。指定がなければ「本日の確認」。 */
    /** 端末の時計アプリのアラーム画面を開く。開けない端末では時計アプリ自体を開く。 */
    private fun openAlarms() {
        val candidates = listOf(
            Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS),
            Intent(android.provider.AlarmClock.ACTION_SET_ALARM),
            Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_CLOCK"),
            Intent(Intent.ACTION_MAIN).setPackage("com.android.deskclock"),
            Intent(Intent.ACTION_MAIN).setPackage("com.google.android.deskclock"),
            Intent(Intent.ACTION_MAIN).setPackage("com.miui.clock")
        )
        for (candidate in candidates) {
            try {
                startActivity(candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // 次の候補を試す
            }
        }
    }

    private fun handleIntent(intent: Intent) {
        current = intent.getIntExtra(EXTRA_TAB, TAB_TODAY).coerceIn(0, TAB_NAMES.size - 1)
        if (intent.hasExtra(EXTRA_EPOCH_DAY)) {
            selectedDate = LocalDate.ofEpochDay(intent.getLongExtra(EXTRA_EPOCH_DAY, selectedDate.toEpochDay()))
        } else {
            selectedDate = LocalDate.now()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, current)
        outState.putLong(STATE_DATE, selectedDate.toEpochDay())
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // Googleカレンダーの同期を促す（Museが入れた予定・タスクを早く反映するため）
        try {
            val accounts = HashSet<String>()
            contentResolver.query(
                android.provider.CalendarContract.Calendars.CONTENT_URI,
                arrayOf(android.provider.CalendarContract.Calendars.ACCOUNT_NAME, android.provider.CalendarContract.Calendars.ACCOUNT_TYPE),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == "com.google") c.getString(0)?.let { accounts.add(it) }
                }
            }
            accounts.forEach { name ->
                val account = android.accounts.Account(name, "com.google")
                android.content.ContentResolver.requestSync(
                    account, "com.android.calendar",
                    android.os.Bundle().apply {
                        putBoolean(android.content.ContentResolver.SYNC_EXTRAS_MANUAL, true)
                        putBoolean(android.content.ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
                    }
                )
            }
        } catch (_: Exception) {
        }
        HolidayRepository.refreshIfNeeded(this)
        panels[current].onShow()
        // 設定アプリで権限を変えて戻ってきたときなども、ウィジェットに反映する
        CalendarWidget.refreshAll(this)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
    }

    /** タブを切り替える。 */
    fun select(index: Int) {
        current = index
        content.removeAllViews()
        content.addView(panels[index].root)
        val selected = 0xFF3482FF.toInt()
        val normal = 0xFF888888.toInt()
        for (i in tabLabels.indices) {
            val on = i == index
            tabLabels[i].setTextColor(if (on) selected else normal)
            tabLabels[i].setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            tabBars[i].setBackgroundColor(if (on) selected else 0x00000000)
            tabBars[i].visibility = View.VISIBLE
        }
        if (resumed) panels[index].onShow()
    }

    fun requestCalendarPermission() {
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), REQ_CALENDAR)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CALENDAR) return
        permissionDenied = !(grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED })
        panels[current].onShow()
        CalendarWidget.refreshAll(this)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        panels.forEach { it.onActivityResult(requestCode, resultCode, data) }
    }

    companion object {
        const val EXTRA_OPEN_ALARMS = "open_alarms"
        const val TAB_SCHEDULE = 0
        const val TAB_TODO = 1
        const val TAB_TODAY = 2
        const val TAB_SETTINGS = 3

        const val EXTRA_TAB = "tab"
        const val EXTRA_EPOCH_DAY = "epoch_day"

        private val TAB_NAMES = listOf("スケジュール", "ToDo", "本日の確認", "設定")
        private const val REQ_CALENDAR = 11
        private const val STATE_TAB = "state_tab"
        private const val STATE_DATE = "state_date"
    }
}
