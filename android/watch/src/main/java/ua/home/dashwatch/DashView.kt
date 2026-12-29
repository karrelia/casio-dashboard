package ua.home.dashwatch

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Екрани для круглого годинника: один параметр чи блок на екран, великі цифри.
 * Гортання — вгору/вниз пальцем або коліщатком; дотик — оновити; довгий дотик — налаштування.
 */
class DashView(c: Context) : View(c) {
    enum class Page { HOME, ALERT, HEAT, ENERGY, WEATHER, DEVICES }

    var onRefresh: () -> Unit = {}
    var onSettings: () -> Unit = {}
    var busy = false
        set(v) { field = v; invalidate() }

    private var home = Home(c)
    private var alarm = Alarm(c)
    private var pages = listOf(Page.HOME)
    private var pos = 0f      // дробове положення під час гортання
    private var target = 0
    private var anim: ValueAnimator? = null
    private var u = 2f        // 1/233 діаметра екрана
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var wheel = 0f
    private val LABEL = 0.72f // підпис у списку — частка розміру значення

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        reload()
    }

    /** Перечитати збережені дані й перемалювати. */
    fun reload() {
        home = Home(context)
        alarm = Alarm(context)
        pages = Page.entries.filter { it != Page.HEAT || home.heat.isNotEmpty() }
            .filter { it != Page.ENERGY || home.rows.isNotEmpty() }
            .filter { it != Page.DEVICES || home.devices.isNotEmpty() }
            .filter { it != Page.WEATHER || Store.json(context, Store.WEATHER) != null }
        if (target > pages.lastIndex) { anim?.cancel(); target = pages.lastIndex; pos = target.toFloat() }
        contentDescription = listOfNotNull(alarm.title, home.soc?.let { "Заряд $it%" }, home.grid(true)?.text).joinToString(". ")
        invalidate()
    }

    fun show(page: Page) { val i = pages.indexOf(page); if (i >= 0) { anim?.cancel(); target = i; pos = i.toFloat(); invalidate() } }
    val alarmOn get() = alarm.fill != null

    private fun go(i: Int) {
        val t = i.coerceIn(0, pages.lastIndex)
        if (t != target) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        target = t
        anim?.cancel()
        anim = ValueAnimator.ofFloat(pos, t.toFloat()).apply {
            duration = 220; interpolator = DecelerateInterpolator()
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    // ── керування ──
    private val g = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean { performClick(); return true }
        override fun onLongPress(e: MotionEvent) { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onSettings() }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            anim?.cancel()
            pos = (pos + dy / height).coerceIn(-0.15f, pages.lastIndex + 0.15f)
            invalidate(); return true
        }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
            if (abs(vy) < abs(vx)) return false
            go(target + if (vy < 0) 1 else -1); flung = true; return true
        }
    })
    private var flung = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        flung = false
        g.onTouchEvent(e)
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && !flung && pos != target.toFloat())
            go(if (pos - target > 0.3f) target + 1 else if (pos - target < -0.3f) target - 1 else target)
        return true
    }
    override fun performClick(): Boolean { super.performClick(); onRefresh(); return true }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            wheel -= e.getAxisValue(MotionEvent.AXIS_SCROLL)
            if (abs(wheel) >= 1f) { go(target + if (wheel > 0) 1 else -1); wheel = 0f }
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    // ── малювання ──
    override fun onDraw(cv: Canvas) {
        u = minOf(width, height) / 233f
        cv.drawColor(Color.BLACK)
        for (i in pages.indices) {
            val dy = (i - pos) * height
            if (abs(dy) >= height) continue
            cv.save(); cv.translate(0f, dy)
            draw(cv, pages[i])
            cv.restore()
        }
        dots(cv)
    }

    private fun dots(cv: Canvas) {
        val step = 8 * u
        val y0 = height / 2f - (pages.size - 1) * step / 2
        val onFill = pages[target] == Page.ALERT && alarm.fill != null
        for (i in pages.indices) {
            p.color = when { i != target -> if (onFill) alarm.ink else C.DIM; onFill -> alarm.ink; else -> C.ON }
            p.alpha = if (i == target) 255 else 110
            val y = y0 + i * step
            // уздовж дуги біля правого краю, всередині кільця заряду
            val r = 101 * u; val dy = y - height / 2f
            cv.drawCircle(width / 2f + sqrt(r * r - dy * dy), y, (if (i == target) 2.6f else 1.8f) * u, p)
        }
        p.alpha = 255
    }

    /** Рядок по центру; [y] — середина рядка у 1/233 екрана. Завширшки не більше хорди кола на цій висоті. */
    private fun line(cv: Canvas, s: String, y: Float, size: Float, color: Int, maxW: Float = 233f) {
        if (s.isEmpty()) return
        p.typeface = face; p.textAlign = Paint.Align.CENTER; p.color = color; p.style = Paint.Style.FILL
        p.textSize = size * u
        val far = abs(y - 116.5f) + size * 0.4f
        val chord = 2 * sqrt(maxOf(0f, 107f * 107f - far * far))
        // посередині праворуч — крапки сторінок
        val lim = minOf(maxW, chord, 184f) * u
        val w = p.measureText(s)
        if (w > lim) p.textSize = size * u * lim / w
        cv.drawText(s, width / 2f, y * u - (p.ascent() + p.descent()) / 2, p)
    }

    /** Список: підпис ліворуч, значення праворуч; усі рядки одного розміру й з рівними краями. */
    private fun rows(cv: Canvas, r: List<Triple<String, String, Int>>, size: Float, maxStep: Float) {
        if (r.isEmpty()) return
        val step = minOf(maxStep, 122f / maxOf(1, r.size - 1))
        val y0 = 118f - (r.size - 1) * step / 2
        val far = (r.size - 1) * step / 2 + size * 0.4f
        val half = minOf(88f, sqrt(maxOf(0f, 107f * 107f - far * far))) * u
        p.typeface = face; p.style = Paint.Style.FILL
        fun w(s: String, z: Float): Float { p.textSize = z * u; return p.measureText(s) }
        val k = minOf(1f, r.minOf { (2 * half - 8 * u) / (w(it.first, size * LABEL) + w(it.second, size)) })
        r.forEachIndexed { i, (label, value, color) ->
            p.textSize = size * k * u
            val base = (y0 + i * step) * u - (p.ascent() + p.descent()) / 2
            p.color = color; p.textAlign = Paint.Align.RIGHT; cv.drawText(value, width / 2f + half, base, p)
            p.textSize = size * k * LABEL * u
            p.color = C.DIM; p.textAlign = Paint.Align.LEFT; cv.drawText(label, width / 2f - half, base, p)
        }
    }

    private fun pill(cv: Canvas, s: String, y: Float, size: Float, bg: Int, fg: Int) {
        p.typeface = face; p.textSize = size * u; p.style = Paint.Style.FILL
        val lim = 158 * u
        val w = p.measureText(s); if (w > lim) p.textSize *= lim / w
        val half = p.measureText(s) / 2 + 9 * u; val hh = (size * 0.5f + 6) * u
        p.color = bg
        cv.drawRoundRect(RectF(width / 2f - half, y * u - hh, width / 2f + half, y * u + hh), hh, hh, p)
        p.color = fg; p.textAlign = Paint.Align.CENTER
        cv.drawText(s, width / 2f, y * u - (p.ascent() + p.descent()) / 2, p)
    }

    private fun draw(cv: Canvas, page: Page) = when (page) {
        Page.HOME -> home(cv)
        Page.ALERT -> alert(cv)
        Page.HEAT -> heat(cv)
        Page.ENERGY -> energy(cv)
        Page.WEATHER -> weather(cv)
        Page.DEVICES -> devices(cv)
    }

    private fun home(cv: Canvas) {
        val soc = home.soc
        // кільце заряду: 270°, розрив унизу
        val r = 110 * u; val box = RectF(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
        p.style = Paint.Style.STROKE; p.strokeWidth = 8 * u; p.strokeCap = Paint.Cap.ROUND
        p.color = C.TRACK; cv.drawArc(box, 135f, 270f, false, p)
        val col = when { soc == null -> C.DIM; soc <= 15 -> C.RED; soc <= 30 -> C.YELLOW; else -> C.ON }
        if (soc != null && soc > 0) { p.color = col; cv.drawArc(box, 135f, 270f * minOf(soc, 100) / 100, false, p) }
        p.style = Paint.Style.FILL

        line(cv, if (busy) "ОНОВЛЮЮ…" else hhmm(System.currentTimeMillis()), 32f, 16f, C.DIM)
        if (!home.has) {
            line(cv, "ДІМ", 72f, 26f, C.ON)
            val e = Store.error(context)
            line(cv, if (e.isEmpty()) (if (Store.secret(context).isEmpty()) "Потрібен пароль дашборда" else "Завантажую…") else e, 108f, 15f, C.YELLOW, 176f)
            line(cv, "Довгий дотик —", 138f, 14f, C.DIM); line(cv, "налаштування", 156f, 14f, C.DIM)
        } else {
            line(cv, if (soc != null) "$soc%" else "--%", 76f, 58f, if (soc != null && soc <= 30) col else Color.WHITE)
            line(cv, home.battery, 112f, 15f, C.ON, 160f)
            home.grid(true)?.let {
                pill(cv, it.text, 138f, 15f, when (it.state) { "outage" -> C.RED; else -> C.TRACK }, if (it.state == "outage") Color.WHITE else C.ON)
            }
            val load = home.row("НАВАНТ."); val left = home.row("ЗАПАС")
            line(cv, listOfNotNull(load, left?.takeIf { home.grid(false)?.state != "on" }).joinToString(" · "), 167f, 17f, C.ON)
            if (home.stale || Store.error(context).isNotEmpty()) line(cv, "дані від " + hhmm(home.at), 187f, 12f, C.YELLOW)
        }
        val a = alarm.fill
        if (a != null) pill(cv, if (alarm.active) "ТРИВОГА" else "ЦІЛЬ ПОРУЧ", 208f, 13f, a, alarm.ink)
        else line(cv, if (alarm.has && !alarm.stale) alarm.title.lowercase().replaceFirstChar { it.uppercase() } else "Тривога: немає даних", 204f, 13f,
            if (!alarm.has || alarm.stale || alarm.partial) C.YELLOW else C.DIM)
    }

    private fun alert(cv: Canvas) {
        val bg = alarm.fill
        val fg = if (bg != null) alarm.ink else C.ON
        val sub = if (bg != null) alarm.ink else C.DIM
        if (bg != null) { p.style = Paint.Style.FILL; p.color = bg; cv.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, p) }
        line(cv, alarm.place.uppercase(), 34f, 13f, sub)
        if (alarm.active && !alarm.stale) {
            line(cv, alarm.title, 58f, 19f, fg)
            alarm.since?.let {
                line(cv, dur(System.currentTimeMillis() - it), 92f, 38f, fg, 180f)
                line(cv, "з " + hhmm(it), 120f, 15f, fg)
            }
            if (alarm.level == "red") line(cv, "В УКРИТТЯ", 140f, 16f, fg)
        } else {
            line(cv, alarm.title, 74f, 24f, if (alarm.stale || !alarm.has || (alarm.partial && bg == null)) C.YELLOW else fg, 184f)
            if (alarm.danger && !alarm.stale) line(cv, "офіційної тривоги немає", 100f, 14f, fg)
        }
        val list = if (alarm.stale) null else alarm.threats
        val y0 = if (alarm.active) 160f else 128f
        when {
            !alarm.has || alarm.stale -> line(cv, "Дотик — оновити", y0, 14f, C.DIM)
            list == null -> line(cv, "про цілі даних немає", y0, 14f, sub)
            list.isEmpty() -> { line(cv, "цілей у радіусі", y0, 14f, sub); line(cv, "${alarm.watch} км немає", y0 + 17, 14f, sub) }
            else -> list.take(if (alarm.active) 2 else 3).forEachIndexed { i, t ->
                line(cv, Alarm.threat(t), y0 + i * 20, 16f, fg)
            }
        }
        if (alarm.has) line(cv, "оновлено " + hhmm(alarm.got), 208f, 13f, sub)
    }

    private fun heat(cv: Canvas) {
        line(cv, "ТЕМПЕРАТУРА", 32f, 14f, C.DIM)
        line(cv, "В ПОМЕШКАННІ", 48f, 14f, C.DIM)
        val one = home.heat.singleOrNull()
        if (one == null) {
            rows(cv, home.heat.take(4).map { t ->
                Triple(t.str("name").uppercase(), t.dbl("temp")?.let { num(it) + "°" } ?: "--", if (t.optBoolean("heating")) C.YELLOW else C.ON)
            }, 28f, 34f)
            return
        }
        if (one.has("error")) { line(cv, one.str("error"), 116f, 16f, C.YELLOW, 180f); return }
        line(cv, one.dbl("temp")?.let { num(it) + "°" } ?: "--", 88f, 58f, Color.WHITE)
        val hot = one.optBoolean("heating")
        if (!one.optBoolean("online", true)) pill(cv, "ТЕРМОСТАТ НЕ НА ЗВ'ЯЗКУ", 130f, 13f, C.TRACK, C.YELLOW)
        else pill(cv, if (hot) "КОТЕЛ ГРІЄ" else "КОТЕЛ НЕ ГРІЄ", 130f, 15f, if (hot) C.YELLOW else C.TRACK, if (hot) C.INK else C.ON)
        line(cv, listOfNotNull(one.dbl("set")?.let { "задано " + num(it) + "°" }, one.dbl("hum")?.let { "волога ${it.toInt()}%" }).joinToString(" · "), 160f, 15f, C.ON)
        one.str("today").let { if (it.isNotEmpty()) line(cv, "за добу грів $it", 182f, 15f, C.DIM) }
        if (home.stale) line(cv, "дані від " + hhmm(home.at), 204f, 12f, C.YELLOW)
    }

    private fun energy(cv: Canvas) {
        line(cv, "ЕНЕРГІЯ", 34f, 14f, C.DIM)
        rows(cv, home.rows.take(5).map { Triple(it.first, it.second, C.ON) }, 22f, 32f)
        line(cv, "дані від " + hhmm(home.at), 204f, 13f, if (home.stale) C.YELLOW else C.DIM)
    }

    private fun weather(cv: Canvas) {
        val w = Store.json(context, Store.WEATHER) ?: return
        val n = w.optJSONObject("now") ?: return
        val at = Store.at(context, Store.WEATHER)
        line(cv, w.str("place"), 32f, 14f, C.DIM)
        line(cv, n.dbl("t")?.let { deg(it.toInt()) } ?: "--", 68f, 50f, Color.WHITE)
        line(cv, wmo(n.optInt("code", -1)), 102f, 18f, C.ON)
        line(cv, listOfNotNull(n.dbl("feel")?.let { "як " + deg(it.toInt()) }, n.dbl("wind")?.let { "вітер ${it.toInt()} м/с" }).joinToString(" · "), 122f, 14f, C.DIM)
        val hs = w.optJSONArray("hours").objs().take(4)
        p.typeface = face; p.textAlign = Paint.Align.CENTER
        hs.forEachIndexed { i, h ->
            val x = width / 2f + (i - (hs.size - 1) / 2f) * 41 * u
            p.textSize = 12 * u; p.color = C.DIM; cv.drawText(h.str("h") + ":00", x, 147 * u, p)
            p.textSize = 19 * u; p.color = C.ON; cv.drawText(h.dbl("t")?.let { deg(it.toInt()) } ?: "--", x, 166 * u, p)
        }
        w.optJSONArray("days").objs().firstOrNull()?.let { d ->
            line(cv, "завтра " + deg(d.optInt("min")) + "…" + deg(d.optInt("max")), 190f, 15f, C.ON)
            line(cv, wmo(d.optInt("code", -1)), 207f, 13f, C.DIM)
        }
        if (System.currentTimeMillis() - at > 2 * 3_600_000) line(cv, "дані від " + hhmm(at), 220f, 11f, C.YELLOW)
    }

    private fun devices(cv: Canvas) {
        line(cv, "ПРИСТРОЇ", 34f, 14f, C.DIM)
        rows(cv, home.devices.take(5).map { Triple(it.str("name"), it.str("text"), if (it.optBoolean("error")) C.YELLOW else C.ON) }, 21f, 36f)
        if (home.stale) line(cv, "дані від " + hhmm(home.at), 204f, 13f, C.YELLOW)
    }
}
