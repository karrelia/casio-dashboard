package ua.home.dashwatch

import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import androidx.wear.protolayout.LayoutElementBuilders.Layout
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.tiles.renderer.TileRenderer
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Малює екрани й плитку з тестовими даними в PNG (build/watch-*.png), обрізані колом, як на TicWatch Pro 5 (466 × 466). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w233dp-h233dp-round-watch-xhdpi")
class ScreensTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val now = System.currentTimeMillis()

    @Before fun init() { WorkManagerTestInitHelper.initializeTestWorkManager(c) }

    private fun data(grid: String, soc: Int = 84, dev: Boolean = true) = """{"v":1,"now":$now,"at":${now - 60000},
       "energy":{"soc":$soc,"battV":26.6,"battA":-10.4,"grid":$grid},
       "rows":[["НАВАНТ.","246 Вт"],["СЕС","2 Вт"],["ЗАПАС","≈ 23 год 06 хв"],["СЬОГОДНІ","≈ 4.86 кВт·год"],["ЛІЧИЛЬНИК","1246 Вт"]],
       "heat":[{"name":"Спальня","temp":20.8,"set":16,"hum":39,"heating":false,"online":true,"today":"1:36"}],
       "devices":${if (dev) """[{"name":"Бойлер","text":"ВКЛ · 1520 Вт","error":false},{"name":"Кухня","text":"21.4° · 45%","error":false}]""" else "[]"}}"""
    private val on = """{"state":"on","since":$now,"until":null,"volts":231}"""
    private val sched = """{"state":"sched","since":$now,"until":"23:10","volts":null}"""
    private val out = """{"state":"outage","since":${now - 8_100_000},"until":null,"volts":null}"""
    private val drone = """{"label":"БпЛА","km":12,"dir":"ПН-СХ","toward":true,"count":2},{"label":"БпЛА","km":41,"dir":"ПД","toward":false,"count":1}"""
    private fun al(active: Boolean, level: String? = null, th: String = "", danger: Boolean = false) = """{"active":$active,"since":${if (active) now - 2_460_000 else null},
       "level":${level?.let { "\"$it\"" }},"partial":[],"place":"Миргородський район","now":$now,"threats":{"radius":20,"watch":60,"danger":$danger,"list":[$th]}}"""
    private val weather = """{"place":"МИРГОРОД","now":{"t":0,"feel":-3,"hum":98,"wind":2,"code":71},"hours":[{"h":"10","t":1},{"h":"12","t":1},{"h":"14","t":-11},{"h":"16","t":1}],
       "days":[{"max":3,"min":-1,"code":2}]}"""

    private fun put(home: String?, alert: String?, w: String? = weather) = Store.p(c).edit().clear().putString("url", "https://x").putString("secret", "x")
        .putString("home", home).putLong("homeAt", now).putString("alert", alert).putLong("alertAt", now).putString("weather", w).putLong("weatherAt", now).commit()

    private fun save(name: String, v: View) {
        val bmp = Bitmap.createBitmap(466, 466, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp); cv.clipPath(Path().apply { addCircle(233f, 233f, 233f, Path.Direction.CW) }); cv.drawColor(android.graphics.Color.BLACK)
        val m = View.MeasureSpec.makeMeasureSpec(466, View.MeasureSpec.EXACTLY)
        v.measure(m, m); v.layout(0, 0, 466, 466); v.draw(cv)
        FileOutputStream(File("build/watch-$name.png").also { it.parentFile?.mkdirs() }).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun page(name: String, p: DashView.Page) = save(name, DashView(c).also { it.show(p) })

    private fun tile(name: String) {
        val r = TileRenderer(c, { it.run() }, { })
        val parent = FrameLayout(c)
        r.inflateAsync(Layout.Builder().setRoot(HomeTile.layout(c)).build(), ResourceBuilders.Resources.Builder().setVersion("1").build(), parent)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, parent.childCount)
        save(name, parent)
    }

    @Test fun screens() {
        put(data(on), al(false))
        DashView.Page.entries.forEach { page(it.name.lowercase(), it) }
        tile("tile")
        put(data(out, 27), al(true, "red", drone, true))
        page("home-out", DashView.Page.HOME); page("alert-red", DashView.Page.ALERT); tile("tile-red")
        put(data(sched), al(true, "yellow"))
        page("home-sched", DashView.Page.HOME); page("alert-yellow", DashView.Page.ALERT)
        put(data(sched), al(false, null, drone, true))
        page("alert-danger", DashView.Page.ALERT)
        put(null, null, null)
        page("empty", DashView.Page.HOME); page("alert-none", DashView.Page.ALERT); tile("tile-empty")
    }

    @Test fun settings() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        save("settings", a.window.decorView)
    }

    @Test fun activityOpens() { put(data(on), al(false)); Robolectric.buildActivity(MainActivity::class.java).setup().pause() }

    @Test fun notifies() {
        val nm = shadowOf(c.getSystemService(NotificationManager::class.java))
        fun title() = nm.getNotification(1)?.extras?.getString("android.title")
        fun step(a: String) { Store.p(c).edit().putString("alert", a).putLong("alertAt", System.currentTimeMillis()).commit(); Notify.check(c) }
        put(data(on), al(false)); Notify.check(c); assertEquals(null, title())
        step(al(true, "red")); assertEquals("вимкнено — без сповіщень", null, title())
        step(al(false)); Store.setNotify(c, true)
        step(al(true, "yellow")); assertEquals("ЖОВТА ТРИВОГА", title())
        nm.setNotificationsEnabled(true); c.getSystemService(NotificationManager::class.java).cancelAll()
        step(al(true, "yellow", drone)); assertEquals("без повтору", null, title())
        step(al(true, "red")); assertEquals("ЧЕРВОНА ТРИВОГА", title())
        step(al(false, null, drone, true)); assertEquals("ВІДБІЙ, АЛЕ ЦІЛЬ ПОРУЧ", title())
        step(al(false)); assertEquals("Цілей поруч немає", title())
    }

    /** Справжній HTTP до маленького сервера: пароль у запиті, 401, збереження відповіді й старих даних після помилки. */
    @Test fun network() {
        val srv = java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val t = Thread {
            runCatching {
                while (true) srv.accept().use { s ->
                    val r = s.getInputStream().bufferedReader()
                    val path = r.readLine().split(" ")[1]; asked.add(path)
                    while (r.readLine().isNotEmpty()) Unit
                    val ok = !path.startsWith("/api/widget") || path.endsWith("secret=a%26+%D1%97")
                    val body = (if (path.startsWith("/api/widget")) data(on) else al(true, "red")).toByteArray()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 ${if (ok) "200 OK" else "401 No"}\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        Store.p(c).edit().clear().commit()
        Store.save(c, "http://127.0.0.1:${srv.localPort}/", "a& ї")
        assertEquals(true, Store.refreshHome(c)); assertEquals(84, Home(c).soc); assertEquals("", Store.error(c))
        assertEquals(true, Store.refreshAlert(c)); assertEquals("active-red", Alarm(c).key)
        Store.save(c, Store.url(c), "wrong")
        assertEquals(false, Store.refreshHome(c)); assertEquals("Невірний пароль", Store.error(c)); assertEquals(84, Home(c).soc)
        srv.close(); t.join(2000)
        assertEquals(false, Store.refreshAlert(c)); assertEquals(3, asked.size)
    }

    @Test fun complication() {
        val res = c.resources; val t0 = java.time.Instant.now()
        fun get() = SocComplication.build(c, androidx.wear.watchface.complications.data.ComplicationType.RANGED_VALUE)
            as androidx.wear.watchface.complications.data.RangedValueComplicationData
        put(data(on), null)
        assertEquals(84f, get().value); assertEquals("84%", get().text!!.getTextAt(res, t0).toString()); assertEquals("АКБ", get().title!!.getTextAt(res, t0).toString())
        val old = now - 7_200_000
        put(data(on).replace("\"now\":$now", "\"now\":$old").replace("${now - 60000}", "$old"), null)
        Store.p(c).edit().putLong("homeAt", old).commit()
        assertEquals("старі дані — з часом", hhmm(old), get().title!!.getTextAt(res, t0).toString())
        put(null, null); assertEquals("--", get().text!!.getTextAt(res, t0).toString())
        assertEquals(null, SocComplication.build(c, androidx.wear.watchface.complications.data.ComplicationType.LONG_TEXT))
    }
}
