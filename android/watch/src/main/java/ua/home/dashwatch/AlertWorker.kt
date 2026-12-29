package ua.home.dashwatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Фонова перевірка тривоги (лише якщо ввімкнено): через 5 хв, під час тривоги чи цілі поруч — через 2 хв.
 *  У глибокому сні годинника Android відкладає запуски, тож це додаткове нагадування, а не заміна сирені. */
class AlertWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val c = applicationContext
        if (!Store.notify(c)) return Result.success()
        if (Store.refreshAlert(c)) { Notify.check(c); HomeTile.update(c) }
        enqueue(c, if (Alarm(c).fill != null) 2L else 5L, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        private const val NAME = "alert-poll"
        private fun enqueue(c: Context, min: Long, policy: ExistingWorkPolicy) {
            WorkManager.getInstance(c).enqueueUniqueWork(NAME, policy,
                OneTimeWorkRequestBuilder<AlertWorker>().setConstraints(online).setInitialDelay(min, TimeUnit.MINUTES).build())
        }
        /** Запустити або зупинити перевірки відповідно до налаштування. */
        fun sync(c: Context) {
            if (Store.notify(c)) enqueue(c, 0, ExistingWorkPolicy.KEEP)
            else WorkManager.getInstance(c).cancelUniqueWork(NAME)
        }
    }
}

/** Оновлення даних для плитки й циферблата: сервер може відповідати довше, ніж система чекає на плитку. */
class TileWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val c = applicationContext
        val a = Store.refreshAlert(c)
        if (a) Notify.check(c)
        val h = Store.secret(c).isNotEmpty() && Store.refreshHome(c)
        if (a || h) HomeTile.update(c)
        return Result.success()
    }

    companion object {
        /** Старе — оновити у фоні, але не частіше разу на хвилину, коли сервер недоступний. */
        fun startIfStale(c: Context) {
            val stale = Store.older(c, Store.ALERT, HomeTile.FRESH / 2) || (Store.secret(c).isNotEmpty() && Store.older(c, Store.HOME, HomeTile.FRESH / 2))
            val now = System.currentTimeMillis()
            if (!stale || now - Store.p(c).getLong("tileTry", 0) in 0..60_000) return
            Store.p(c).edit().putLong("tileTry", now).apply()
            start(c)
        }

        private fun start(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork("tile", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<TileWorker>().setConstraints(online).build())
    }
}

/** Сповіщення з вібрацією: початок тривоги, зміна рівня, ціль поруч, відбій. */
object Notify {
    private const val LOUD = "alert"
    private const val CALM = "clear"

    @Synchronized fun check(c: Context) {
        val a = Alarm(c)
        if (!a.has || a.stale) return
        val was = Store.p(c).getString("notified", "") ?: ""
        if (a.key == was) return
        Store.p(c).edit().putString("notified", a.key).apply()
        if (!Store.notify(c)) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(LOUD, "Повітряна тривога", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 600, 250, 600, 250, 900)
        })
        nm.createNotificationChannel(NotificationChannel(CALM, "Відбій", NotificationManager.IMPORTANCE_DEFAULT).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 200)
        })
        val on = a.key.isNotEmpty()
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = if (!on) a.place else a.threats?.firstOrNull()?.let { Alarm.threat(it) } ?: a.place
        val officialOver = !on || (a.key == "danger" && was.startsWith("active"))
        nm.cancel(1) // нове сповіщення замість старого — інакше годинник може не завібрувати
        nm.notify(1, Notification.Builder(c, if (on) LOUD else CALM)
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle(when { !on -> if (was.startsWith("active")) "ВІДБІЙ ТРИВОГИ" else "Цілей поруч немає"
                                    officialOver -> "ВІДБІЙ, АЛЕ ЦІЛЬ ПОРУЧ"; else -> a.title })
            .setContentText(text).setColor(a.fill ?: C.ON)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(open).setAutoCancel(true).build())
    }
}
