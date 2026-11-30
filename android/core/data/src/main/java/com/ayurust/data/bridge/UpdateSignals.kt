package com.ayurust.data.bridge

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Bridges UniFFI update callbacks into Kotlin flows.
 *
 * The Rust update thread must never block on a slow collector. Events are
 * chat ids, so a bounded buffer that drops the oldest entries is safe: a later
 * event for the same chat supersedes it, and the foreground reconcile remains
 * the final recovery path. A 256-entry buffer covers realistic bursts
 * (albums, forwards, read-receipt storms) without letting an inactive app grow
 * an unbounded queue.
 */
internal class UpdateSignals(bufferCapacity: Int = DEFAULT_BUFFER) {

    private val _readUpdates = MutableSharedFlow<Long>(
        extraBufferCapacity = bufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val readUpdates: SharedFlow<Long> = _readUpdates.asSharedFlow()

    private val _messageUpdates = MutableSharedFlow<Long>(
        extraBufferCapacity = bufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val messageUpdates: SharedFlow<Long> = _messageUpdates.asSharedFlow()

    fun onReadUpdate(chatId: Long) {
        _readUpdates.tryEmit(chatId)
    }

    fun onMessageUpdate(chatId: Long) {
        _messageUpdates.tryEmit(chatId)
    }

    companion object {
        const val DEFAULT_BUFFER = 256
    }
}
