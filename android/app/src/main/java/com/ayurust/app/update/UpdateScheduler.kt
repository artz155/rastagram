package com.ayurust.app.update

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import com.ayurust.app.BuildConfig

/**
 * Owns the single background update-check job. JobScheduler persists the job
 * across reboots because RECEIVE_BOOT_COMPLETED is declared and the job is
 * marked persisted; no broadcast receiver is needed.
 */
object UpdateScheduler {

    private const val JOB_ID = 0x4159
    private const val INTERVAL_MS = 60L * 60L * 1000L
    private const val FLEX_MS = 15L * 60L * 1000L

    fun schedule(context: Context) {
        val app = context.applicationContext
        val feed = UpdateChecker(app).manifestUrl.trim()
        if (feed.isEmpty()) {
            cancel(app)
            return
        }
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val requiredNetwork = requiredNetworkType(feed)
        val pending = scheduler.getPendingJob(JOB_ID)
        if (pending != null && pending.networkType == requiredNetwork) return
        if (pending != null) scheduler.cancel(JOB_ID)
        val job = JobInfo.Builder(
            JOB_ID,
            ComponentName(app, UpdateJobService::class.java),
        )
            .setPeriodic(INTERVAL_MS, FLEX_MS)
            .setRequiredNetworkType(requiredNetwork)
            .setPersisted(true)
            .build()
        scheduler.schedule(job)
    }

    fun cancel(context: Context) {
        context.applicationContext
            .getSystemService(JobScheduler::class.java)
            ?.cancel(JOB_ID)
    }

    /** Home feeds wait for an unmetered network; any other feed accepts mobile data. */
    private fun requiredNetworkType(feed: String): Int =
        if (UpdatePolicy.prefersUnmetered(feed, BuildConfig.AYU_UPDATE_LAN_HOST)) {
            JobInfo.NETWORK_TYPE_UNMETERED
        } else {
            JobInfo.NETWORK_TYPE_ANY
        }
}
