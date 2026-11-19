package jp.manus.flipdateclock

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * メイン画面(MainActivity)のタブ1つぶんの中身。
 * 各タブは縦にスクロールする画面で、表示されるたびに [render] で内容を作り直す。
 */
abstract class Panel(protected val host: MainActivity) {
    private val scroll = ScrollView(host)
    protected val container = LinearLayout(host)

    init {
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(dp(16), dp(16), dp(16), dp(32))
        scroll.addView(container)
    }

    val root: View get() = scroll

    protected fun dp(value: Int) = (value * host.resources.displayMetrics.density).toInt()

    protected fun toast(text: String) = Toast.makeText(host, text, Toast.LENGTH_SHORT).show()

    /** 画面の見出し。 */
    protected fun header(title: String) = TextView(host).apply {
        text = title
        textSize = 22f
        setPadding(0, 0, 0, dp(8))
    }

    /** 小見出し・説明文などの文字。 */
    protected fun label(text: String, size: Float = 14f, top: Int = 0, color: Int? = null) = TextView(host).apply {
        this.text = text
        textSize = size
        setPadding(0, dp(top), 0, dp(4))
        if (color != null) setTextColor(color)
    }

    /** このタブが表示されたとき（切り替え時・画面に戻ってきたとき）に呼ばれる。 */
    open fun onShow() = render()

    abstract fun render()

    /** ファイル選択など、他の画面から戻ってきたときの結果。必要なタブだけが受け取る。 */
    open fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {}
}
