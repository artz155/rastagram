package com.ayurust.data.repository

import com.ayurust.data.model.StoryPeer
import com.ayurust.data.model.StoryViewer

/**
 * The story operations the viewer needs. [TelegramRepository] implements it;
 * the interface exists so the viewer state machine can be exercised with a
 * controllable gateway in JVM tests.
 */
interface StoriesGateway {
    suspend fun stories(): Result<List<StoryPeer>>

    /** Returns `false` when Ghost Mode suppressed the receipt. */
    suspend fun readStories(peerId: Long, maxId: Long): Result<Boolean>

    suspend fun downloadStoryMedia(peerId: Long, storyId: Long, path: String): Result<Long>

    suspend fun reactToStory(peerId: Long, storyId: Long, emoticon: String?): Result<Unit>

    /** Sends a text reply to a story; `false` when the core refused to send it. */
    suspend fun replyToStory(peerId: Long, storyId: Long, text: String): Result<Boolean>

    suspend fun sendStory(
        path: String,
        isVideo: Boolean,
        caption: String,
        durationSecs: Int,
        width: Int,
        height: Int,
    ): Result<Unit>

    /** Publishes a story with a caption and privacy; returns its server id. */
    suspend fun postStory(
        kind: String,
        path: String,
        caption: String,
        privacy: String,
    ): Result<Long>

    suspend fun storyViewers(peerId: Long, storyId: Long): Result<List<StoryViewer>>
}
