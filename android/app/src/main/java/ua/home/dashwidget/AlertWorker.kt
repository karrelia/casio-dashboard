package ua.home.dashwidget

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Перевірка повітряної тривоги частіше, ніж дозволяє періодична робота (15 хв):
 * кожен запуск ставить наступний — через 2 хв, якщо тривога, ціль поруч чи немає світла, інакше через 5 хв.
 * Заодно перемальовує віджет, щоб тривалість («41 хв») була свіжою.
 * У глибокому сні телефона (Doze) Android може відкладати запуски до найближчого «вікна».
 */
class AlertWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val c = applicationContext
        Store.refreshAlert(c)
        HomeWidget.renderAll(c) // і без нових даних: оновити тривалість тривоги й відключення
        next(c, if (HomeWidget.alertHot(c) || HomeWidget.outage(c)) FAST else CALM)
        return Result.success()
    }

    companion object {
        const val NAME = "alert-poll"
        private const val FAST = 2L
        private const val CALM = 5L
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        private fun next(c: Context, min: Long) {
            val req = OneTimeWorkRequestBuilder<AlertWorker>().setConstraints(net).setInitialDelay(min, TimeUnit.MINUTES).build()
            // APPEND_OR_REPLACE: наступна перевірка стає в чергу після поточної, а не скасовує її
            WorkManager.getInstance(c).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }

        /** Запустити ланцюжок, якщо він ще не йде. */
        fun start(c: Context) {
            val req = OneTimeWorkRequestBuilder<AlertWorker>().setConstraints(net).build()
            WorkManager.getInstance(c).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, req)
        }
    }
}
