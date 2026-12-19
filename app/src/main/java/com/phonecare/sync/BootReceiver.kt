package com.phonecare.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED ||
            intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            scheduleSync(context)
            val prefs = context.getSharedPreferences(MonitoringService.PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(MonitoringService.KEY_ENABLED, false)) {
                MonitoringService.start(context)
            }
        }
    }

    companion object {
        const val WORK_NAME = "phonecare_periodic_sync"

        fun scheduleSync(context: Context) {
            val request = PeriodicWorkRequestBuilder<DeviceSyncWorker>(
                15, TimeUnit.MINUTES
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
