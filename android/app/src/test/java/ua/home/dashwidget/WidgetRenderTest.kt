package ua.home.dashwidget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Малює віджет з тестовими даними в PNG (build/widget-*.png) — щоб побачити вигляд без телефона. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetRenderTest {
    private val c: Context = ApplicationProvider.getApplicationContext()

    @Before fun init() { WorkManagerTestInitHelper.initializeTestWorkManager(c) }

    private fun data(grid: String, devices: Boolean = false) = """
      {"v":1,"now":${System.currentTimeMillis()},"at":${System.currentTimeMillis() - 60000},
       "energy":{"soc":84,"socEst":false,"battV":26.6,"battA":-10.4,
                 "grid":$grid},
       "rows":[["НАВАНТ.","246 Вт"],["СЕС","2 Вт"],["ЗАПАС","≈ 23 год 06 хв"],["СЬОГОДНІ","≈ 4.86 кВт·год"]],
       "heat":[{"name":"Спальня","temp":20.8,"set":16,"hum":39,"heating":false,"online":true,"today":"1:36"}],
       "devices":${if (devices) """[{"name":"Бойлер","text":"ВКЛ · 1520 Вт","error":false},{"name":"Кухня","text":"21.4° · 45%","error":false}]""" else "[]"},
       "errors":0}"""

    private fun shot(name: String, json: String, wDp: Int, hDp: Int) {
        c.getSharedPreferences("home", Context.MODE_PRIVATE).edit()
            .putString("url", "https://example.vercel.app").putString("data", json)
            .putLong("dataAt", System.currentTimeMillis()).apply()
        val mgr = AppWidgetManager.getInstance(c)
        val sh = shadowOf(mgr)
        val id = sh.createWidget(HomeWidget::class.java, R.layout.widget_home)
        val o = Bundle()
        o.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp); o.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
        mgr.updateAppWidgetOptions(id, o)
        HomeWidget.render(c, mgr, id)
        val view: View = sh.getViewFor(id)
        val d = c.resources.displayMetrics.density
        val w = (wDp * d).toInt(); val h = (hDp * d).toInt()
        val frame = FrameLayout(c); frame.setBackgroundColor(Color.parseColor("#202428"))
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        frame.addView(view, FrameLayout.LayoutParams(w, h))
        frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, w, h)
        fun dp(rid: Int) = view.findViewById<View>(rid)?.let { if (it.visibility == View.VISIBLE) Math.round(it.height / d) else -1 } ?: -2
        val soc = view.findViewById<android.widget.TextView>(R.id.soc).textSize / d
        println("SIZE $name soc=${soc} k=${soc / 56f} main=${dp(R.id.soc)} trow1=${dp(R.id.trow1)} trow2=${dp(R.id.trow2)} heat=${dp(R.id.heat)} dev=${dp(R.id.devices)} title=${dp(R.id.btn_refresh)} rootH=${Math.round(view.height / d)}")
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bmp))
        val out = File("build/widget-$name.png"); out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun render() {
        val now = System.currentTimeMillis()
        val sched = """{"state":"sched","since":$now,"approx":false,"until":"23:10","volts":null}"""
        val out = """{"state":"outage","since":${now - 8_100_000},"approx":false,"until":null,"volts":null}"""
        val on = """{"state":"on","since":$now,"approx":false,"until":null,"volts":231}"""
        shot("sched-4x3", data(sched), 337, 200)       // як на телефоні зі знімка
        shot("outage-4x3", data(out), 337, 200)
        shot("on-4x2", data(on), 337, 130)
        shot("on-4x4-dev", data(on, true), 337, 290)
        shot("outage-small", data(out), 250, 110)
    }
}
