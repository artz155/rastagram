package com.ayurust.feature.chats.calls

/**
 * Pure 1:1 call state machine. No Android, coroutines, timers or I/O; the
 * caller drives it from signaling events and supplies the clock.
 */
enum class CallState {
    Idle,
    Dialing,
    Ringing,
    Connecting,
    Active,
    Reconnecting,
    Ended,
}

sealed interface CallEvent {
    data object Outbound : CallEvent
    data object Incoming : CallEvent
    data object Accept : CallEvent
    data object Decline : CallEvent
    data object Connected : CallEvent
    data object Reconnect : CallEvent
    data object Disconnected : CallEvent
    data object End : CallEvent
}

class CallStateMachine(
    private val now: () -> Long = System::currentTimeMillis,
) {
    var state: CallState = CallState.Idle
        private set

    var muted: Boolean = false
        private set

    var speaker: Boolean = false
        private set

    var endedReason: String? = null
        private set

    private var activeSince: Long? = null
    private var endedAt: Long? = null

    val durationMillis: Long
        get() {
            val started = activeSince ?: return 0L
            return ((endedAt ?: now()) - started).coerceAtLeast(0L)
        }

    /** Applies one event and returns the resulting state. */
    fun onEvent(event: CallEvent): CallState {
        when (event) {
            CallEvent.Outbound -> if (state == CallState.Idle) state = CallState.Dialing
            CallEvent.Incoming -> if (state == CallState.Idle) state = CallState.Ringing
            CallEvent.Accept -> when (state) {
                CallState.Ringing -> state = CallState.Connecting
                else -> Unit
            }
            CallEvent.Decline -> when (state) {
                CallState.Ringing, CallState.Dialing -> finish("declined")
                else -> Unit
            }
            CallEvent.Connected -> when (state) {
                CallState.Dialing,
                CallState.Connecting,
                CallState.Reconnecting,
                CallState.Active -> {
                    if (state != CallState.Active) {
                        activeSince = activeSince ?: now()
                        endedAt = null
                    }
                    state = CallState.Active
                }
                else -> Unit
            }
            CallEvent.Reconnect -> when (state) {
                CallState.Active -> state = CallState.Reconnecting
                else -> Unit
            }
            CallEvent.Disconnected -> when (state) {
                CallState.Active -> state = CallState.Reconnecting
                CallState.Reconnecting -> Unit
                CallState.Dialing, CallState.Ringing, CallState.Connecting ->
                    finish("disconnected")
                else -> Unit
            }
            CallEvent.End -> when (state) {
                CallState.Idle, CallState.Ended -> Unit
                else -> finish("ended")
            }
        }
        return state
    }

    fun toggleMute() {
        if (state != CallState.Idle && state != CallState.Ended) muted = !muted
    }

    fun toggleSpeaker() {
        if (state != CallState.Idle && state != CallState.Ended) speaker = !speaker
    }

    private fun finish(reason: String) {
        endedReason = reason
        endedAt = now()
        state = CallState.Ended
    }
}
