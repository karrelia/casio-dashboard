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

    private fun data(grid: String) = """
      {"v":1,"now":${System.currentTimeMillis()},"at":${System.currentTimeMillis() - 60000},
       "energy":{"soc":91,"socEst":false,"battV":26.8,"battA":-12,
                 "grid":$grid},
       "rows":[["НАВАНТ.","319 Вт"],["СЕС","2 Вт"],["ЗАПАС","≈ 19 год 30 хв"],["СЬОГОДНІ","5.05 кВт·год"]],
       "heat":[{"name":"Вітальня","temp":20.4,"set":21.5,"hum":41,"heating":true,"online":true,"today":"3:25"}],
       "devices":[{"name":"Спальня","text":"16.5° · →16° · 40%","error":false},
                  {"name":"Бойлер","text":"ВКЛ · 1520 Вт","error":false}],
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
        val frame = FrameLayout(c); frame.setBackgroundColor(Color.parseColor("#3C4A5C"))
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        frame.addView(view, FrameLayout.LayoutParams(w, h))
        frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bmp))
        val out = File("build/widget-$name.png"); out.parentFile?.mkdirs()
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun render() {
        val now = System.currentTimeMillis()
        shot("on-4x3", data("""{"state":"on","since":$now,"approx":false,"until":null,"volts":231}"""), 330, 230)
        shot("outage-4x3", data("""{"state":"outage","since":${now - 8_100_000},"approx":false,"until":null,"volts":null}"""), 330, 230)
        shot("sched-4x2", data("""{"state":"sched","since":$now,"approx":false,"until":"23:10","volts":null}"""), 330, 150)
        shot("outage-small", data("""{"state":"outage","since":${now - 600_000},"approx":true,"until":null,"volts":null}"""), 250, 105)
    }
}
