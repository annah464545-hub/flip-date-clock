package jp.manus.flipdateclock

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.view.Gravity
import android.widget.*

class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("clock", MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 36, 28, 24) }
        root.addView(TextView(this).apply { text = "パタパタ日付時計"; textSize = 24f })
        root.addView(TextView(this).apply { text = "年の表示"; textSize = 16f; setPadding(0, 24, 0, 8) })
        val era = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val gregorian = RadioButton(this).apply { id = 1001; text = "西暦（例：2026年）" }
        val japanese = RadioButton(this).apply { id = 1002; text = "和暦（例：令和8年）" }
        era.addView(gregorian); era.addView(japanese)
        era.check(if (prefs.getBoolean("wareki", false)) 1002 else 1001)
        root.addView(era)
        root.addView(TextView(this).apply { text = "祝日名は内閣府の公式CSVから取得します。"; textSize = 14f; setPadding(0, 20, 0, 20) })
        val update = Button(this).apply { text = "表示を更新"; setOnClickListener {
            prefs.edit().putBoolean("wareki", era.checkedRadioButtonId == 1002).apply()
            val manager = AppWidgetManager.getInstance(this@SettingsActivity)
            val ids = manager.getAppWidgetIds(ComponentName(this@SettingsActivity, FlipClockWidget::class.java))
            FlipClockWidget.updateAll(this@SettingsActivity, manager, ids)
            Toast.makeText(this@SettingsActivity, "設定を保存しました", Toast.LENGTH_SHORT).show()
        } }
        root.addView(update)
        setContentView(root)
    }
}
