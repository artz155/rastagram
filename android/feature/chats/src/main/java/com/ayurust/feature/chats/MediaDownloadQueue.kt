package com.ayurust.feature.chats

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Tracks media downloads by message id. The screen may be tapped repeatedly
 * while a file is loading; only the first call starts work. Ownership is
 * released in [finish], on cancellation, and by [cancelAll] when the screen is
 * cleared.
 */
class MediaDownloadQueue(private val scope: CoroutineScope) {

    private val jobs = mutableMapOf<Long, Job>()
    private val _activeIds = MutableStateFlow<Set<Long>>(emptySet())
    val activeIds: StateFlow<Set<Long>> = _activeIds.asStateFlow()

    /** Starts [block] for [id]; false when that id is already downloading. */
    fun start(id: Long, block: suspend () -> Unit): Boolean {
        if (jobs[id]?.isActive == true) return false
        _activeIds.update { it + id }
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                finish(id, job)
            }
        }
        jobs[id] = job
        job.start()
        return true
    }

    /** Releases an id after success or failure of [job]. */
    fun finish(id: Long, job: Job) {
        if (jobs[id] === job) {
            jobs.remove(id)
            _activeIds.update { it - id }
        }
    }

    /** Releases the currently tracked id, if any. */
    fun finish(id: Long) {
        jobs[id]?.let { finish(id, it) }
    }

    /** Cancels [id]; returns false when it was not running. */
    fun cancel(id: Long): Boolean {
        val job = jobs.remove(id) ?: return false
        job.cancel()
        _activeIds.update { it - id }
        return true
    }

    /** Cancels every transfer and returns the ids that were active. */
    fun cancelAll(): Set<Long> {
        val current = jobs.toMap()
        if (current.isEmpty()) return emptySet()
        jobs.clear()
        current.values.forEach { it.cancel() }
        _activeIds.value = emptySet()
        return current.keys
    }

    internal fun job(id: Long): Job? = jobs[id]
}
