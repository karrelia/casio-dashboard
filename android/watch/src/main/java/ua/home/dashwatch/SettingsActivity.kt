package ua.home.dashwatch

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Адреса дашборда, пароль DASH_SECRET і перевірка тривоги у фоні. */
class SettingsActivity : Activity() {
    private lateinit var bg: CheckBox

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val dp = resources.displayMetrics.density
        fun px(x: Int) = (x * dp).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(26), px(34), px(26), px(60)) // на круглому екрані кути обрізано
        }
        fun text(s: String, size: Float, color: Int, top: Int = 0) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER; setPadding(0, px(top), 0, 0)
        }.also { col.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        fun field(value: String, type: Int) = EditText(this).apply {
            setText(value); inputType = InputType.TYPE_CLASS_TEXT or type; textSize = 14f; setTextColor(C.ON); setSingleLine(); gravity = Gravity.CENTER
        }.also { col.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

        text("НАЛАШТУВАННЯ", 14f, C.ON)
        text("ПАРОЛЬ ДАШБОРДА", 11f, C.DIM, 10)
        val secret = field(Store.secret(this), InputType.TYPE_TEXT_VARIATION_PASSWORD)
        text("АДРЕСА", 11f, C.DIM, 6)
        val url = field(Store.url(this), InputType.TYPE_TEXT_VARIATION_URI)
        val save = Button(this).apply { text = "ЗБЕРЕГТИ" }
        col.addView(save, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })
        val status = text("", 13f, C.ON, 4)
        bg = CheckBox(this).apply {
            text = "Вібрувати при тривозі"; textSize = 13f; setTextColor(C.ON); isChecked = Store.notify(this@SettingsActivity)
        }
        col.addView(bg, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })
        text("Перевірка у фоні раз на 2–5 хв або рідше: витрачає батарею і може запізнитися. Не заміна сирені.", 11f, C.DIM, 2)

        save.setOnClickListener {
            Store.save(this, url.text.toString(), secret.text.toString())
            save.isEnabled = false; status.setTextColor(C.DIM); status.text = "Перевіряю…"
            val app = applicationContext
            Thread {
                val ok = Store.refreshHome(app)
                if (ok) HomeTile.update(app)
                runOnUiThread {
                    save.isEnabled = true
                    status.setTextColor(if (ok) C.ON else C.YELLOW)
                    status.text = if (ok) "✓ З'єднання є" else Store.error(app)
                }
            }.start()
        }
        bg.setOnCheckedChangeListener { _, on ->
            if (on && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            else setNotify(on)
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(col); isFocusable = true; isFocusableInTouchMode = true }
        setContentView(scroll)
        scroll.requestFocus()
    }

    private fun setNotify(on: Boolean) { Store.setNotify(this, on); AlertWorker.sync(this) }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        val ok = res.firstOrNull() == PackageManager.PERMISSION_GRANTED
        setNotify(ok)
        if (!ok) bg.isChecked = false
    }
}
