package com.ayurust.feature.chats.calls

/** One remote member of a group call, as seen by the local participant. */
data class CallParticipant(
    val id: Long,
    val name: String,
    val muted: Boolean = false,
)

data class GroupCallSnapshot(
    val state: GroupCallState = GroupCallState.Idle,
    val participants: List<CallParticipant> = emptyList(),
    val localMuted: Boolean = false,
)

enum class GroupCallState {
    Idle,
    Joining,
    Joined,
    Reconnecting,
    Left,
}

sealed interface GroupCallEvent {
    data object Join : GroupCallEvent
    data object Joined : GroupCallEvent
    data class ParticipantJoined(val participant: CallParticipant) : GroupCallEvent
    data class ParticipantLeft(val id: Long) : GroupCallEvent
    data class ParticipantUpdated(val participant: CallParticipant) : GroupCallEvent
    data object ToggleLocalMute : GroupCallEvent
    data object ConnectionLost : GroupCallEvent
    data object ConnectionRestored : GroupCallEvent
    data object Leave : GroupCallEvent
}

/**
 * Pure group-call state machine. Participant order is the numeric id order, so
 * signaling arrival order can never shuffle the UI. The cap is applied to the
 * number of remote members; extra joins are ignored deterministically.
 */
class GroupCallStateMachine(private val maxParticipants: Int = 100) {

    var snapshot: GroupCallSnapshot = GroupCallSnapshot()
        private set

    var ignoredEvents: Int = 0
        private set

    fun onEvent(event: GroupCallEvent): GroupCallSnapshot {
        val current = snapshot
        snapshot = when (event) {
            GroupCallEvent.Join -> when (current.state) {
                GroupCallState.Idle -> current.copy(state = GroupCallState.Joining)
                else -> ignore(current)
            }
            GroupCallEvent.Joined -> when (current.state) {
                GroupCallState.Joining, GroupCallState.Reconnecting ->
                    current.copy(state = GroupCallState.Joined)
                else -> ignore(current)
            }
            is GroupCallEvent.ParticipantJoined -> {
                if (current.state != GroupCallState.Joined ||
                    current.participants.size >= maxParticipants ||
                    current.participants.any { it.id == event.participant.id }
                ) {
                    ignore(current)
                } else {
                    current.copy(
                        participants = (current.participants + event.participant)
                            .sortedBy { it.id },
                    )
                }
            }
            is GroupCallEvent.ParticipantLeft -> {
                if (current.state != GroupCallState.Joined) {
                    ignore(current)
                } else {
                    current.copy(participants = current.participants.filterNot {
                        it.id == event.id
                    })
                }
            }
            is GroupCallEvent.ParticipantUpdated -> {
                if (current.state != GroupCallState.Joined ||
                    current.participants.none { it.id == event.participant.id }
                ) {
                    ignore(current)
                } else {
                    current.copy(
                        participants = current.participants.map {
                            if (it.id == event.participant.id) event.participant else it
                        },
                    )
                }
            }
            GroupCallEvent.ToggleLocalMute -> {
                if (current.state == GroupCallState.Joined ||
                    current.state == GroupCallState.Reconnecting
                ) {
                    current.copy(localMuted = !current.localMuted)
                } else {
                    ignore(current)
                }
            }
            GroupCallEvent.ConnectionLost -> when (current.state) {
                GroupCallState.Joined -> current.copy(state = GroupCallState.Reconnecting)
                else -> ignore(current)
            }
            GroupCallEvent.ConnectionRestored -> when (current.state) {
                GroupCallState.Reconnecting -> current.copy(state = GroupCallState.Joined)
                GroupCallState.Joined -> current
                else -> ignore(current)
            }
            GroupCallEvent.Leave -> when (current.state) {
                GroupCallState.Idle, GroupCallState.Left -> ignore(current)
                else -> current.copy(
                    state = GroupCallState.Left,
                    participants = emptyList(),
                    localMuted = false,
                )
            }
        }
        return snapshot
    }

    private fun ignore(current: GroupCallSnapshot): GroupCallSnapshot {
        ignoredEvents += 1
        return current
    }
}
