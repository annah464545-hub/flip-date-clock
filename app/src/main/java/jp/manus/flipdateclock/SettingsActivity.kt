package jp.manus.flipdateclock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import java.time.LocalDate

class SettingsActivity : Activity() {
    private val speedLabels = arrayOf(
        "とても速い（約0.16秒）", "速い（約0.24秒）", "ふつう（約0.34秒）", "ゆっくり（約0.52秒）", "とてもゆっくり（約0.8秒）"
    )

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun open(intent: Intent, fallback: Intent? = null) {
        try { startActivity(intent) } catch (_: Exception) {
            try { if (fallback != null) startActivity(fallback) else toast("この端末では開けませんでした") }
            catch (_: Exception) { toast("この端末では開けませんでした") }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** 「バージョン 1.1.0（32）」の形式。取得できない場合は「バージョン 不明」。 */
    @Suppress("DEPRECATION")
    private fun versionText(): String = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        "バージョン ${info.versionName}（$code）"
    } catch (_: Exception) {
        "バージョン 不明"
    }

    private fun appDetails() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))

    // ---- バックアップ（機種変更用）の書き出し・読み込み。保存場所は端末のファイル選択画面で選ぶので、ストレージ権限は不要。
    private fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "patapata-backup-${LocalDate.now()}.json")
        try { startActivityForResult(intent, REQ_EXPORT) } catch (_: Exception) { toast("ファイルの保存画面を開けませんでした") }
    }

    private fun startImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        try { startActivityForResult(intent, REQ_IMPORT) } catch (_: Exception) { toast("ファイルの選択画面を開けませんでした") }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_EXPORT -> exportTo(uri)
            REQ_IMPORT -> importFrom(uri)
        }
    }

    private fun exportTo(uri: Uri) {
        try {
            val text = BackupManager.export(this)
            val stream = contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("open failed")
            stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            toast("バックアップを書き出しました")
        } catch (_: Exception) {
            toast("書き出せませんでした")
        }
    }

    private fun readLimited(uri: Uri): ByteArray? = contentResolver.openInputStream(uri)?.use { input ->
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
            AlertDialog.Builder(this).setTitle("読み込めませんでした").setMessage(e.message).setPositiveButton("閉じる", null).show()
            return
        } catch (_: Exception) {
            toast("ファイルを読み込めませんでした")
            return
        }
        val parts = ArrayList<String>()
        parsed.todos?.let { parts.add("ToDo（${it.size}件）") }
        if (parsed.settings != null) parts.add("表示の設定")
        AlertDialog.Builder(this)
            .setTitle("バックアップを読み込みます")
            .setMessage("今の${parts.joinToString("と")}を、このバックアップの内容に置き換えます。元には戻せません。よろしいですか？")
            .setPositiveButton("置き換える") { _, _ ->
                BackupManager.apply(this, parsed)
                toast("バックアップを読み込みました")
                recreate()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("clock", MODE_PRIVATE)
        // 設定画面を開く（ウィジェットをタップする）たびに、更新の予約を張り直す。止まったときの復活にもなる。
        FlipClockWidget.kick(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(20), dp(16), dp(24)) }
        root.addView(TextView(this).apply { text = "パタパタ日付時計"; textSize = 24f })

        // ---- 年の表示
        root.addView(TextView(this).apply { text = "年の表示"; textSize = 16f; setPadding(0, dp(16), 0, dp(4)) })
        val era = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val gregorian = RadioButton(this).apply { id = 1001; text = "西暦（例：2026年）" }
        val japanese = RadioButton(this).apply { id = 1002; text = "和暦（例：令和8年）" }
        era.addView(gregorian); era.addView(japanese)
        era.check(if (prefs.getBoolean("wareki", false)) 1002 else 1001)
        root.addView(era)
        root.addView(TextView(this).apply { text = "祝日名は内閣府の公式CSVから取得します。"; textSize = 14f; setPadding(0, dp(8), 0, 0) })

        // ---- 2×2の上下配置
        root.addView(TextView(this).apply { text = "2×2ウィジェットの上下配置"; textSize = 16f; setPadding(0, dp(20), 0, dp(4)) })
        val squareOrder = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val dateFirst = RadioButton(this).apply { id = 1011; text = "上：日付・曜日 ／ 下：時刻" }
        val timeFirst = RadioButton(this).apply { id = 1012; text = "上：時刻 ／ 下：日付・曜日" }
        squareOrder.addView(dateFirst); squareOrder.addView(timeFirst)
        squareOrder.check(if (prefs.getBoolean("square_date_first", true)) 1011 else 1012)
        root.addView(squareOrder)
        // ---- めくる速さ
        root.addView(TextView(this).apply { text = "めくる速さ"; textSize = 16f; setPadding(0, dp(20), 0, dp(4)) })
        val speedLabel = TextView(this).apply { textSize = 14f }
        val speedBar = SeekBar(this).apply {
            max = speedLabels.size - 1
            progress = prefs.getInt("flip_speed", 2).coerceIn(0, speedLabels.size - 1)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) { speedLabel.text = speedLabels[value] }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        speedLabel.text = speedLabels[speedBar.progress]
        root.addView(speedBar)
        root.addView(speedLabel)

        val update = Button(this).apply { text = "設定を保存して表示を更新"; setOnClickListener {
            prefs.edit()
                .putBoolean("wareki", era.checkedRadioButtonId == 1002)
                .putInt("flip_speed", speedBar.progress)
                .putBoolean("square_date_first", squareOrder.checkedRadioButtonId == 1011)
                .apply()
            val manager = AppWidgetManager.getInstance(this@SettingsActivity)
            val ids = listOf(FlipClockWidget::class.java, DateOnlyWidget::class.java, SquareClockWidget::class.java)
                .flatMap { manager.getAppWidgetIds(ComponentName(this@SettingsActivity, it)).toList() }.toIntArray()
            FlipClockWidget.updateAll(this@SettingsActivity, manager, ids)
            toast("設定を保存しました")
        } }
        root.addView(update)

        // ---- カレンダー
        root.addView(TextView(this).apply { text = "カレンダー"; textSize = 18f; setPadding(0, dp(28), 0, dp(4)) })
        root.addView(TextView(this).apply {
            textSize = 14f
            text = "端末のGoogleアカウントと同期しているカレンダーの予定を、「カレンダー（4×6）」ウィジェットに表示します。" +
                "初めて使うときは、下のボタンからカレンダーへのアクセスを許可してください。"
        })
        root.addView(Button(this).apply { text = "カレンダーを開く（許可・予定の追加）"; setOnClickListener {
            startActivity(Intent(this@SettingsActivity, DayActivity::class.java))
        } })
        root.addView(Button(this).apply { text = "ToDoを開く"; setOnClickListener {
            startActivity(Intent(this@SettingsActivity, TodoActivity::class.java))
        } })

        // ---- バックアップ（機種変更用）
        root.addView(TextView(this).apply { text = "バックアップ（機種変更用）"; textSize = 18f; setPadding(0, dp(28), 0, dp(4)) })
        root.addView(TextView(this).apply {
            textSize = 14f
            text = "ToDoと、表示の設定（年の表示・2×2の配置・めくる速さ・常駐モード）を、1つのファイルに書き出します。" +
                "新しい端末にこのアプリを入れて「読み込む」と、元の状態に戻せます。\n" +
                "予定はGoogleカレンダーに保管されているので、新しい端末に同じGoogleアカウントを登録して同期すれば戻ります。" +
                "（予定はバックアップのファイルには入りません）"
        })
        root.addView(Button(this).apply { text = "バックアップを書き出す"; setOnClickListener { startExport() } })
        root.addView(Button(this).apply { text = "バックアップを読み込む"; setOnClickListener { startImport() } })

        // ---- 時計が止まるときの対策
        root.addView(TextView(this).apply { text = "時計が止まる場合の設定"; textSize = 18f; setPadding(0, dp(28), 0, dp(4)) })
        root.addView(TextView(this).apply {
            textSize = 14f
            text = "「設定 → アプリ → パタパタ日付時計 → バッテリー」を「制限なし」にして、" +
                "「使用されていない場合はアプリのアクティビティを一時停止」をオフにしてください。\n\n" +
                "Xiaomi / Redmi / POCO（MIUI・HyperOS）などでは、さらに「自動起動」をオンにし、" +
                "最近使ったアプリの一覧でこのアプリをロック（固定）してください。\n\n" +
                "それでも止まる場合は、下の「常駐モード」をオンにしてください。"
        })
        root.addView(Button(this).apply { text = "アプリ情報の設定画面を開く"; setOnClickListener { open(appDetails()) } })
        root.addView(Button(this).apply { text = "バッテリー最適化の除外を申請"; setOnClickListener {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            if (power.isIgnoringBatteryOptimizations(packageName)) {
                toast("すでに最適化の対象外です")
            } else {
                open(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                )
            }
        } })
        root.addView(Button(this).apply { text = "自動起動の設定を開く（Xiaomi等）"; setOnClickListener {
            open(
                Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                appDetails()
            )
        } })

        // ---- 常駐モード
        val keepAlive = CheckBox(this).apply {
            text = "常駐モード（通知が常に表示されます）"
            isChecked = KeepAliveService.isEnabled(this@SettingsActivity)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("keep_alive", checked).apply()
                if (checked) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    }
                    KeepAliveService.startIfEnabled(this@SettingsActivity)
                } else {
                    KeepAliveService.stop(this@SettingsActivity)
                }
            }
        }
        root.addView(keepAlive)
        root.addView(TextView(this).apply {
            textSize = 12f
            text = "アプリを常に動かしておき、毎分の更新が止められないようにします。電池の消費はわずかに増えます。"
        })

        // ---- バージョン情報（画面の最下部）
        root.addView(TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFF888888.toInt())
            setPadding(0, dp(32), 0, 0)
            text = versionText()
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    companion object {
        private const val REQ_EXPORT = 21
        private const val REQ_IMPORT = 22
    }
}
