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
 * Віджет «ДІМ»: повітряна тривога (смуга згори, як банер на дашборді), мережа (є / за розкладом / немає + скільки триває), заряд АКБ, навантаження, СЕС,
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
        private const val FIXED = 48f      // смуга заголовка (32) + поля вмісту (12) + запас
        private const val MAIN_H = 66f     // заряд і мережа
        private const val TILE_H = 40f     // текст картки (підпис + значення)
        private const val HEAT_H = HEAT * 1.38f
        private const val HEAT_LBL = HEAT * 0.75f  // рядок підпису картки температури
        private const val DEV_H = DEV * 1.3f
        private const val STATUS_H = 16f
        private const val KMIN = 0.7f
        private const val LIST_MAX = 40f   // найбільший шрифт значень у списку
        private const val LIST_LBL = 0.5f  // підпис у списку — частка шрифту значення
        // смуга тривоги: заголовок із таймером і рядок про ціль
        private const val ALERT = 20f
        private const val ALERT_SUB = 14f
        /** Ширина звичайного тексту в частках розміру шрифту (виміряно на sans-serif-medium). */
        private fun tw(s: String): Float = s.fold(0f) { a, ch -> a + when {
            ch == ' ' || ch == '·' -> 0.24f
            Character.isUpperCase(ch) -> 0.58f
            Character.isDigit(ch) -> 0.5f
            else -> 0.44f
        } } * 1.2f // виміряно на рендері: так рядок точно не переноситься
        private const val ALERT_FIX = 14f  // відступи й поля смуги
        private const val ALERT_H = ALERT * 1.3f
        private const val ALERT_SUB_H = ALERT_SUB * 1.3f
        private val INK = Color.parseColor("#0A1020") // темний текст на жовтому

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
            val nTherm = heatArr?.length() ?: 0
            // один термостат — без назви кімнати; кілька — з назвами
            val heat = (0 until nTherm).map { heatLine(heatArr!!.getJSONObject(it), nTherm > 1) }
            val devArr = d.optJSONArray("devices")
            val devs = (0 until (devArr?.length() ?: 0)).map { devLine(devArr!!.getJSONObject(it)) }
            val warn = warning(c, d, err, at)
            var al = alertOf(c)

            // ── масштаб k: усе видиме має заповнити висоту віджета, але влазити в ширину ──
            var nHeat = minOf(heat.size, 3)
            var nDev = minOf(devs.size, 4)
            var tileRows = (tiles.size + 1) / 2
            fun fixedH() = FIXED + (if (al != null) ALERT_FIX else 0f) + 15f * tileRows + (if (nHeat > 0) 19f else 0f) + (if (nDev > 0) 6f else 0f) + (if (warn.isNotEmpty()) 4f else 0f)
            fun growH() = MAIN_H + (al?.let { ALERT_H + if (it.sub.isNotEmpty()) ALERT_SUB_H else 0f } ?: 0f) + tileRows * TILE_H + (if (nHeat > 0) HEAT_LBL else 0f) + nHeat * HEAT_H + nDev * DEV_H + (if (warn.isNotEmpty()) STATUS_H else 0f)
            fun kh() = (h - fixedH()) / growH()
            // місця мало — ховаємо від найменш важливого: пристрої, котли, другий і перший ряд плиток
            // (тривогу не ховаємо ніколи)
            while (kh() < KMIN && nDev > 0) nDev--
            while (kh() < KMIN && nHeat > 0) nHeat--
            while (kh() < KMIN && tileRows > 0) tileRows--
            // зовсім тісно (малий віджет під час тривоги): смуга в один рядок
            al?.let { if (kh() < KMIN && it.sub.isNotEmpty()) al = it.short() }
            val avail = w - 28f // поля віджета
            val withLabel = avail / main.width(minOf(kh(), 1.6f), true) >= 1f
            var k = minOf(kh(), avail / main.width(1f, withLabel))
            k = k.coerceIn(if (al != null) 0.55f else 0.66f, 2.2f)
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

            // ── вільна висота ── цифри вперлися в ширину, а висоти ще вдосталь (високий віджет):
            // показники — списком на всю ширину з більшим шрифтом; решту місця ділять картки (вага 1 у розмітці)
            var used = fixedH() + growH() * k
            // подробиці (лише коли є місце, не стискаючи плиток): спершу тривога, потім температура
            var det: AlertDetail? = null
            al?.let { a ->
                // назви населених пунктів біля цілей — лише якщо рядки від них не дрібнішають
                val dd = alertDetail(a, (avail - 18f) / (ALERT_SUB * k))
                val extra = (dd.count - (if (a.sub.isNotEmpty()) 1f else 0f)) * ALERT_SUB_H * k
                if (used + extra <= h) { det = dd; used += extra }
            }
            var hd: HeatDetail? = null
            var heatBig = 0f
            val heatInfo = 13f * minOf(k, 1.2f)
            if (nTherm == 1 && nHeat == 1) {
                val x = heatDetail(heatArr!!.getJSONObject(0))
                val big = minOf(56f, (avail - 34f - x.widest * 0.55f * heatInfo) / (x.big.length * 0.58f))
                val detH = 16f + maxOf(big * 1.2f, x.lines * heatInfo * 1.38f)
                val compactH = (HEAT_LBL + HEAT_H) * k
                if (big >= HEAT * k * 1.3f && used + detH - compactH <= h) { hd = x; heatBig = big; used += detH - compactH }
            }
            val inner = avail - 24f - 10f // поля картки й проміжок між підписом і значенням
            val gridH = tileRows * (TILE_H * k + 15f)
            // шрифт списку: не ширший за картку і щоб усі рядки влізли у висоту
            val byH = if (tiles.isEmpty()) 0f else ((h - used + gridH) / tiles.size - 15f) / 1.25f
            val listSize = minOf(LIST_MAX, byH, tiles.minOfOrNull { inner / (EM * (it.getString(0).length * LIST_LBL + units(it.getString(1)))) } ?: 0f)
            val listH = tiles.size * (listSize * 1.25f + 15f)
            val list = tiles.isNotEmpty() && tileRows == (tiles.size + 1) / 2 && listSize >= tileSize && used - gridH + listH <= h
            if (list) used += listH - gridH
            // що лишилось — частково на більший шрифт температури (у межах ширини)
            val spare = maxOf(0f, h - used)
            val heatSize = if (nHeat > 0 && hd == null) minOf(LIST_MAX, HEAT * k + spare * 0.5f / (nHeat * 1.38f + 0.75f)) else HEAT * k
            val listIds = listOf(R.id.lrow1, R.id.lrow2, R.id.lrow3, R.id.lrow4, R.id.lrow5, R.id.lrow6)
            val labIds = listOf(R.id.llab1, R.id.llab2, R.id.llab3, R.id.llab4, R.id.llab5, R.id.llab6)
            val valIds = listOf(R.id.lval1, R.id.lval2, R.id.lval3, R.id.lval4, R.id.lval5, R.id.lval6)
            for (i in listIds.indices) {
                if (list && i < tiles.size) {
                    v.setTextViewText(labIds[i], tiles[i].getString(0))
                    size(v, labIds[i], maxOf(11f, listSize * LIST_LBL))
                    val sb = SpannableStringBuilder()
                    value(sb, tiles[i].getString(1), ON)
                    v.setTextViewText(valIds[i], sb)
                    size(v, valIds[i], listSize)
                    v.setViewVisibility(listIds[i], View.VISIBLE)
                } else v.setViewVisibility(listIds[i], View.GONE)
            }
            if (list) tileRows = 0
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

            alert(c, v, al, k, avail, det)
            val hdd = hd
            if (hdd != null) {
                v.setTextViewText(R.id.heat_text, SpannableStringBuilder().also { add(it, "ТЕМПЕРАТУРА В ПОМЕШКАННІ", LABEL) })
                size(v, R.id.heat_text, 12f * minOf(k, 1.2f))
                v.setViewVisibility(R.id.heat_text, View.VISIBLE)
                v.setTextViewText(R.id.heat_big, hdd.big)
                size(v, R.id.heat_big, heatBig)
                v.setTextViewText(R.id.heat_info, hdd.info)
                size(v, R.id.heat_info, heatInfo)
                v.setViewVisibility(R.id.heat_row, View.VISIBLE)
                v.setViewVisibility(R.id.heat, View.VISIBLE)
            } else {
                v.setViewVisibility(R.id.heat_row, View.GONE)
                block(v, R.id.heat_text, heat.take(nHeat), heatSize, avail - 16f, "ТЕМПЕРАТУРА В ПОМЕШКАННІ")
                v.setViewVisibility(R.id.heat, if (nHeat > 0) View.VISIBLE else View.GONE)
            }
            block(v, R.id.devices, devs.take(nDev), DEV * k, avail)
            v.setTextViewText(R.id.status, warn)
            size(v, R.id.status, 12f * minOf(k, 1.2f))
            v.setViewVisibility(R.id.status, if (warn.isNotEmpty()) View.VISIBLE else View.GONE)
            mgr.updateAppWidget(id, v)
        }

        /** Що показати про тривогу: смугу (Alert) або null — тоді коротко в заголовку. */
        private class Alert(val bg: Int, val fg: Int, val title: String, val since: Long?, val sinceText: String, val sub: String,
                            val src: JSONObject, val got: Long, val stale: Boolean) {
            /** Без другого рядка; для цілі без тривоги — відстань переходить у заголовок. */
            fun short() = if (since == null && sinceText.isEmpty()) Alert(bg, fg, "$title $sub".substringBefore(" · "), null, "", "", src, got, stale)
                          else Alert(bg, fg, title, since, sinceText, "", src, got, stale)
        }

        /** Подробиці для смуги, коли віджет високий: заголовок з рівнем, район, до 3 цілей, підсумок. */
        private class AlertDetail(val title: String, val lines: List<String>, val foot: String) {
            val count get() = lines.size + (if (foot.isNotEmpty()) 0.85f else 0f)
        }

        /** [maxW] — ширина смуги в частках розміру шрифту (див. tw). */
        private fun alertDetail(al: Alert, maxW: Float): AlertDetail {
            val a = al.src
            val th = a.optJSONObject("threats")
            val list = if (al.stale) null else th?.optJSONArray("list")
            val n = list?.length() ?: 0
            val lines = ArrayList<String>()
            val title: String
            if (a.optBoolean("active")) {
                val lvl = a.optString("level")
                title = when (lvl) { "red" -> "⚠ ЧЕРВОНА ТРИВОГА"; "yellow" -> "⚠ ЖОВТА ТРИВОГА"; else -> "⚠ ПОВІТРЯНА ТРИВОГА" }
                lines.add(shortPlace(a.optString("place")) + when (lvl) { "red" -> " · ракети, в укриття"; "yellow" -> " · загроза дронів"; else -> "" })
            } else {
                title = if (n > 1) "⚠ ЦІЛІ ПОРУЧ" else "⚠ ЦІЛЬ ПОРУЧ"
                lines.add("офіційної тривоги немає")
            }
            if (al.stale) lines.add("дані від " + hhmm.format(Date(al.got)))
            for (i in 0 until minOf(n, 3)) lines.add(threatFull(list!!.getJSONObject(i), maxW))
            val watch = th?.optInt("watch", 60) ?: 60
            val radius = th?.optInt("radius", 20) ?: 20
            val src = a.optString("source").substringBefore('.').uppercase()
            val foot = when {
                al.stale -> ""
                n == 0 -> "цілей у радіусі $watch км немає" + (if (src.isNotEmpty()) " · $src" else "")
                else -> "у радіусі $watch км: ${if (n >= 5) "5+" else n.toString()} ${plural(n, "ціль", "цілі", "цілей")} · ближче $radius км: ${th?.optInt("close") ?: 0}" +
                    (if (src.isNotEmpty()) " · $src" else "")
            }
            return AlertDetail(title, lines, foot)
        }

        /** Ціль повністю: «БпЛА ×2 · 31 км ПН-СХ · курсом на нас · Гадяч». */
        private fun threatFull(t: JSONObject, maxW: Float): String {
            val s = threatText(t, true)
            val place = t.optString("place")
            // назва місця — лише якщо рядок від неї не вийде за ширину смуги
            return if (place.isNotEmpty() && !t.optBoolean("dest") && tw("$s · $place") <= maxW) "$s · $place" else s
        }

        private fun plural(n: Int, one: String, few: String, many: String): String {
            val m10 = n % 10; val m100 = n % 100
            return if (m10 == 1 && m100 != 11) one else if (m10 in 2..4 && m100 !in 12..14) few else many
        }

        private const val STALE = 20 * 60_000L

        private fun alertOf(c: Context): Alert? {
            val a = Store.alert(c) ?: return null
            val got = Store.alertAt(c)
            val stale = System.currentTimeMillis() - got > STALE
            val skew = got - a.optLong("now", got)
            val th = a.optJSONObject("threats")
            val t0 = if (stale) null else th?.optJSONArray("list")?.optJSONObject(0)
            if (a.optBoolean("active")) {
                val lvl = a.optString("level")
                val yellow = lvl == "yellow"
                val since = if (a.isNull("since") || !a.has("since")) null else a.getLong("since") + skew
                val sub = when {
                    stale -> "дані від " + hhmm.format(Date(got))
                    t0 != null -> threatText(t0, true)
                    lvl == "red" -> "ЧЕРВОНА · В УКРИТТЯ"
                    yellow -> "ЖОВТА · ДРОНИ"
                    else -> shortPlace(a.optString("place"))
                }
                return Alert(if (yellow) R.drawable.alert_yellow else R.drawable.alert_red, if (yellow) INK else Color.WHITE,
                    "⚠ ТРИВОГА", since, if (since != null) "з " + hhmm.format(Date(since)) else "", sub, a, got, stale)
            }
            if (t0 == null) return null
            // офіційної тривоги немає, але ціль у межах THREAT_WATCH_KM; ближче THREAT_RADIUS_KM — жовта заливка
            val danger = th.optBoolean("danger")
            return Alert(if (danger) R.drawable.alert_yellow else R.drawable.card, if (danger) INK else YELLOW,
                "⚠ " + t0.optString("label", "ЦІЛЬ") + (if (t0.optInt("count") > 1) " ×" + t0.optInt("count") else ""),
                null, "", threatText(t0, false), a, got, stale)
        }

        /** Ціль коротко: «БпЛА ×2 · 12 км ПН-СХ · курсом на нас» (без назви — якщо вона вже в заголовку). */
        private fun threatText(t: JSONObject, withLabel: Boolean): String {
            val sb = StringBuilder()
            if (withLabel) sb.append(t.optString("label", "ЦІЛЬ")).append(if (t.optInt("count") > 1) " ×" + t.optInt("count") else "").append(" · ")
            if (t.optBoolean("dest") && t.optString("place").isNotEmpty()) sb.append("курсом на ").append(t.optString("place").uppercase())
            else {
                sb.append(if (t.optBoolean("approx")) "~" else "").append(t.optInt("km")).append(" км ").append(t.optString("dir"))
                if (t.optBoolean("toward")) sb.append(" · курсом на нас")
            }
            return sb.toString()
        }

        private fun shortPlace(s: String) = s.replace(" область", " обл.").replace(" район", " р-н").uppercase()

        /** Немає світла (справжнє відключення) — тривалість оновлювати частіше. */
        fun outage(c: Context): Boolean =
            Store.data(c)?.optJSONObject("energy")?.optJSONObject("grid")?.optString("state") == "outage"

        /** Тривога або ціль поруч — тоді перевіряти частіше (AlertWorker). */
        fun alertHot(c: Context): Boolean {
            val a = Store.alert(c) ?: return false
            val list = a.optJSONObject("threats")?.optJSONArray("list")
            return a.optBoolean("active") || (list != null && list.length() > 0)
        }

        private fun alert(c: Context, v: RemoteViews, al: Alert?, k: Float, avail: Float, det: AlertDetail? = null) {
            header(c, v, al != null)
            if (al == null) { v.setViewVisibility(R.id.alert, View.GONE); return }
            v.setViewVisibility(R.id.alert, View.VISIBLE)
            v.setInt(R.id.alert, "setBackgroundResource", al.bg)
            listOf(R.id.alert_title, R.id.alert_timer, R.id.alert_since, R.id.alert_sub).forEach { v.setTextColor(it, al.fg) }
            v.setTextViewText(R.id.alert_title, det?.title ?: al.title)
            if (al.since != null) {
                val sb = SpannableStringBuilder(); value(sb, dur(System.currentTimeMillis() - al.since), al.fg)
                v.setTextViewText(R.id.alert_timer, sb)
                v.setViewVisibility(R.id.alert_timer, View.VISIBLE)
            } else v.setViewVisibility(R.id.alert_timer, View.GONE)
            v.setTextViewText(R.id.alert_since, al.sinceText)
            v.setViewVisibility(R.id.alert_since, if (al.sinceText.isNotEmpty()) View.VISIBLE else View.GONE)
            if (det != null) {
                // кілька рядків: район і рівень, цілі, дрібніше — підсумок
                val sb = SpannableStringBuilder()
                det.lines.forEachIndexed { i, l -> if (i > 0) sb.append("\n"); sb.append(l) }
                if (det.foot.isNotEmpty()) {
                    val st = sb.length
                    sb.append("\n").append(det.foot)
                    sb.setSpan(RelativeSizeSpan(0.82f), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(TypefaceSpan("sans-serif"), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                v.setTextViewText(R.id.alert_sub, sb)
                v.setViewVisibility(R.id.alert_sub, View.VISIBLE)
            } else {
                v.setTextViewText(R.id.alert_sub, al.sub)
                v.setViewVisibility(R.id.alert_sub, if (al.sub.isNotEmpty()) View.VISIBLE else View.GONE)
            }
            // ширина смуги: заголовок + таймер (до 0:00:00) + «з 14:05» дрібніше
            val inner = avail - 18f
            val line = units(det?.title ?: al.title) + (if (al.since != null) units(dur(System.currentTimeMillis() - al.since)) + 1.2f else 0f) + (if (al.sinceText.isNotEmpty()) units(al.sinceText) * 0.65f + 1f else 0f)
            val big = minOf(ALERT * k, inner / (line * 0.68f)) // великі літери напівжирним — ширші за середні
            listOf(R.id.alert_title, R.id.alert_timer).forEach { size(v, it, big) }
            size(v, R.id.alert_since, big * 0.65f)
            val widest = det?.let { d -> maxOf(d.lines.maxOfOrNull { tw(it) } ?: 1f, tw(d.foot) * 0.82f) } ?: (al.sub.length * EM)
            size(v, R.id.alert_sub, minOf(ALERT_SUB * k, inner / maxOf(1f, widest)))
        }

        /** Без смуги — стан тривоги коротко в заголовку: «○ ТРИВОГИ НЕМАЄ», «◐ ТРИВОГА ПОРУЧ», «✓ ВІДБІЙ 14:52». */
        private fun header(c: Context, v: RemoteViews, strip: Boolean) {
            val a = Store.alert(c)
            val fresh = a != null && System.currentTimeMillis() - Store.alertAt(c) <= STALE
            val clear = Store.clearAt(c)
            var text = if (strip) dateText() else "■ ДІМ"
            var color = DIM
            if (!strip && fresh) {
                val partial = a!!.optJSONArray("partial")
                when {
                    clear > 0 && System.currentTimeMillis() - clear < 15 * 60_000 -> { text = "✓ ВІДБІЙ " + hhmm.format(Date(clear)); color = ON }
                    partial != null && partial.length() > 0 -> { text = "◐ ТРИВОГА ПОРУЧ"; color = YELLOW }
                    else -> text = "○ ТРИВОГИ НЕМАЄ"
                }
            }
            v.setTextViewText(R.id.title, text)
            v.setTextColor(R.id.title, color)
        }

        private val DOW = arrayOf("НД", "ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ")
        private val MON = arrayOf("СІЧНЯ", "ЛЮТОГО", "БЕРЕЗНЯ", "КВІТНЯ", "ТРАВНЯ", "ЧЕРВНЯ", "ЛИПНЯ", "СЕРПНЯ", "ВЕРЕСНЯ", "ЖОВТНЯ", "ЛИСТОПАДА", "ГРУДНЯ")
        /** «СР, 16 ГРУДНЯ» — у заголовку, коли стан тривоги вже видно на смузі. */
        private fun dateText(): String {
            val cal = java.util.Calendar.getInstance()
            return DOW[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1] + ", " + cal.get(java.util.Calendar.DAY_OF_MONTH) + " " + MON[cal.get(java.util.Calendar.MONTH)]
        }

        /** Термостат докладно: велика температура і праворуч «задано / вологість / котел / за добу». */
        private class HeatDetail(val big: String, val info: SpannableStringBuilder, val lines: Int, val widest: Int)

        private fun heatDetail(t: JSONObject): HeatDetail {
            val sb = SpannableStringBuilder()
            val rows = ArrayList<String>()
            fun row(label: String, value: String, color: Int = ON) {
                if (sb.isNotEmpty()) sb.append("\n")
                add(sb, "$label ", LABEL, 0.85f); add(sb, value, color)
                rows.add("$label $value")
            }
            if (t.has("error")) { row("термостат:", t.optString("error")); return HeatDetail("--", sb, 1, rows[0].length) }
            if (!t.optBoolean("online", true)) { row("термостат", "офлайн", DIM); return HeatDetail("--", sb, 1, rows[0].length) }
            if (!t.isNull("set")) row("задано", fmt(t.getDouble("set")) + "°")
            if (!t.isNull("hum")) row("вологість", t.getInt("hum").toString() + "%")
            if (t.optBoolean("heating")) row("котел", "▲ ГРІЄ", YELLOW) else row("котел", "не гріє")
            val today = t.optString("today")
            if (!t.isNull("today") && today.contains(':')) {
                val hh = today.substringBefore(':').toIntOrNull() ?: 0
                val mm = today.substringAfter(':').toIntOrNull() ?: 0
                row("за добу", if (hh > 0) "$hh год ${String.format(Locale.US, "%02d", mm)} хв" else "$mm хв")
            }
            val big = if (t.isNull("temp")) "--" else fmt(t.getDouble("temp")) + "°"
            return HeatDetail(big, sb, rows.size, rows.maxOf { it.length })
        }

        /** Головний рядок (заряд + мережа + АКБ): ширина в dp при масштабі k. */
        private class Main(val soc: String, val chip: String, val extra: String, val batt: String, val extraSize: Float = EXTRA) {
            fun width(k: Float, label: Boolean): Float {
                val left = soc.length * EM * SOC * k + 22f * k + 14f
                val grid = (if (label) 7 * EM * 12f * k else 0f) + chip.length * 0.7f * CHIP * k + 10f + 6f + units(extra) * EM * extraSize * k
                val batt = batt.length * EM * EXTRA * k
                return left + maxOf(grid, batt)
            }
        }

        /**
         * Тривалість текстом: «3 хв», «1 год 05 хв». Не Chronometer: деякі оболонки (Xiaomi) рахують його
         * за іншим годинником, ніж Android, і показують дурниці на кшталт «-239:18:46».
         */
        fun dur(ms: Long): String {
            val m = maxOf(0L, ms) / 60_000
            return if (m < 60) "$m хв" else "${m / 60} год ${String.format(Locale.US, "%02d", m % 60)} хв"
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

        private fun heatLine(t: JSONObject, named: Boolean): SpannableStringBuilder {
            val sb = SpannableStringBuilder()
            if (named) add(sb, t.optString("name").uppercase() + " ", LABEL, SMALL)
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
        private fun block(v: RemoteViews, id: Int, lines: List<SpannableStringBuilder>, target: Float, avail: Float, title: String = "") {
            if (lines.isEmpty()) { v.setViewVisibility(id, View.GONE); return }
            val sb = SpannableStringBuilder()
            if (title.isNotEmpty()) add(sb, title + "\n", LABEL, 0.55f) // підпис картки, як у плитках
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
                        // тривалість текстом; віджет перемальовується щокілька хвилин (AlertWorker)
                        val t = dur(System.currentTimeMillis() - (g.getLong("since") + skew))
                        val sb = SpannableStringBuilder(); value(sb, t, ON)
                        v.setTextViewText(R.id.grid_timer, sb)
                        v.setViewVisibility(R.id.grid_timer, View.VISIBLE)
                        width = t
                    }
                }
                else -> chip(v, chipText, R.drawable.chip_sched, DIM)
            }
            v.setTextViewText(R.id.grid_extra, extra)
            // тривалість відключення — шрифтом чипа (CHIP), решта — EXTRA
            return if (width.isNotEmpty()) Main(soc, chipText, width, b.toString(), CHIP) else Main(soc, chipText, extra, b.toString())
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
