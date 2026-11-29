package com.ayurust.feature.chats.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStateMachineTest {

    private var clock = 1_000L
    private val machine = CallStateMachine(now = { clock })

    private fun startActive() {
        machine.onEvent(CallEvent.Outbound)
        machine.onEvent(CallEvent.Connected)
    }

    @Test
    fun outboundFromIdleStartsDialing() {
        assertEquals(CallState.Dialing, machine.onEvent(CallEvent.Outbound))
    }

    @Test
    fun incomingFromIdleStartsRinging() {
        assertEquals(CallState.Ringing, machine.onEvent(CallEvent.Incoming))
    }

    @Test
    fun acceptMovesRingingToConnectingThenActive() {
        machine.onEvent(CallEvent.Incoming)
        assertEquals(CallState.Connecting, machine.onEvent(CallEvent.Accept))
        assertEquals(CallState.Active, machine.onEvent(CallEvent.Connected))
    }

    @Test
    fun declineEndsRingingWithReason() {
        machine.onEvent(CallEvent.Incoming)
        assertEquals(CallState.Ended, machine.onEvent(CallEvent.Decline))
        assertEquals("declined", machine.endedReason)
    }

    @Test
    fun endFromIdleIsIgnored() {
        assertEquals(CallState.Idle, machine.onEvent(CallEvent.End))
        assertEquals(null, machine.endedReason)
    }

    @Test
    fun outboundConnectedBecomesActive() {
        startActive()
        assertEquals(CallState.Active, machine.state)
    }

    @Test
    fun durationUsesInjectedClock() {
        startActive()
        clock = 4_500L
        assertEquals(3_500L, machine.durationMillis)
    }

    @Test
    fun durationIsZeroBeforeActive() {
        machine.onEvent(CallEvent.Outbound)
        clock = 9_000L
        assertEquals(0L, machine.durationMillis)
    }

    @Test
    fun reconnectKeepsActiveDurationRunning() {
        startActive()
        clock = 2_000L
        machine.onEvent(CallEvent.Reconnect)
        assertEquals(CallState.Reconnecting, machine.state)
        clock = 5_000L
        assertEquals(4_000L, machine.durationMillis)
        assertEquals(CallState.Active, machine.onEvent(CallEvent.Connected))
        assertEquals(4_000L, machine.durationMillis)
    }

    @Test
    fun disconnectedFromActiveEntersReconnecting() {
        startActive()
        assertEquals(CallState.Reconnecting, machine.onEvent(CallEvent.Disconnected))
    }

    @Test
    fun disconnectedWhileReconnectingStaysReconnecting() {
        startActive()
        machine.onEvent(CallEvent.Disconnected)
        assertEquals(CallState.Reconnecting, machine.onEvent(CallEvent.Disconnected))
    }

    @Test
    fun disconnectedWhileConnectingEndsCall() {
        machine.onEvent(CallEvent.Incoming)
        machine.onEvent(CallEvent.Accept)
        assertEquals(CallState.Ended, machine.onEvent(CallEvent.Disconnected))
        assertEquals("disconnected", machine.endedReason)
    }

    @Test
    fun disconnectedWhileDialingEndsCall() {
        machine.onEvent(CallEvent.Outbound)
        assertEquals(CallState.Ended, machine.onEvent(CallEvent.Disconnected))
    }

    @Test
    fun acceptDuringOutgoingDialingIsIgnored() {
        machine.onEvent(CallEvent.Outbound)
        assertEquals(CallState.Dialing, machine.onEvent(CallEvent.Accept))
    }

    @Test
    fun reconnectFromIdleIsIgnored() {
        assertEquals(CallState.Idle, machine.onEvent(CallEvent.Reconnect))
    }

    @Test
    fun endFreezesDuration() {
        startActive()
        clock = 3_000L
        machine.onEvent(CallEvent.End)
        clock = 9_000L
        assertEquals(CallState.Ended, machine.state)
        assertEquals(2_000L, machine.durationMillis)
    }

    @Test
    fun endIsIdempotent() {
        startActive()
        clock = 3_000L
        machine.onEvent(CallEvent.End)
        clock = 8_000L
        machine.onEvent(CallEvent.End)
        assertEquals(CallState.Ended, machine.state)
        assertEquals(2_000L, machine.durationMillis)
    }

    @Test
    fun invalidAcceptInIdleIsIgnored() {
        assertEquals(CallState.Idle, machine.onEvent(CallEvent.Accept))
    }

    @Test
    fun declineDialingEndsCall() {
        machine.onEvent(CallEvent.Outbound)
        assertEquals(CallState.Ended, machine.onEvent(CallEvent.Decline))
    }

    @Test
    fun muteTogglesOnlyDuringACall() {
        machine.toggleMute()
        assertFalse(machine.muted)
        startActive()
        machine.toggleMute()
        assertTrue(machine.muted)
        machine.toggleMute()
        assertFalse(machine.muted)
    }

    @Test
    fun muteStopsAfterEnd() {
        startActive()
        machine.onEvent(CallEvent.End)
        machine.toggleMute()
        assertFalse(machine.muted)
    }

    @Test
    fun speakerTogglesDuringActiveCall() {
        startActive()
        machine.toggleSpeaker()
        assertTrue(machine.speaker)
        machine.toggleSpeaker()
        assertFalse(machine.speaker)
    }
}

