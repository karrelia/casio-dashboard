package ua.home.dashwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Віджет «ДІМ»: мережа (є / за розкладом / немає + скільки триває), заряд АКБ, навантаження, СЕС,
 * спожито за добу, запас роботи, котел і пристрої Smart Life — з /api/widget дашборда.
 */
class HomeWidget : AppWidgetProvider() {

    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(c, mgr, it) }
        RefreshWorker.schedule(c)
        if (System.currentTimeMillis() - Store.dataAt(c) > 5 * 60_000) RefreshWorker.now(c)
    }

    override fun onEnabled(c: Context) { RefreshWorker.schedule(c); RefreshWorker.now(c) }
    override fun onDisabled(c: Context) { RefreshWorker.cancel(c) }

    override fun onAppWidgetOptionsChanged(c: Context, mgr: AppWidgetManager, id: Int, o: Bundle) = render(c, mgr, id)

    override fun onReceive(c: Context, intent: Intent) {
        super.onReceive(c, intent)
        if (intent.action == ACTION_REFRESH) {
            Store.setBusy(c, true)
            renderAll(c)
            RefreshWorker.now(c)
        }
    }

    companion object {
        const val ACTION_REFRESH = "ua.home.dashwidget.REFRESH"
        private val ON = Color.parseColor("#B8D870")
        private val DIM = Color.parseColor("#6A8A3A")
        private val LABEL = Color.parseColor("#5A7A34")
        private val YELLOW = Color.parseColor("#F5C518")
        private val RED = Color.parseColor("#FF6A5A")
        private val hhmm = SimpleDateFormat("HH:mm", Locale.US)

        fun renderAll(c: Context) {
            val mgr = AppWidgetManager.getInstance(c)
            mgr.getAppWidgetIds(ComponentName(c, HomeWidget::class.java)).forEach { render(c, mgr, it) }
        }

        fun render(c: Context, mgr: AppWidgetManager, id: Int) {
            val v = RemoteViews(c.packageName, R.layout.widget_home)
            val opts = mgr.getAppWidgetOptions(id)
            val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 180)
            val w = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300)
            clicks(c, v)

            val d = Store.data(c)
            val err = Store.error(c)
            val busy = Store.busy(c)
            v.setTextViewText(R.id.btn_refresh, if (busy) "…" else "↻")
            if (d == null) {
                v.setTextViewText(R.id.status, if (err.isNotEmpty()) "⚠ $err" else
                    "Відкрийте застосунок «Дім» і введіть адресу та пароль дашборда")
                v.setViewVisibility(R.id.status, View.VISIBLE)
                listOf(R.id.rows, R.id.heat, R.id.devices).forEach { v.setViewVisibility(it, View.GONE) }
                mgr.updateAppWidget(id, v)
                return
            }
            // різниця між годинником сервера й телефона, щоб тривалість відключення була точна
            val skew = Store.dataAt(c) - d.optLong("now", Store.dataAt(c))
            val at = d.optLong("at", d.optLong("now")) + skew
            v.setTextViewText(R.id.updated, hhmm.format(Date(at)))

            energy(v, d.optJSONObject("energy"), skew)
            v.setViewVisibility(R.id.grid_label, if (w >= 290) View.VISIBLE else View.GONE)

            val rows = d.optJSONArray("rows")
            val rowsText = SpannableStringBuilder()
            if (rows != null && rows.length() > 0) {
                // розкладаємо «НАЗВА значення» по рядках, скільки влазить у ширину (моноширинний 12sp ≈ 7.3dp на знак)
                val perLine = maxOf(16, ((w - 24) / 7.3).toInt())
                var used = 0
                for (i in 0 until rows.length()) {
                    val r = rows.getJSONArray(i)
                    val len = r.getString(0).length + 1 + r.getString(1).length
                    if (used > 0 && used + 3 + len <= perLine) { rowsText.append("   "); used += 3 }
                    else if (used > 0) { rowsText.append("\n"); used = 0 }
                    add(rowsText, r.getString(0) + " ", LABEL)
                    add(rowsText, r.getString(1), ON)
                    used += len
                }
            }
            show(v, R.id.rows, rowsText, h >= 120)

            val heat = d.optJSONArray("heat")
            val heatText = SpannableStringBuilder()
            val maxHeat = if (h >= 190) 3 else 1
            if (heat != null) for (i in 0 until minOf(heat.length(), maxHeat)) {
                val t = heat.getJSONObject(i)
                if (heatText.isNotEmpty()) heatText.append("\n")
                add(heatText, t.optString("name").uppercase() + " ", LABEL)
                if (t.has("error")) { add(heatText, t.optString("error"), DIM); continue }
                if (!t.optBoolean("online", true)) { add(heatText, "офлайн", DIM); continue }
                if (!t.isNull("temp")) add(heatText, fmt(t.getDouble("temp")) + "°", ON)
                if (!t.isNull("set")) add(heatText, "→" + fmt(t.getDouble("set")) + "°", DIM)
                if (!t.isNull("hum")) add(heatText, " " + t.getInt("hum") + "%", DIM)
                add(heatText, if (t.optBoolean("heating")) "  ▲ГРІЄ" else "  ○", if (t.optBoolean("heating")) YELLOW else DIM)
                if (!t.isNull("today") && t.optString("today").isNotEmpty()) add(heatText, " · " + t.optString("today"), DIM)
            }
            show(v, R.id.heat, heatText, h >= 120)

            val dev = d.optJSONArray("devices")
            val devText = SpannableStringBuilder()
            if (dev != null) for (i in 0 until minOf(dev.length(), 4)) {
                val x = dev.getJSONObject(i)
                if (devText.isNotEmpty()) devText.append("\n")
                add(devText, x.optString("name").uppercase() + " ", LABEL)
                add(devText, x.optString("text").ifEmpty { "—" }, if (x.optBoolean("error")) DIM else ON)
            }
            show(v, R.id.devices, devText, h >= 190)

            // попередження: помилка новіша за дані, або дані давно не оновлювались
            val stale = System.currentTimeMillis() - Store.dataAt(c) > 40 * 60_000
            val warn = when {
                err.isNotEmpty() && Store.errorAt(c) > Store.dataAt(c) -> "⚠ $err · ${hhmm.format(Date(Store.errorAt(c)))}"
                stale -> "⚠ Дані від ${hhmm.format(Date(at))}"
                d.optInt("errors") > 0 -> "Частина хмар не відповіла — показано, що є"
                else -> ""
            }
            show(v, R.id.status, SpannableStringBuilder(warn), warn.isNotEmpty())
            mgr.updateAppWidget(id, v)
        }

        private fun energy(v: RemoteViews, e: JSONObject?, skew: Long) {
            if (e == null) {
                v.setTextViewText(R.id.soc, "--"); v.setTextViewText(R.id.batt, "інвертор: немає даних")
                v.setTextViewText(R.id.grid_chip, "—"); v.setViewVisibility(R.id.grid_timer, View.GONE)
                return
            }
            v.setTextViewText(R.id.soc, if (e.isNull("soc")) "--" else e.getInt("soc").toString())
            val b = StringBuilder()
            if (!e.isNull("battV")) b.append(fmt(e.getDouble("battV"))).append(" В")
            if (!e.isNull("battA")) {
                val a = e.getDouble("battA")
                if (Math.abs(a) >= 0.5) b.append(if (b.isEmpty()) "" else "  ").append(if (a > 0) "▲заряд " else "▼розряд ").append(fmt(Math.abs(a))).append(" А")
            }
            v.setTextViewText(R.id.batt, b)

            val g = e.optJSONObject("grid") ?: JSONObject()
            v.setViewVisibility(R.id.grid_timer, View.GONE)
            when (g.optString("state")) {
                "on" -> {
                    chip(v, "Є", R.drawable.chip_on, ON)
                    v.setTextViewText(R.id.grid_extra, if (g.isNull("volts")) "" else g.getInt("volts").toString() + " В")
                }
                "sched" -> {
                    chip(v, "РОЗКЛАД", R.drawable.chip_sched, DIM)
                    v.setTextViewText(R.id.grid_extra, if (g.isNull("until")) "вхід вимк." else "до " + g.getString("until"))
                }
                "outage" -> {
                    chip(v, if (g.optBoolean("approx")) "НЕМАЄ ≈" else "НЕМАЄ", R.drawable.chip_outage, Color.WHITE)
                    v.setTextViewText(R.id.grid_extra, "")
                    if (!g.isNull("since")) {
                        // таймер іде сам, без оновлень: відлік від початку відключення
                        val ago = System.currentTimeMillis() - (g.getLong("since") + skew)
                        v.setChronometer(R.id.grid_timer, SystemClock.elapsedRealtime() - maxOf(0L, ago), null, true)
                        v.setViewVisibility(R.id.grid_timer, View.VISIBLE)
                    }
                }
                else -> { chip(v, "—", R.drawable.chip_sched, DIM); v.setTextViewText(R.id.grid_extra, "") }
            }
        }

        private fun chip(v: RemoteViews, text: String, bg: Int, color: Int) {
            v.setTextViewText(R.id.grid_chip, text)
            v.setInt(R.id.grid_chip, "setBackgroundResource", bg)
            v.setTextColor(R.id.grid_chip, color)
        }

        private fun clicks(c: Context, v: RemoteViews) {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val refresh = Intent(c, HomeWidget::class.java).setAction(ACTION_REFRESH)
            v.setOnClickPendingIntent(R.id.btn_refresh, PendingIntent.getBroadcast(c, 1, refresh, flags))
            val settings = Intent(c, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.btn_settings, PendingIntent.getActivity(c, 2, settings, flags))
            // дотик до віджета — відкрити сам дашборд у браузері
            val url = Store.url(c)
            val open = if (url.isEmpty()) settings
                else Intent(Intent.ACTION_VIEW, Uri.parse(if (url.startsWith("http")) url else "https://$url")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 3, open, flags))
        }

        private fun show(v: RemoteViews, id: Int, text: CharSequence, visible: Boolean) {
            v.setTextViewText(id, text)
            v.setViewVisibility(id, if (visible && text.isNotEmpty()) View.VISIBLE else View.GONE)
        }

        private fun add(sb: SpannableStringBuilder, s: String, color: Int) {
            val start = sb.length
            sb.append(s)
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun fmt(x: Double): String = if (x == Math.floor(x)) x.toLong().toString() else String.format(Locale.US, "%.1f", x)
    }
}
