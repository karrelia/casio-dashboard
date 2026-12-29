package ua.home.dashwatch

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Поки екран відкрито: тривога — щопівхвилини, дім — щохвилини, погода — раз на 15 хв. */
class MainActivity : Activity() {
    private lateinit var view: DashView
    private val ui = Handler(Looper.getMainLooper())
    private val net = Executors.newFixedThreadPool(2) // тривога не чекає на повільніший запит про дім
    private var visible = false
    @Volatile private var homeBusy = false

    private val tick = object : Runnable {
        override fun run() { load(false); view.reload(); ui.postDelayed(this, 30_000) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        view = DashView(this)
        view.onRefresh = { load(true) }
        view.onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) }
        setContentView(view)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    override fun onResume() {
        super.onResume()
        visible = true
        view.requestFocus() // інакше коліщатко не гортає
        view.reload()
        if (view.alarmOn) view.show(DashView.Page.ALERT)
        ui.removeCallbacks(tick); ui.post(tick)
        AlertWorker.sync(this) // якщо ланцюжок фонових перевірок обірвався — запустити знову
    }

    override fun onPause() { visible = false; ui.removeCallbacks(tick); super.onPause() }
    override fun onDestroy() { net.shutdown(); super.onDestroy() }

    private fun load(force: Boolean) {
        val app = applicationContext
        if (force || Store.older(app, Store.ALERT, 25_000)) net.execute {
            val was = Alarm(app).fill != null
            if (Store.refreshAlert(app)) Notify.check(app)
            ui.post { if (visible) { view.reload(); if (!was && view.alarmOn) view.show(DashView.Page.ALERT) } }
        }
        if (!homeBusy && (force || Store.older(app, Store.HOME, 55_000))) {
            homeBusy = true; view.busy = true
            net.execute {
                if (Store.secret(app).isNotEmpty() && Store.refreshHome(app)) HomeTile.update(app)
                if (Store.older(app, Store.WEATHER, 15 * 60_000)) Store.refreshWeather(app)
                homeBusy = false
                ui.post { view.busy = false; if (visible) view.reload() }
            }
        }
    }
}
