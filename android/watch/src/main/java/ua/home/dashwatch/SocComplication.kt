package ua.home.dashwatch

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest

/** Заряд АКБ у віконці циферблата; дотик відкриває застосунок. */
class SocComplication : ComplicationDataSourceService() {
    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        TileWorker.startIfStale(this)
        listener.onComplicationData(build(this, request.complicationType))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = make(this, type, 87, "АКБ", null)

    companion object {
        fun update(c: Context) = ComplicationDataSourceUpdateRequester.create(c, ComponentName(c, SocComplication::class.java)).requestUpdateAll()

        fun build(c: Context, type: ComplicationType): ComplicationData? {
            val h = Home(c)
            val open = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            // старі дані — замість «АКБ» час, коли їх отримано
            return make(c, type, h.soc, if (h.stale) hhmm(h.at) else "АКБ", open)
        }

        private fun make(c: Context, type: ComplicationType, soc: Int?, title: String, tap: PendingIntent?): ComplicationData? {
            val text = PlainComplicationText.Builder(soc?.let { "$it%" } ?: "--").build()
            val head = PlainComplicationText.Builder(title).build()
            val desc = PlainComplicationText.Builder("Заряд АКБ " + (soc?.let { "$it%" } ?: "невідомий")).build()
            val icon = MonochromaticImage.Builder(Icon.createWithResource(c, R.drawable.ic_bolt)).build()
            return when (type) {
                ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text, desc)
                    .setTitle(head).setMonochromaticImage(icon).setTapAction(tap).build()
                ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder((soc ?: 0).coerceIn(0, 100).toFloat(), 0f, 100f, desc)
                    .setText(text).setTitle(head).setMonochromaticImage(icon).setTapAction(tap).build()
                else -> null
            }
        }
    }
}
