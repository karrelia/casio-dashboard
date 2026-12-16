package ua.home.dashwidget

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Екран застосунку: адреса дашборда й пароль DASH_SECRET, перевірка зв'язку. */
class SettingsActivity : Activity() {
    private val on = Color.parseColor("#70B8FF")
    private val dim = Color.parseColor("#3A6A9A")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = Color.parseColor("#0E1E32")
        val dp = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * dp).toInt(), (28 * dp).toInt(), (22 * dp).toInt(), (22 * dp).toInt())
            setBackgroundColor(Color.parseColor("#0A1020"))
        }
        fun text(s: String, size: Float, color: Int, top: Int = 0) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color); typeface = Typeface.SANS_SERIF
            setPadding(0, (top * dp).toInt(), 0, 0)
        }.also { col.addView(it) }
        fun field(hint: String, value: String, type: Int) = EditText(this).apply {
            setText(value); this.hint = hint; inputType = type; textSize = 16f; setTextColor(on); setHintTextColor(dim)
            typeface = Typeface.SANS_SERIF; setSingleLine()
        }.also { col.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

        text("■ ДІМ · ВІДЖЕТ", 20f, on)
        text("Мережа, АКБ, котел і пристрої Smart Life з вашого дашборда — на робочому столі.", 13f, dim, 6)
        text("АДРЕСА ДАШБОРДА", 12f, dim, 22)
        val url = field("https://….vercel.app", Store.url(this), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        text("ПАРОЛЬ (DASH_SECRET)", 12f, dim, 14)
        val secret = field("той самий, що на iPad", Store.secret(this), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val status = text(statusText(), 14f, on, 18)
        val save = Button(this).apply { text = "ЗБЕРЕГТИ І ПЕРЕВІРИТИ" }
        col.addView(save, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (18 * dp).toInt() })
        text("Як додати віджет: довго натисніть на порожнє місце робочого столу → «Віджети» → «Дім». " +
             "Оновлюється сам раз на 15 хв, кнопка ↻ — одразу. Дотик до віджета відкриває дашборд у браузері.", 13f, dim, 22)
            .gravity = Gravity.START

        save.setOnClickListener {
            Store.save(this, url.text.toString(), secret.text.toString())
            status.text = "Перевіряю…"
            save.isEnabled = false
            Thread {
                val err = Store.refresh(this)
                runOnUiThread {
                    save.isEnabled = true
                    status.text = if (err == null) "✓ З'єднання є. " + statusText() else "⚠ $err"
                    HomeWidget.renderAll(this)
                    RefreshWorker.schedule(this)
                }
            }.start()
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0A1020")); addView(col) })
    }

    private fun statusText(): String {
        val d = Store.data(this) ?: return if (Store.url(this).isEmpty()) "" else Store.error(this)
        val e = d.optJSONObject("energy")
        val soc = e?.opt("soc")?.takeIf { it != org.json.JSONObject.NULL }
        return "АКБ ${soc ?: "--"}% · пристроїв ${d.optJSONArray("devices")?.length() ?: 0} · котлів ${d.optJSONArray("heat")?.length() ?: 0}"
    }
}
