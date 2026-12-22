package com.chapterplayer.data.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.util.concurrent.TimeUnit

private const val UNIQUE_NAME = "app-update"
private const val EVERY_HOURS = 12L

/** About twice a day: looks for a newer release (and fetches it ahead when the person chose that). It never installs. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    override suspend fun doWork(): Result {
        try {
            get<UpdateController>().checkAutomatically()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // A failed background check is tried again at the next run.
        }
        return Result.success()
    }
}

/** Queues the twice-a-day check once; the same call on every start keeps the existing schedule. */
fun scheduleUpdateChecks(context: Context) {
    val request = PeriodicWorkRequestBuilder<UpdateWorker>(EVERY_HOURS, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
}
