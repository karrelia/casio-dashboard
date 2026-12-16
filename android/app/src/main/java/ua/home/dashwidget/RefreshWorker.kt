package ua.home.dashwidget

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Фонове оновлення: раз на 15 хв (найчастіше, що дозволяє Android) і за кнопкою ↻. */
class RefreshWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        Store.setBusy(applicationContext, true)
        HomeWidget.renderAll(applicationContext)
        Store.refresh(applicationContext)
        Store.setBusy(applicationContext, false)
        HomeWidget.renderAll(applicationContext)
        return Result.success()
    }

    companion object {
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).setConstraints(net).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("home-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun now(c: Context) {
            val req = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(net).build()
            WorkManager.getInstance(c).enqueueUniqueWork("home-now", ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(c: Context) = WorkManager.getInstance(c).cancelUniqueWork("home-periodic")
    }
}
