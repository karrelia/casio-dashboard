package ua.home.dashwatch

import android.content.Context
import android.graphics.Color
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Corner
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ModifiersBuilders.Padding
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture

/** Плитка «Дім» (провести від циферблата вбік): тривога, заряд, мережа, навантаження. Дотик відкриває застосунок. */
class HomeTile : TileService() {
    override fun onTileRequest(r: RequestBuilders.TileRequest): ListenableFuture<Tile> {
        // показуємо збережене одразу; старе — оновлюємо у фоні, після чого плитка перемалюється
        val stale = Store.older(this, Store.ALERT, FRESH / 2) || (Store.secret(this).isNotEmpty() && Store.older(this, Store.HOME, FRESH / 2))
        val tried = Store.p(this).getLong("tileTry", 0)
        val now = System.currentTimeMillis()
        if (stale && now - tried !in 0..60_000) { // не частіше разу на хвилину, коли сервер недоступний
            Store.p(this).edit().putLong("tileTry", now).apply()
            TileWorker.start(this)
        }
        return done(Tile.Builder().setResourcesVersion("1").setFreshnessIntervalMillis(FRESH)
            .setTileTimeline(Timeline.fromLayoutElement(layout(this))).build())
    }

    override fun onTileResourcesRequest(r: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        done(ResourceBuilders.Resources.Builder().setVersion("1").build())

    private fun <T> done(x: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { it.set(x); "tile" }

    companion object {
        private const val FRESH = 10 * 60_000L

        fun update(c: Context) = getUpdater(c).requestUpdate(HomeTile::class.java)

        private fun text(s: String, size: Float, color: Int) = Text.Builder().setText(s).setMaxLines(1)
            .setFontStyle(FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).build()).build()

        private fun chip(s: String, size: Float, bg: Int, fg: Int) = Box.Builder().addContent(text(s, size, fg))
            .setModifiers(Modifiers.Builder()
                .setBackground(Background.Builder().setColor(argb(bg)).setCorner(Corner.Builder().setRadius(dp(14f)).build()).build())
                .setPadding(Padding.Builder().setStart(dp(10f)).setEnd(dp(10f)).setTop(dp(3f)).setBottom(dp(3f)).build()).build()).build()

        private fun gap(h: Float) = Spacer.Builder().setHeight(dp(h)).build()

        fun layout(c: Context): LayoutElement {
            val h = Home(c); val a = Alarm(c)
            val col = Column.Builder()
            val fill = a.fill
            // тривалість на плитці застаріває — показуємо час початку
            if (fill != null) col.addContent(chip(if (a.active) "ТРИВОГА" + (a.since?.let { " з " + hhmm(it) } ?: "") else "ЦІЛЬ ПОРУЧ", 14f, fill, a.ink))
            else col.addContent(text(if (a.has && !a.stale) a.title else "Тривога: немає даних", 12f, if (!a.has || a.stale || a.partial) C.YELLOW else C.DIM))
            if (h.has) {
                col.addContent(text(h.soc?.let { "$it%" } ?: "--%", 50f, h.soc.let { if (it == null || it > 30) Color.WHITE else if (it > 15) C.YELLOW else C.RED }))
                h.grid(false)?.let { col.addContent(chip(it.text, 14f, if (it.state == "outage") C.RED else C.TRACK, if (it.state == "outage") Color.WHITE else C.ON)) }
                col.addContent(gap(5f))
                val temp = h.heat.firstOrNull()?.dbl("temp")?.let { num(it) + "°" }
                col.addContent(text(listOfNotNull(h.row("НАВАНТ."), temp).joinToString(" · "), 17f, C.ON))
                col.addContent(gap(3f))
                col.addContent(text("дані від " + hhmm(h.at), 12f, if (h.stale) C.YELLOW else C.DIM))
            } else {
                col.addContent(gap(10f))
                col.addContent(text(if (Store.secret(c).isEmpty()) "Відкрийте «Дім»" else "Завантажую…", 17f, C.ON))
                if (Store.secret(c).isEmpty()) col.addContent(text("і введіть пароль", 17f, C.ON))
            }
            val open = ActionBuilders.LaunchAction.Builder().setAndroidActivity(ActionBuilders.AndroidActivity.Builder()
                .setPackageName(c.packageName).setClassName(MainActivity::class.java.name).build()).build()
            return Box.Builder().setWidth(expand()).setHeight(expand()).addContent(col.build())
                .setModifiers(Modifiers.Builder().setClickable(Clickable.Builder().setId("open").setOnClick(open).build()).build()).build()
        }
    }
}
