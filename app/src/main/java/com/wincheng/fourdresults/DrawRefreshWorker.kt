package com.wincheng.fourdresults

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class DrawRefreshWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        return try {
            val bundle = ResultSources.refreshLatest()
            val store = DrawStore(applicationContext)
            val merged = (store.load() + bundle.draws).associateBy { it.key() }.values.toList()
            store.save(merged)
            JackpotStore(applicationContext).save(bundle.boards)
            WinNotifier.checkAndNotify(applicationContext, merged, playSound = false)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DrawRefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "draw-refresh",
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }
    }
}
