package com.ayurust.app.update

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One bounded update check per JobScheduler wake-up. JobService callbacks run
 * on the main thread, so all lifecycle state is mutated there; only the
 * network work is dispatched to IO.
 */
class UpdateJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var activeParams: JobParameters? = null
    private var generation = 0

    override fun onStartJob(params: JobParameters): Boolean {
        // A previous run is still alive: report "not finished" without
        // touching jobFinished, otherwise the system gets two completions.
        if (work?.isActive == true) return false

        val checker = UpdateChecker(applicationContext)
        val feedUrl = checker.manifestUrl.trim()
        if (feedUrl.isEmpty()) return false

        val runId = ++generation
        activeParams = params
        work = scope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    checker.check(feedUrl).getOrNull()
                }
                if (info != null && generation == runId) {
                    val currentFeed = UpdateChecker(applicationContext).manifestUrl.trim()
                    if (currentFeed == feedUrl) {
                        withContext(Dispatchers.IO) {
                            UpdateNotifier.postIfNeeded(
                                applicationContext,
                                info,
                                feedUrl,
                            )
                        }
                    }
                }
            } finally {
                // A stop/destroy bumps the generation, so a stale completion
                // can never finish or clear a newer run.
                finish(runId)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        generation++
        work?.cancel()
        work = null
        activeParams = null
        return false
    }

    override fun onDestroy() {
        generation++
        work?.cancel()
        work = null
        activeParams = null
        scope.cancel()
        super.onDestroy()
    }

    private fun finish(runId: Int) {
        if (runId != generation) return
        val params = activeParams ?: return
        activeParams = null
        work = null
        jobFinished(params, false)
    }
}