class GroupCallStateMachineTest {

    private val machine = GroupCallStateMachine(maxParticipants = 100)

    private fun joined() {
        machine.onEvent(GroupCallEvent.Join)
        machine.onEvent(GroupCallEvent.Joined)
    }

    @Test
    fun joinThenJoinedReachesJoined() {
        machine.onEvent(GroupCallEvent.Join)
        assertEquals(GroupCallState.Joining, machine.snapshot.state)
        assertEquals(
            GroupCallState.Joined,
            machine.onEvent(GroupCallEvent.Joined).state,
        )
    }

    @Test
    fun participantsAreSortedById() {
        joined()
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(7, "Seven")))
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(2, "Two")))
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(5, "Five")))
        assertEquals(listOf(2L, 5L, 7L), machine.snapshot.participants.map { it.id })
    }

    @Test
    fun duplicateParticipantIsIgnored() {
        joined()
        val participant = CallParticipant(2, "Two")
        machine.onEvent(GroupCallEvent.ParticipantJoined(participant))
        machine.onEvent(GroupCallEvent.ParticipantJoined(participant.copy(name = "Again")))
        assertEquals(listOf(participant), machine.snapshot.participants)
        assertEquals(1, machine.ignoredEvents)
    }

    @Test
    fun participantUpdateChangesNameAndMute() {
        joined()
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(2, "Two")))
        machine.onEvent(
            GroupCallEvent.ParticipantUpdated(CallParticipant(2, "Two renamed", muted = true)),
        )
        val participant = machine.snapshot.participants.single()
        assertEquals("Two renamed", participant.name)
        assertTrue(participant.muted)
    }

    @Test
    fun updateForUnknownParticipantIsIgnored() {
        joined()
        machine.onEvent(GroupCallEvent.ParticipantUpdated(CallParticipant(9, "Nine")))
        assertTrue(machine.snapshot.participants.isEmpty())
        assertEquals(1, machine.ignoredEvents)
    }

    @Test
    fun participantCapKeepsFirstHundred() {
        joined()
        for (id in 1L..100L) {
            machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(id, "P$id")))
        }
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(101, "Extra")))
        assertEquals(100, machine.snapshot.participants.size)
        assertEquals(1, machine.ignoredEvents)
        assertFalse(machine.snapshot.participants.any { it.id == 101L })
    }

    @Test
    fun participantLeaveRemovesOnlyThatMember() {
        joined()
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(2, "Two")))
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(3, "Three")))
        machine.onEvent(GroupCallEvent.ParticipantLeft(2))
        assertEquals(listOf(3L), machine.snapshot.participants.map { it.id })
    }

    @Test
    fun joinFromJoinedIsIgnored() {
        joined()
        machine.onEvent(GroupCallEvent.Join)
        assertEquals(GroupCallState.Joined, machine.snapshot.state)
        assertEquals(1, machine.ignoredEvents)
    }

    @Test
    fun connectionLossAndRestoreKeepParticipantsAndMute() {
        joined()
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(2, "Two")))
        machine.onEvent(GroupCallEvent.ToggleLocalMute)
        machine.onEvent(GroupCallEvent.ConnectionLost)
        assertEquals(GroupCallState.Reconnecting, machine.snapshot.state)
        assertEquals(1, machine.snapshot.participants.size)
        assertTrue(machine.snapshot.localMuted)
        machine.onEvent(GroupCallEvent.ConnectionRestored)
        assertEquals(GroupCallState.Joined, machine.snapshot.state)
        assertTrue(machine.snapshot.localMuted)
    }

    @Test
    fun restoreWithoutLossIsIgnored() {
        joined()
        machine.onEvent(GroupCallEvent.ConnectionRestored)
        assertEquals(GroupCallState.Joined, machine.snapshot.state)
    }

    @Test
    fun connectionLossWhileJoiningIsIgnored() {
        machine.onEvent(GroupCallEvent.Join)
        machine.onEvent(GroupCallEvent.ConnectionLost)
        assertEquals(GroupCallState.Joining, machine.snapshot.state)
        assertEquals(1, machine.ignoredEvents)
    }

    @Test
    fun localMuteOnlyTogglesInJoinedOrReconnecting() {
        machine.onEvent(GroupCallEvent.ToggleLocalMute)
        assertFalse(machine.snapshot.localMuted)
        joined()
        machine.onEvent(GroupCallEvent.ToggleLocalMute)
        assertTrue(machine.snapshot.localMuted)
    }

    @Test
    fun leaveResetsParticipantsAndMute() {
        joined()
        machine.onEvent(GroupCallEvent.ParticipantJoined(CallParticipant(2, "Two")))
        machine.onEvent(GroupCallEvent.ToggleLocalMute)
        val left = machine.onEvent(GroupCallEvent.Leave)
        assertEquals(GroupCallState.Left, left.state)
        assertTrue(left.participants.isEmpty())
        assertFalse(left.localMuted)
    }

    @Test
    fun leaveFromLeftIsIgnored() {
        joined()
        machine.onEvent(GroupCallEvent.Leave)
        machine.onEvent(GroupCallEvent.Leave)
        assertEquals(GroupCallState.Left, machine.snapshot.state)
        assertEquals(1, machine.ignoredEvents)
    }
}
