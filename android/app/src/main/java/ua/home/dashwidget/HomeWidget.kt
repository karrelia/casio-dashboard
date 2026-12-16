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
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Віджет «ДІМ»: мережа (є / за розкладом / немає + скільки триває), заряд АКБ, навантаження, СЕС,
 * спожито за добу, запас роботи, котел і пристрої Smart Life — з /api/widget дашборда.
 * Розмір написів підбирається під розмір віджета: що більший віджет, то більші цифри.
 * Вигляд — як дашборд у стилі «плоский» з кольором «синій».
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
        // палітра «синій» дашборда (стиль «плоский»): підписи — DIM, значення — ON
        private val ON = Color.parseColor("#70B8FF")
        private val DIM = Color.parseColor("#3A6A9A")
        private val LABEL = DIM
        private val YELLOW = Color.parseColor("#F5C518")
        private val hhmm = SimpleDateFormat("HH:mm", Locale.US)

        // Базові розміри шрифтів (dp) при масштабі k = 1 і висоти блоків, з яких рахується k
        private const val SOC = 56f
        private const val CHIP = 19f
        private const val EXTRA = 15f
        private const val TILE = 22f
        private const val HEAT = 19f
        private const val DEV = 16f
        private const val EM = 0.6f        // середня ширина знака (sans-serif, цифри й великі), частка розміру
        private const val SMALL = 0.62f    // підписи й одиниці виміру — дрібніше за цифри
        // Висоти (dp), виміряні на відмальованому віджеті: постійна частина + частина, що росте з k
        private const val FIXED = 44f      // смуга заголовка (32) + поля вмісту (12)
        private const val MAIN_H = 66f     // заряд і мережа
        private const val TILE_H = 40f     // текст картки (підпис + значення)
        private const val HEAT_H = HEAT * 1.38f
        private const val DEV_H = DEV * 1.3f
        private const val STATUS_H = 16f
        private const val KMIN = 0.7f

        fun renderAll(c: Context) {
            val mgr = AppWidgetManager.getInstance(c)
            mgr.getAppWidgetIds(ComponentName(c, HomeWidget::class.java)).forEach { render(c, mgr, it) }
        }

        fun render(c: Context, mgr: AppWidgetManager, id: Int) {
            val v = RemoteViews(c.packageName, R.layout.widget_home)
            val opts = mgr.getAppWidgetOptions(id)
            // у портреті реальна висота ≈ MAX_HEIGHT, ширина ≈ MIN_WIDTH (dp)
            val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).let { if (it <= 0) 200 else it }
            val w = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).let { if (it <= 0) 320 else it }
            clicks(c, v)

            val d = Store.data(c)
            val err = Store.error(c)
            v.setTextViewText(R.id.btn_refresh, if (Store.busy(c)) "…" else "↻")
            if (d == null) {
                v.setTextViewText(R.id.status, if (err.isNotEmpty()) "⚠ $err" else
                    "Відкрийте застосунок «Дім» і введіть адресу та пароль дашборда")
                v.setViewVisibility(R.id.status, View.VISIBLE)
                listOf(R.id.trow1, R.id.trow2, R.id.trow3, R.id.heat, R.id.devices).forEach { v.setViewVisibility(it, View.GONE) }
                mgr.updateAppWidget(id, v)
                return
            }
            // різниця між годинником сервера й телефона, щоб тривалість відключення була точна
            val skew = Store.dataAt(c) - d.optLong("now", Store.dataAt(c))
            val at = d.optLong("at", d.optLong("now")) + skew
            v.setTextViewText(R.id.updated, hhmm.format(Date(at)))
            val main = energy(v, d.optJSONObject("energy"), skew)

            // ── що показувати ──
            val rows = d.optJSONArray("rows")
            val tiles = (0 until minOf(rows?.length() ?: 0, 6)).map { rows!!.getJSONArray(it) }
            val heatArr = d.optJSONArray("heat")
            val heat = (0 until (heatArr?.length() ?: 0)).map { heatLine(heatArr!!.getJSONObject(it)) }
            val devArr = d.optJSONArray("devices")
            val devs = (0 until (devArr?.length() ?: 0)).map { devLine(devArr!!.getJSONObject(it)) }
            val warn = warning(c, d, err, at)

            // ── масштаб k: усе видиме має заповнити висоту віджета, але влазити в ширину ──
            var nHeat = minOf(heat.size, 3)
            var nDev = minOf(devs.size, 4)
            var tileRows = (tiles.size + 1) / 2
            fun kh(): Float {
                val fixed = FIXED + 15f * tileRows + (if (nHeat > 0) 8f else 0f) + (if (nDev > 0) 6f else 0f) + (if (warn.isNotEmpty()) 4f else 0f)
                val grow = MAIN_H + tileRows * TILE_H + nHeat * HEAT_H + nDev * DEV_H + (if (warn.isNotEmpty()) STATUS_H else 0f)
                return (h - fixed) / grow
            }
            // місця мало — ховаємо від найменш важливого: пристрої, котли, другий і перший ряд плиток
            while (kh() < KMIN && nDev > 0) nDev--
            while (kh() < KMIN && nHeat > 0) nHeat--
            while (kh() < KMIN && tileRows > 0) tileRows--
            val avail = w - 28f // поля віджета
            val withLabel = avail / main.width(minOf(kh(), 1.6f), true) >= 1f
            var k = minOf(kh(), avail / main.width(1f, withLabel))
            k = k.coerceIn(0.66f, 2.2f)
            v.setViewVisibility(R.id.grid_label, if (withLabel) View.VISIBLE else View.GONE)

            val small = minOf(k, 1.3f)
            size(v, R.id.title, 12f * small); size(v, R.id.updated, 12f * small)
            size(v, R.id.soc, SOC * k); size(v, R.id.pct, 18f * k); size(v, R.id.akb, 11f * k)
            size(v, R.id.grid_label, 12f * k)
            size(v, R.id.grid_chip, CHIP * k); size(v, R.id.grid_timer, CHIP * k)
            size(v, R.id.grid_extra, EXTRA * k); size(v, R.id.batt, EXTRA * k)

            // плитки 2 × 3: підпис дрібно зверху, значення велике (одиниці — менші за цифри)
            val tileW = avail / 2f - 8f
            val tileSize = minOf(TILE * k, tiles.minOfOrNull { tileW / (units(it.getString(1)) * EM) } ?: TILE * k)
            val tileIds = listOf(R.id.tile1, R.id.tile2, R.id.tile3, R.id.tile4, R.id.tile5, R.id.tile6)
            val rowIds = listOf(R.id.trow1, R.id.trow2, R.id.trow3)
            for (i in tileIds.indices) {
                if (i < tiles.size && i < tileRows * 2) {
                    val sb = SpannableStringBuilder()
                    add(sb, tiles[i].getString(0) + "\n", LABEL, 0.55f) // перенос теж дрібний, інакше рядок підпису високий
                    value(sb, tiles[i].getString(1), ON)
                    v.setTextViewText(tileIds[i], sb)
                    size(v, tileIds[i], tileSize)
                    v.setViewVisibility(tileIds[i], View.VISIBLE)
                } else v.setViewVisibility(tileIds[i], if (i < tileRows * 2) View.INVISIBLE else View.GONE)
            }
            for (r in rowIds.indices) v.setViewVisibility(rowIds[r], if (r < tileRows) View.VISIBLE else View.GONE)

            block(v, R.id.heat, heat.take(nHeat), HEAT * k, avail)
            block(v, R.id.devices, devs.take(nDev), DEV * k, avail)
            v.setTextViewText(R.id.status, warn)
            size(v, R.id.status, 12f * minOf(k, 1.2f))
            v.setViewVisibility(R.id.status, if (warn.isNotEmpty()) View.VISIBLE else View.GONE)
            mgr.updateAppWidget(id, v)
        }

        /** Головний рядок (заряд + мережа + АКБ): ширина в dp при масштабі k. */
        private class Main(val soc: String, val chip: String, val extra: String, val batt: String) {
            fun width(k: Float, label: Boolean): Float {
                val left = soc.length * EM * SOC * k + 22f * k + 14f
                val grid = (if (label) 7 * EM * 12f * k else 0f) + chip.length * 0.7f * CHIP * k + 10f + 6f + units(extra) * EM * EXTRA * k
                val batt = batt.length * EM * EXTRA * k
                return left + maxOf(grid, batt)
            }
        }

        /** Ширина рядка в «знаках»: букви (підписи, одиниці) показуються дрібніше. */
        private fun units(s: CharSequence): Float =
            s.fold(0f) { a, ch -> a + if (Character.isLetter(ch) || ch == '·') SMALL else 1f }

        private fun warning(c: Context, d: JSONObject, err: String, at: Long): String {
            val stale = System.currentTimeMillis() - Store.dataAt(c) > 40 * 60_000
            return when {
                err.isNotEmpty() && Store.errorAt(c) > Store.dataAt(c) -> "⚠ $err · ${hhmm.format(Date(Store.errorAt(c)))}"
                stale -> "⚠ Дані від ${hhmm.format(Date(at))}"
                d.optInt("errors") > 0 -> "Частина хмар не відповіла — показано, що є"
                else -> ""
            }
        }

        private fun heatLine(t: JSONObject): SpannableStringBuilder {
            val sb = SpannableStringBuilder()
            add(sb, t.optString("name").uppercase() + " ", LABEL, SMALL)
            when {
                t.has("error") -> add(sb, t.optString("error"), DIM, SMALL)
                !t.optBoolean("online", true) -> add(sb, "офлайн", DIM, SMALL)
                else -> {
                    if (!t.isNull("temp")) add(sb, fmt(t.getDouble("temp")) + "°", ON)
                    if (!t.isNull("set")) add(sb, "→" + fmt(t.getDouble("set")) + "°", DIM)
                    if (!t.isNull("hum")) add(sb, " " + t.getInt("hum") + "%", DIM)
                    if (t.optBoolean("heating")) add(sb, " ▲ГРІЄ", YELLOW, SMALL) else add(sb, " ○", DIM)
                    if (!t.isNull("today") && t.optString("today").isNotEmpty()) add(sb, " · " + t.optString("today"), DIM)
                }
            }
            return sb
        }

        private fun devLine(x: JSONObject): SpannableStringBuilder {
            val sb = SpannableStringBuilder()
            add(sb, x.optString("name").uppercase() + " ", LABEL, SMALL)
            value(sb, x.optString("text").ifEmpty { "—" }, if (x.optBoolean("error")) DIM else ON)
            return sb
        }

        /** Кілька рядків одним TextView; розмір — не більший, ніж влазить у ширину без переносу. */
        private fun block(v: RemoteViews, id: Int, lines: List<SpannableStringBuilder>, target: Float, avail: Float) {
            if (lines.isEmpty()) { v.setViewVisibility(id, View.GONE); return }
            val sb = SpannableStringBuilder()
            lines.forEachIndexed { i, l -> if (i > 0) sb.append("\n"); sb.append(l) }
            val widest = lines.maxOf { units(it) }
            size(v, id, minOf(target, avail / (widest * EM)))
            v.setTextViewText(id, sb)
            v.setViewVisibility(id, View.VISIBLE)
        }

        private fun size(v: RemoteViews, id: Int, dp: Float) = v.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp)

        private fun energy(v: RemoteViews, e: JSONObject?, skew: Long): Main {
            v.setViewVisibility(R.id.grid_timer, View.GONE)
            if (e == null) {
                v.setTextViewText(R.id.soc, "--"); v.setTextViewText(R.id.batt, "інвертор: немає даних")
                chip(v, "—", R.drawable.chip_sched, DIM); v.setTextViewText(R.id.grid_extra, "")
                return Main("--", "—", "", "інвертор: немає даних")
            }
            val soc = if (e.isNull("soc")) "--" else e.getInt("soc").toString()
            v.setTextViewText(R.id.soc, soc)
            val b = StringBuilder()
            if (!e.isNull("battV")) b.append(fmt(e.getDouble("battV"))).append(" В")
            if (!e.isNull("battA")) {
                val a = e.getDouble("battA")
                if (Math.abs(a) >= 0.5) b.append(if (b.isEmpty()) "" else "  ").append(if (a > 0) "▲" else "▼").append(fmt(Math.abs(a))).append(" А")
            }
            v.setTextViewText(R.id.batt, b)

            val g = e.optJSONObject("grid") ?: JSONObject()
            var chipText = "—"
            var extra = ""
            var width = ""
            when (g.optString("state")) {
                "on" -> {
                    chipText = "Є"; chip(v, chipText, R.drawable.chip_on, ON)
                    extra = if (g.isNull("volts")) "" else g.getInt("volts").toString() + " В"
                }
                "sched" -> {
                    chipText = "РОЗКЛАД"; chip(v, chipText, R.drawable.chip_sched, ON)
                    extra = if (g.isNull("until")) "вимк." else "до " + g.getString("until")
                }
                "outage" -> {
                    chipText = if (g.optBoolean("approx")) "НЕМАЄ ≈" else "НЕМАЄ"
                    chip(v, chipText, R.drawable.chip_outage, Color.WHITE)
                    if (!g.isNull("since")) {
                        // таймер іде сам, без оновлень: відлік від початку відключення
                        val ago = System.currentTimeMillis() - (g.getLong("since") + skew)
                        v.setChronometer(R.id.grid_timer, SystemClock.elapsedRealtime() - maxOf(0L, ago), null, true)
                        v.setViewVisibility(R.id.grid_timer, View.VISIBLE)
                        width = "00:00:00" // таймер займає стільки ж
                    }
                }
                else -> chip(v, chipText, R.drawable.chip_sched, DIM)
            }
            v.setTextViewText(R.id.grid_extra, extra)
            return Main(soc, chipText, if (width.isNotEmpty()) width else extra, b.toString())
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

        private fun add(sb: SpannableStringBuilder, s: String, color: Int, rel: Float = 1f) {
            val start = sb.length
            sb.append(s)
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (rel != 1f) sb.setSpan(RelativeSizeSpan(rel), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            // підписи (тьмяні) — напівжирним, як на дашборді
            if (color == LABEL) sb.setSpan(TypefaceSpan("sans-serif-medium"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        /** Значення: цифри великі, букви (одиниці виміру) — дрібніше. */
        private fun value(sb: SpannableStringBuilder, s: String, color: Int) {
            var i = 0
            while (i < s.length) {
                val small = Character.isLetter(s[i]) || s[i] == '·'
                var j = i
                while (j < s.length && (Character.isLetter(s[j]) || s[j] == '·') == small) j++
                add(sb, s.substring(i, j), color, if (small) SMALL else 1f)
                i = j
            }
        }

        private fun fmt(x: Double): String = if (x == Math.floor(x)) x.toLong().toString() else String.format(Locale.US, "%.1f", x)
    }
}
