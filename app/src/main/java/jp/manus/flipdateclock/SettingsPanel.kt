package jp.manus.flipdateclock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import java.time.LocalDate

/** 「設定」タブ：時計の表示設定、カレンダーの許可、バックアップ（機種変更用）、時計が止まるときの対策、バージョン。 */
class SettingsPanel(host: MainActivity) : Panel(host) {
    private val speedLabels = arrayOf(
        "とても速い（約0.16秒）", "速い（約0.24秒）", "ふつう（約0.34秒）", "ゆっくり（約0.52秒）", "とてもゆっくり（約0.8秒）"
    )

    private fun open(intent: Intent, fallback: Intent? = null) {
        try { host.startActivity(intent) } catch (_: Exception) {
            try { if (fallback != null) host.startActivity(fallback) else toast("この端末では開けませんでした") }
            catch (_: Exception) { toast("この端末では開けませんでした") }
        }
    }

    /** 「バージョン 1.2.0」の形式。取得できない場合は「バージョン 不明」。 */
    @Suppress("DEPRECATION")
    private fun versionText(): String = try {
        val info = host.packageManager.getPackageInfo(host.packageName, 0)
        "バージョン ${info.versionName}"
    } catch (_: Exception) {
        "バージョン 不明"
    }

    private fun appDetails() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${host.packageName}"))

