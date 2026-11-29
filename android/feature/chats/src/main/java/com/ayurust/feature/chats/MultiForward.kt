package com.ayurust.feature.chats

import kotlinx.coroutines.CancellationException

/** Result of forwarding the same message set to several chats. */
data class ForwardOutcome(
    val sent: Int,
    val failed: Int,
    val firstError: String?,
)

/**
 * Runs one forward request per unique target, preserving the caller's order.
 * A failing target never stops the remaining targets.
 */
class MultiForward {

    suspend fun execute(
        targetIds: List<Long>,
        send: suspend (Long) -> Result<Unit>,
    ): ForwardOutcome {
        val unique = LinkedHashSet(targetIds)
        var sent = 0
        var failed = 0
        var firstError: String? = null
        for (target in unique) {
            val result = try {
                send(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
            if (result.isSuccess) {
                sent += 1
            } else {
                failed += 1
                if (firstError == null) {
                    firstError = result.exceptionOrNull()?.message ?: "forward failed"
                }
            }
        }
        return ForwardOutcome(sent = sent, failed = failed, firstError = firstError)
    }
}
