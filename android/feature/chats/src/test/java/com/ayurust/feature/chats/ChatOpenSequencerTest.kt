package com.ayurust.feature.chats

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatOpenSequencerTest {

    @Test
    fun localPageIsRequestedBeforeSlowRemotePage() = runTest {
        val events = mutableListOf<String>()
        val sequencer = ChatOpenSequencer<List<String>>(this)
        sequencer.open(
            local = { events += "local" },
            remote = {
                delay(5_000)
                events += "remote"
                listOf("remote")
            },
            onRemote = { events += "applied" },
        )
        advanceUntilIdle()
        assertEquals(listOf("local", "remote", "applied"), events)
    }

    @Test
    fun offlineRemoteKeepsLocalPageAndDoesNotExhaust() = runTest {
        val events = mutableListOf<String>()
        val sequencer = ChatOpenSequencer<List<String>>(this)
        sequencer.open(
            local = { events += "local" },
            remote = { error("offline") },
            onRemote = { events += "applied" },
        )
        advanceUntilIdle()
        assertEquals(listOf("local"), events)
    }

    @Test
    fun rapidSwitchIgnoresStaleRemoteResponse() = runTest {
        val events = mutableListOf<String>()
        val sequencer = ChatOpenSequencer<List<String>>(this)
        sequencer.open(
            local = { events += "local-a" },
            remote = {
                delay(10_000)
                events += "remote-a"
                listOf("a")
            },
            onRemote = { events += "applied-a" },
        )
        sequencer.open(
            local = { events += "local-b" },
            remote = {
                events += "remote-b"
                listOf("b")
            },
            onRemote = { events += "applied-b" },
        )
        advanceUntilIdle()
        assertEquals(listOf("local-a", "local-b", "remote-b", "applied-b"), events)
    }

    @Test
    fun cancelDropsAnInFlightRemotePage() = runTest {
        val events = mutableListOf<String>()
        val sequencer = ChatOpenSequencer<List<String>>(this)
        sequencer.open(
            local = { events += "local" },
            remote = {
                delay(5_000)
                listOf("remote")
            },
            onRemote = { events += "applied" },
        )
        sequencer.cancel()
        advanceUntilIdle()
        assertEquals(listOf("local"), events)
    }
}