    // ---- バックアップ（機種変更用）の書き出し・読み込み。保存場所は端末のファイル選択画面で選ぶので、ストレージ権限は不要。
    @Suppress("DEPRECATION")
    private fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "patapata-backup-${LocalDate.now()}.json")
        try { host.startActivityForResult(intent, REQ_EXPORT) } catch (_: Exception) { toast("ファイルの保存画面を開けませんでした") }
    }

    @Suppress("DEPRECATION")
    private fun startImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        try { host.startActivityForResult(intent, REQ_IMPORT) } catch (_: Exception) { toast("ファイルの選択画面を開けませんでした") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_EXPORT -> exportTo(uri)
            REQ_IMPORT -> importFrom(uri)
        }
    }

    private fun exportTo(uri: Uri) {
        try {
            val text = BackupManager.export(host)
            val stream = host.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("open failed")
            stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            toast("バックアップを書き出しました")
        } catch (_: Exception) {
            toast("書き出せませんでした")
        }
    }

    private fun readLimited(uri: Uri): ByteArray? = host.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > BackupManager.MAX_BYTES) return@use null
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    private fun importFrom(uri: Uri) {
        val parsed = try {
            val bytes = readLimited(uri) ?: throw IllegalArgumentException("ファイルが大きすぎます。バックアップファイルではないようです。")
            BackupManager.parse(String(bytes, Charsets.UTF_8))
        } catch (e: IllegalArgumentException) {
            AlertDialog.Builder(host).setTitle("読み込めませんでした").setMessage(e.message).setPositiveButton("閉じる", null).show()
            return
        } catch (_: Exception) {
            toast("ファイルを読み込めませんでした")
            return
        }
        val parts = ArrayList<String>()
        parsed.todos?.let { parts.add("ToDo（${it.size}件）") }
        if (parsed.settings != null) parts.add("表示の設定")
        AlertDialog.Builder(host)
            .setTitle("バックアップを読み込みます")
            .setMessage("今の${parts.joinToString("と")}を、このバックアップの内容に置き換えます。元には戻せません。よろしいですか？")
            .setPositiveButton("置き換える") { _, _ ->
                BackupManager.apply(host, parsed)
                toast("バックアップを読み込みました")
                host.recreate()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun refreshWidgets() {
        val manager = AppWidgetManager.getInstance(host)
        val ids = listOf(FlipClockWidget::class.java, DateOnlyWidget::class.java, SquareClockWidget::class.java)
            .flatMap { manager.getAppWidgetIds(ComponentName(host, it)).toList() }.toIntArray()
        FlipClockWidget.updateAll(host, manager, ids)
    }

    override fun render() {
        container.removeAllViews()
        val prefs = host.getSharedPreferences("clock", Context.MODE_PRIVATE)
        val root = container
        root.addView(header("設定"))

        // ---- 年の表示
        root.addView(label("年の表示", 16f, 16))
        val era = RadioGroup(host).apply { orientation = RadioGroup.VERTICAL }
        val gregorian = RadioButton(host).apply { id = 1001; text = "西暦（例：2026年）" }
        val japanese = RadioButton(host).apply { id = 1002; text = "和暦（例：令和8年）" }
        era.addView(gregorian); era.addView(japanese)
        era.check(if (prefs.getBoolean("wareki", false)) 1002 else 1001)
        era.setOnCheckedChangeListener { _, checkedId ->
            prefs.edit().putBoolean("wareki", checkedId == 1002).apply()
            refreshWidgets()
        }
        root.addView(era)
        root.addView(label("祝日名は内閣府の公式CSVから取得します。", 14f, 8))

        // ---- 2×2の上下配置
        root.addView(label("2×2ウィジェットの上下配置", 16f, 20))
        val squareOrder = RadioGroup(host).apply { orientation = RadioGroup.VERTICAL }
        val dateFirst = RadioButton(host).apply { id = 1011; text = "上：日付・曜日 ／ 下：時刻" }
        val timeFirst = RadioButton(host).apply { id = 1012; text = "上：時刻 ／ 下：日付・曜日" }
        squareOrder.addView(dateFirst); squareOrder.addView(timeFirst)
        squareOrder.check(if (prefs.getBoolean("square_date_first", true)) 1011 else 1012)
        squareOrder.setOnCheckedChangeListener { _, checkedId ->
            prefs.edit().putBoolean("square_date_first", checkedId == 1011).apply()
            refreshWidgets()
        }
        root.addView(squareOrder)

        // ---- めくる速さ
        root.addView(label("めくる速さ", 16f, 20))
        val speedLabel = TextView(host).apply { textSize = 14f }
        val speedBar = SeekBar(host).apply {
            max = speedLabels.size - 1
            progress = prefs.getInt("flip_speed", 2).coerceIn(0, speedLabels.size - 1)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) { speedLabel.text = speedLabels[value] }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {
                    prefs.edit().putInt("flip_speed", bar.progress).apply()
                    refreshWidgets()
                }
            })
        }
        speedLabel.text = speedLabels[speedBar.progress]
        root.addView(speedBar)
        root.addView(speedLabel)

        root.addView(Button(host).apply {
            text = "設定を保存して表示を更新"
            setOnClickListener {
                prefs.edit()
                    .putBoolean("wareki", era.checkedRadioButtonId == 1002)
                    .putInt("flip_speed", speedBar.progress)
                    .putBoolean("square_date_first", squareOrder.checkedRadioButtonId == 1011)
                    .apply()
                val manager = AppWidgetManager.getInstance(host)
                val ids = listOf(FlipClockWidget::class.java, DateOnlyWidget::class.java, SquareClockWidget::class.java)
                    .flatMap { manager.getAppWidgetIds(ComponentName(host, it)).toList() }.toIntArray()
                FlipClockWidget.updateAll(host, manager, ids)
                toast("設定を保存しました")
            }
        })

        // ---- カレンダー
        root.addView(label("カレンダー", 18f, 28))
        val granted = CalendarRepository.hasReadPermission(host) && CalendarRepository.hasWritePermission(host)
        root.addView(label(
            "端末のGoogleアカウントと同期しているカレンダーの予定を、「カレンダー（4×6）」ウィジェットや各タブに表示します。\n" +
                "カレンダーへのアクセス：" + if (granted) "許可済み" else "未許可"
        ))
        if (!granted) {
            root.addView(Button(host).apply {
                text = "カレンダーへのアクセスを許可"
                setOnClickListener { host.requestCalendarPermission() }
            })
        }

        // ---- ウィジェットの色
        root.addView(label("ウィジェットの色", 18f, 28))
        val colorNames = listOf("ブラック","ダークグレー","グレー","ホワイト","ネイビーブルー","ブルー","ライトブルー","パステルブルー","パープル","パステルパープル","マルーン","レッド","ピンク","パステルピンク","グリーン","ライトグリーン","パステルグリーン","イエロー","パステルイエロー")
        fun colorSpinner(title: String, key: String, def: Int, excludeRedBlue: Boolean, conflictKey: String?) {
            root.addView(label(title, 15f, 12))
            val indices = colorNames.indices.filter { !(excludeRedBlue && it in listOf(5,6,7,11)) }
            val spinner = Spinner(host)
            spinner.adapter = ArrayAdapter(host, android.R.layout.simple_spinner_dropdown_item, indices.map { colorNames[it] })
            spinner.setSelection(indices.indexOf(prefs.getInt(key, def)).coerceAtLeast(0))
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val chosen = indices[position]
                    if (conflictKey != null && prefs.getInt(conflictKey, -1) == chosen) {
                        toast("文字色と同じ色は地色に指定できません")
                        spinner.setSelection(indices.indexOf(prefs.getInt(key, def)).coerceAtLeast(0))
                        return
                    }
                    prefs.edit().putInt(key, chosen).apply()
                    refreshWidgets()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
            root.addView(spinner)
        }
        colorSpinner("時計の文字色", "color_time_text", 3, false, null)
        colorSpinner("日付の文字色", "color_date_text", 3, false, null)
        colorSpinner("平日の曜日の文字色", "color_weekday_text", 3, false, null)
        colorSpinner("時計の地色", "color_time_bg", 4, false, "color_time_text")
        colorSpinner("日付の地色（赤・青系は選べません）", "color_date_bg", 4, true, "color_date_text")

        // ---- ウィジェットのタップ
        root.addView(label("ウィジェットのタップ", 18f, 28))
        root.addView(TextView(host).apply {
            text = "時計ウィジェットの左半分をタップすると端末の時計アプリ（アラーム画面）、右半分をタップするとこのアプリ（予定）が開きます。"
            textSize = 14f
            setPadding(0, dp(8), 0, 0)
        })

        // ---- タスク管理
        root.addView(label("タスク管理", 18f, 28))
        root.addView(label(
            "タスク（ToDo）の保存先を選べます。\n" +
                "・アプリ内で独自管理：このアプリの中だけに保存します。\n" +
                "・タスク用カレンダーで管理：Googleカレンダーの予定として保存します。機種変更しても同期で戻り、Museに管理を任せることもできます。\n\n" +
                "【Museにタスクも予定も任せる手順】\n" +
                "1. Googleカレンダーで「タスク」という名前のカレンダーを新しく作ります（同じアカウントで複数作れます）。\n" +
                "2. 端末の設定で、そのGoogleアカウントのカレンダー同期をオンにします。あわせてGoogleカレンダーアプリの設定で「タスク」を開き、同期と表示がオンになっているか確認します（新しいカレンダーはオフのことがあります）。下の一覧に「タスク」が出ないときは、同期が届くまで少し待ってから設定画面を開き直してください。\n" +
                "3. 下で「タスク用カレンダーで管理」を選び、カレンダーに「タスク」を選びます。\n" +
                "4. 「Museと連動させる」をオンにします。\n" +
                "5. MuseアプリでGoogleカレンダーを接続し、「タスク用カレンダーでタスクを管理して」と伝えます。\n" +
                "あとはMuseに「明日○○の予定を入れて」「タスクを追加して」と頼むだけで、予定もタスクも管理してもらえます。内容はこのアプリの「スケジュール」「ToDo」タブとウィジェットで確認できます。",
            13f
        ))
        val taskMode = RadioGroup(host).apply { orientation = RadioGroup.VERTICAL }
        val taskLocal = RadioButton(host).apply { id = 1021; text = "アプリ内で独自管理（従来）" }
        val taskCalendar = RadioButton(host).apply { id = 1022; text = "タスク用カレンダーで管理（Googleカレンダー連携）" }
        taskMode.addView(taskLocal); taskMode.addView(taskCalendar)
        taskMode.check(if (prefs.getInt("task_mode", 0) == 1) 1022 else 1021)
        root.addView(taskMode)

        val calendars = CalendarRepository.writableCalendars(host)
        val calendarSpinner = Spinner(host).apply {
            adapter = ArrayAdapter(
                host, android.R.layout.simple_spinner_dropdown_item,
                calendars.map { it.label }
            )
            val savedIndex = calendars.indexOfFirst { it.id == prefs.getLong("task_calendar_id", -1L) }
            // Muse連動オンのときは、旧版で保存されたメインではなく「タスク」を優先して選ぶ。
            // 未選択のときも、先頭（メインのカレンダー）ではなく「タスク」を優先する。
            val taskIndex = calendars.indexOfFirst { it.name == "タスク" }
            val initialIndex = if (prefs.getBoolean("muse_link", false) && taskIndex >= 0) taskIndex
                else if (savedIndex >= 0) savedIndex else taskIndex
            if (initialIndex >= 0) setSelection(initialIndex)
        }
        root.addView(label("タスクに使うカレンダー", 14f, 12))
        if (calendars.isEmpty()) {
            root.addView(label("書き込めるカレンダーが見つかりません。カレンダーへのアクセスを許可してください。", 12f))
        } else {
            root.addView(calendarSpinner)
        }

        val museLink = CheckBox(host).apply {
            text = "Museと連動させる"
            isChecked = prefs.getBoolean("muse_link", false)
        }
        root.addView(museLink)
        root.addView(label(
            "オンにすると、MuseがGoogleカレンダー経由でタスクを確認・追加できるようになります。" +
                "実際の連動はGoogleカレンダーの同期経由です。Museが追加した「☐ タイトル」形式の予定もタスクとして表示されます。\n" +
                "カレンダー方式では、タスクは選んだカレンダーの終日予定（「☐ タイトル」／完了は「☑ タイトル」）として保存されます。" +
                "カレンダーの権限がない場合や未選択の場合は、自動的に独自管理に戻ります。",
            12f
        ))

        fun updateTaskControls() {
            val calendarMode = taskMode.checkedRadioButtonId == 1022
            calendarSpinner.isEnabled = calendarMode
            museLink.isEnabled = calendarMode
        }
        updateTaskControls()
        taskMode.setOnCheckedChangeListener { _, checkedId ->
            val calendarMode = checkedId == 1022
            val editor = prefs.edit().putInt("task_mode", if (calendarMode) 1 else 0)
            if (calendarMode && calendars.isNotEmpty()) {
                val chosen = calendars[calendarSpinner.selectedItemPosition.coerceIn(0, calendars.size - 1)]
                editor.putLong("task_calendar_id", chosen.id)
                CalendarRepository.ensureCalendarShown(host, chosen.id)
            }
            editor.apply()
            updateTaskControls()
            toast(if (calendarMode) "タスクをカレンダーで管理します" else "タスクをアプリ内で管理します")
        }
        calendarSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                calendars.getOrNull(position)?.let {
                    prefs.edit().putLong("task_calendar_id", it.id).apply()
                    if (taskMode.checkedRadioButtonId == 1022) {
                        CalendarRepository.ensureCalendarShown(host, it.id)
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        museLink.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("muse_link", checked).apply()
            if (checked) {
                val museInstalled = try {
                    host.packageManager.getPackageInfo("com.facebook.aura", 0); true
                } catch (_: Exception) { false }
                if (!museInstalled) {
                    AlertDialog.Builder(host)
                        .setTitle("Museアプリが必要です")
                        .setMessage("Museと連動するには、Museアプリのインストールと、MuseでのGoogleカレンダー接続が必要です。")
                        .setPositiveButton("Playストアで見る") { _, _ ->
                            try {
                                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.facebook.aura")))
                            } catch (_: Exception) {
                                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.facebook.aura")))
                            }
                        }
                        .setNegativeButton("閉じる", null)
                        .show()
                }
                // 連動をオンにした時点で「タスク」を保存先にそろえ、同期・表示もオンにする
                val taskIndex = calendars.indexOfFirst { it.name == "タスク" }
                if (taskIndex >= 0) {
                    calendarSpinner.setSelection(taskIndex)
                    prefs.edit().putLong("task_calendar_id", calendars[taskIndex].id).apply()
                    CalendarRepository.ensureCalendarShown(host, calendars[taskIndex].id)
                }
            }
        }

        // ---- バックアップ（機種変更用）
        root.addView(label("バックアップ（機種変更用）", 18f, 28))
        root.addView(label(
            "ToDoと、表示の設定（年の表示・2×2の配置・めくる速さ・常駐モード）を、1つのファイルに書き出します。" +
                "新しい端末にこのアプリを入れて「読み込む」と、元の状態に戻せます。\n" +
                "予定はGoogleカレンダーに保管されているので、新しい端末に同じGoogleアカウントを登録して同期すれば戻ります。" +
                "（予定はバックアップのファイルには入りません）"
        ))
        root.addView(Button(host).apply { text = "バックアップを書き出す"; setOnClickListener { startExport() } })
        root.addView(Button(host).apply { text = "バックアップを読み込む"; setOnClickListener { startImport() } })

        // ---- 時計が止まるときの対策
        root.addView(label("時計が止まる場合の設定", 18f, 28))
        root.addView(label(
            "「設定 → アプリ → パタパタ時計&カレンダー → バッテリー」を「制限なし」にして、" +
                "「使用されていない場合はアプリのアクティビティを一時停止」をオフにしてください。\n\n" +
                "Xiaomi / Redmi / POCO（MIUI・HyperOS）などでは、さらに「自動起動」をオンにし、" +
                "最近使ったアプリの一覧でこのアプリをロック（固定）してください。\n\n" +
                "それでも止まる場合は、下の「常駐モード」をオンにしてください。"
        ))
        root.addView(Button(host).apply { text = "アプリ情報の設定画面を開く"; setOnClickListener { open(appDetails()) } })
        root.addView(Button(host).apply {
            text = "バッテリー最適化の除外を申請"
            setOnClickListener {
                val power = host.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (power.isIgnoringBatteryOptimizations(host.packageName)) {
                    toast("すでに最適化の対象外です")
                } else {
                    open(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${host.packageName}")),
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    )
                }
            }
        })
        root.addView(Button(host).apply {
            text = "自動起動の設定を開く（Xiaomi等）"
            setOnClickListener {
                open(
                    Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                    appDetails()
                )
            }
        })

        // ---- 常駐モード
        val keepAlive = CheckBox(host).apply {
            text = "常駐モード（通知が常に表示されます）"
            isChecked = KeepAliveService.isEnabled(host)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("keep_alive", checked).apply()
                if (checked) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        host.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    }
                    KeepAliveService.startIfEnabled(host)
                } else {
                    KeepAliveService.stop(host)
                }
            }
        }
        root.addView(keepAlive)
        root.addView(label("アプリを常に動かしておき、毎分の更新が止められないようにします。電池の消費はわずかに増えます。", 12f))

        // ---- バージョン情報（画面の最下部）
        root.addView(TextView(host).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFF888888.toInt())
            setPadding(0, dp(32), 0, 0)
            text = versionText()
        })
    }

    companion object {
        private const val REQ_EXPORT = 21
        private const val REQ_IMPORT = 22
    }
}
