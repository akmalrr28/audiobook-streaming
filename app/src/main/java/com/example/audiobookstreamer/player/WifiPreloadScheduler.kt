package com.example.audiobookstreamer.player

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules or cancels Wi-Fi-only background preloading without requiring the device to be charging.
 */
object WifiPreloadScheduler {
    private const val PERIODIC_WORK_NAME = "audiobook_wifi_preload_periodic"
    private const val IMMEDIATE_WORK_NAME = "audiobook_wifi_preload_now"
    private const val PERIODIC_INTERVAL_HOURS = 6L

    private fun buildWifiConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .build()

    fun syncSchedule(context: Context, enabled: Boolean) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME)
            return
        }

        val constraints = buildWifiConstraints()
        val periodicRequest = PeriodicWorkRequestBuilder<WifiPreloadWorker>(
            PERIODIC_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            periodicRequest
        )
    }

    fun enqueueImmediateIfEnabled(context: Context, enabled: Boolean) {
        if (!enabled) return
        val workManager = WorkManager.getInstance(context.applicationContext)
        val oneTimeRequest = OneTimeWorkRequestBuilder<WifiPreloadWorker>()
            .setConstraints(buildWifiConstraints())
            .build()
        workManager.enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            oneTimeRequest
        )
    }
}
