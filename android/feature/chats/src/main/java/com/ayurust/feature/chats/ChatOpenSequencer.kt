package com.ayurust.feature.chats

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Runs the cache-first open sequence for one conversation.
 *
 * The local page is requested immediately. The remote page runs in parallel and
 * is delivered only when it is still the newest request; a slow response for a
 * chat the user already left cannot overwrite the next chat. A failed or empty
 * remote read never marks the local history as exhausted.
 */
internal class ChatOpenSequencer<T>(private val scope: CoroutineScope) {

    private var generation = 0L
    private var remoteJob: Job? = null

    fun open(
        local: suspend () -> Unit,
        remote: suspend () -> T?,
        onRemote: (T) -> Unit,
    ) {
        val request = ++generation
        // The local read is deliberately started first and never waits for the
        // network. `loadInitial` owns the actual SQLite query.
        scope.launch { local() }
        remoteJob?.cancel()
        remoteJob = scope.launch {
            val result = try {
                remote()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (result != null && request == generation) {
                onRemote(result)
            }
        }
    }

    fun cancel() {
        generation++
        remoteJob?.cancel()
        remoteJob = null
    }
}
