package ua.home.dashwatch

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Палітра «синій» дашборда; тло чорне — на OLED годинника воно не світиться. */
object C {
    val ON = Color.parseColor("#70B8FF")
    val DIM = Color.parseColor("#5C8FC2") // світліший за дашборд: на вулиці дрібні підписи мають читатися
    val TRACK = Color.parseColor("#14283F")
    val RED = Color.parseColor("#E5302A")
    val YELLOW = Color.parseColor("#F5C518")
    val INK = Color.parseColor("#0A1020")
}

fun hhmm(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
fun dur(ms: Long): String {
    val m = maxOf(0, ms / 60_000)
    return if (m < 60) "$m хв" else "${m / 60} год" + (if (m < 1440 && m % 60 > 0) " ${m % 60} хв" else "")
}
fun num(x: Double): String = if (x == Math.floor(x)) x.toLong().toString() else String.format(Locale.US, "%.1f", x)
fun JSONObject.dbl(k: String): Double? = if (isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
fun JSONObject.lng(k: String): Long? = if (isNull(k)) null else optLong(k)
fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
fun JSONArray?.objs(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** Мережа: стан, колір і короткий напис. */
class Grid(val state: String, val text: String)

/** Дані про дім (/api/widget) у вигляді, готовому до показу. */
class Home(c: Context) {
    private val d: JSONObject? = Store.json(c, Store.HOME)
    private val got: Long = Store.at(c, Store.HOME)
    /** Різниця годинників сервера й пристрою — щоб тривалість відключення була точна. */
    private val skew: Long = got - (d?.lng("now") ?: got)
    val has = d != null
    val at: Long = (d?.lng("at") ?: d?.lng("now") ?: 0L) + skew
    val stale = has && System.currentTimeMillis() - at > 30 * 60_000
    private val e = d?.optJSONObject("energy")
    val soc: Int? = e?.dbl("soc")?.toInt()
    val battery: String = listOfNotNull(
        e?.dbl("battV")?.let { num(it) + " В" },
        e?.dbl("battA")?.takeIf { Math.abs(it) >= 0.5 }?.let { (if (it < 0) "▼ " else if (it > 0) "▲ " else "") + num(Math.abs(it)) + " А" }
    ).joinToString(" · ")
    val rows: List<Pair<String, String>> = d?.optJSONArray("rows").let { a ->
        if (a == null) emptyList() else (0 until a.length()).map { val r = a.getJSONArray(it); r.getString(0) to r.getString(1) }
    }
    val heat = d?.optJSONArray("heat").objs()
    val devices = d?.optJSONArray("devices").objs()
    fun row(name: String) = rows.firstOrNull { it.first == name }?.second

    /** [live] — з тривалістю; для плитки, яка перемальовується рідко, — з часом початку. */
    fun grid(live: Boolean): Grid? {
        val g = e?.optJSONObject("grid") ?: return null
        val since = g.lng("since")?.plus(skew)
        val ap = if (g.optBoolean("approx")) "≈ " else ""
        return when (g.str("state")) {
            "on" -> Grid("on", "МЕРЕЖА Є" + (g.dbl("volts")?.let { " · ${it.toInt()} В" } ?: ""))
            "sched" -> Grid("sched", "РОЗКЛАД" + g.str("until").let { if (it.isEmpty()) "" else " до $it" })
            "outage" -> Grid("outage", "НЕМАЄ СВІТЛА" + when {
                since == null -> ""
                live -> " $ap" + dur(System.currentTimeMillis() - since)
                else -> " з $ap" + hhmm(since)
            })
            else -> null
        }
    }
}

/** Повітряна тривога й цілі поруч (/api/alerts). */
class Alarm(c: Context) {
    private val a: JSONObject? = Store.json(c, Store.ALERT)
    val got: Long = Store.at(c, Store.ALERT)
    private val skew: Long = got - (a?.lng("now") ?: got)
    val has = a != null
    /** Старіші за 15 хв дані про тривогу не показуємо як чинні. */
    val stale = has && System.currentTimeMillis() - got !in 0..15 * 60_000L
    val active = a?.optBoolean("active") == true
    val level = a?.str("level") ?: ""
    val since: Long? = a?.lng("since")?.plus(skew)
    val place = (a?.str("place") ?: "").replace(" район", " р-н")
    val partial = (a?.optJSONArray("partial")?.length() ?: 0) > 0
    private val th = a?.optJSONObject("threats")
    /** null — сервер не зміг отримати цілі: це не те саме, що «цілей немає». */
    val threats: List<JSONObject>? = th?.optJSONArray("list")?.objs()
    val danger = th?.optBoolean("danger") == true
    val watch = th?.optInt("watch", 60) ?: 60

    val fill: Int? = when { stale || !has -> null; active -> if (level == "yellow") C.YELLOW else C.RED; danger -> C.YELLOW; else -> null }
    val ink: Int = if (fill == C.YELLOW) C.INK else Color.WHITE
    val title: String = when {
        !has -> "ТРИВОГА: НЕМАЄ ДАНИХ"
        stale -> "ТРИВОГА: ДАНІ ВІД ${hhmm(got)}"
        active && level == "red" -> "ЧЕРВОНА ТРИВОГА"
        active && level == "yellow" -> "ЖОВТА ТРИВОГА"
        active -> "ПОВІТРЯНА ТРИВОГА"
        danger -> "ЦІЛЬ ПОРУЧ"
        partial -> "ТРИВОГА В ОБЛАСТІ"
        else -> "ТРИВОГИ НЕМАЄ"
    }
    /** Для сповіщень: що саме зараз триває (порожньо — нічого). */
    val key: String = when { stale || !has -> ""; active -> "active-$level"; danger -> "danger"; else -> "" }

    companion object {
        fun threat(t: JSONObject): String = t.str("label") + (if (t.optInt("count") > 1) " ×${t.optInt("count")}" else "") + " · " +
            // відома лише ціль польоту (dest) — відстань до неї не є відстанню до дрона
            if (t.optBoolean("dest") && t.str("place").isNotEmpty()) "на " + t.str("place").uppercase()
            else (if (t.optBoolean("approx")) "~" else "") + "${t.optInt("km")} км ${t.str("dir")}" + (if (t.optBoolean("toward")) " → НАС" else "")
    }
}

/** Опис погоди за кодом WMO (Open-Meteo). */
fun wmo(code: Int): String = when (code) {
    0 -> "ясно"; 1 -> "переважно ясно"; 2 -> "мінлива хмарність"; 3 -> "хмарно"
    45, 48 -> "туман"; 51, 53, 55 -> "мряка"; 56, 57, 66, 67 -> "крижаний дощ"
    61, 63, 65 -> "дощ"; 71, 73, 75, 77 -> "сніг"; 80, 81, 82 -> "злива"; 85, 86 -> "снігопад"
    95, 96, 99 -> "гроза"; else -> ""
}
fun deg(x: Int): String = (if (x > 0) "+" else if (x < 0) "−" else "") + Math.abs(x) + "°"
