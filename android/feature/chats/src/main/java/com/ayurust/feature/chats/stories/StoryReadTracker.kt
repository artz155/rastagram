package com.ayurust.feature.chats.stories

import com.ayurust.data.model.StoryPeer

/** Outcome of the last read-receipt attempt for the story on screen. */
enum class StoryReadStatus {
    /** No attempt yet: just opened or the view has changed. */
    IDLE,

    /** The core sent `stories.readStories` and Telegram acknowledged it. */
    SENT,

    /** The core skipped the call because Ghost Mode hides story views. */
    SUPPRESSED,

    /** The call failed (no session, transport, server). Not a Ghost decision. */
    FAILED,
}

/**
 * Identity of the story the viewer is showing.
 *
 * [maxReadId] is the story id reported as `max_read_id`. It is kept on the view
 * so a response can be matched to the exact story that caused it.
 */
data class StoryReadView(
    val peerId: Long,
    val storyId: Long,
    val maxReadId: Long,
)

/**
 * Owns the read receipt of the visible story and nothing else.
 *
 * The tracker is deliberately free of Android and repository types: the caller
 * injects the suspend [send] call, and tests drive it with a controllable
 * response. A response is applied only while the same view is still current; a
 * late answer for a story the user already swiped away from (or reopened) is
 * dropped instead of relabelling the screen.
 */
class StoryReadTracker(
    private val send: suspend (StoryReadView) -> Result<Boolean>,
) {

    private var current: StoryReadView? = null
    private var generation = 0L

    var status: StoryReadStatus = StoryReadStatus.IDLE
        private set

    /** Human-readable reason of the last [StoryReadStatus.FAILED]. */
    var failure: String? = null
        private set

    /** The story this tracker is bound to, `null` after [leave]. */
    fun view(): StoryReadView? = current

    /** Binds the tracker to a newly visible story and clears the previous result. */
    fun enter(view: StoryReadView) {
        current = view
        generation += 1
        status = StoryReadStatus.IDLE
        failure = null
    }

    /** Called when the viewer closes; later responses must not touch the UI. */
    fun leave() {
        current = null
        generation += 1
        status = StoryReadStatus.IDLE
        failure = null
    }

    fun isCurrent(view: StoryReadView): Boolean = current == view

    /**
     * Sends the receipt for [view] when it is still on screen. Returns `null`
     * when the view changed while the request was running.
     */
    suspend fun mark(view: StoryReadView): StoryReadStatus? {
        if (current != view) return null
        val token = generation
        val result: Result<Boolean> = try {
            send(view)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
        if (token != generation || current != view) return null
        val next = result.fold(
            onSuccess = { sent ->
                if (sent) StoryReadStatus.SENT else StoryReadStatus.SUPPRESSED
            },
            onFailure = { error ->
                failure = error.message
                    ?: error::class.simpleName
                    ?: "read receipt failed"
                StoryReadStatus.FAILED
            },
        )
        status = next
        return next
    }
}

/**
 * Merges a server refresh into the local story list without losing local read
 * progress.
 *
 * Peer `maxReadId` never decreases (the server can answer with an older value
 * while a receipt is still queued) and stories below the merged mark stay
 * viewed. The remote list remains the source of truth for which stories exist.
 */
fun mergeStoryPeers(
    local: List<StoryPeer>,
    remote: List<StoryPeer>,
): List<StoryPeer> {
    val localById = local.associateBy { it.peerId }
    return remote.map { incoming ->
        val previous = localById[incoming.peerId]
        val maxReadId = maxOf(previous?.maxReadId ?: 0L, incoming.maxReadId)
        incoming.copy(
            maxReadId = maxReadId,
            stories = incoming.stories.map { story ->
                if (story.viewed || story.id <= maxReadId) {
                    story.copy(viewed = true)
                } else {
                    story
                }
            },
        )
    }
}

/** The story currently occupying the viewer slot, if any. */
fun currentStoryView(state: StoriesUiState): StoryReadView? {
    val peerId = state.activePeerId ?: return null
    val peer = state.peers.firstOrNull { it.peerId == peerId } ?: return null
    val story = peer.stories.getOrNull(state.index) ?: return null
    return StoryReadView(peerId, story.id, story.id)
}

/**
 * Outcome of merging a server refresh into an open viewer.
 *
 * [viewChanged] is true when the story in the slot is no longer the one the
 * read receipt belongs to: another story now sits at the same index, the list
 * shrank, or the author disappeared. In that case [keepReadStatus] is false and
 * the caller must re-bind the receipt instead of showing the old status.
 */
data class StoryRefresh(
    val peers: List<StoryPeer>,
    val activePeerId: Long?,
    val index: Int,
    val viewChanged: Boolean,
    val keepReadStatus: Boolean,
)

/**
 * Merges [remote] into the open viewer without losing local read progress and
 * without carrying a read status over to a different story.
 */
fun applyStoryRefresh(current: StoriesUiState, remote: List<StoryPeer>): StoryRefresh {
    val merged = mergeStoryPeers(current.peers, remote)
    val activeId = current.activePeerId
    if (activeId == null) {
        return StoryRefresh(merged, null, current.index, viewChanged = false, keepReadStatus = true)
    }
    val active = merged.firstOrNull { it.peerId == activeId }
    if (active == null || active.stories.isEmpty()) {
        // The author has no active stories any more (expired or removed while
        // the viewer was open); the viewer must close instead of showing an
        // empty slot with the previous receipt attached.
        return StoryRefresh(merged, null, 0, viewChanged = true, keepReadStatus = false)
    }
    val index = current.index.coerceIn(0, (active.stories.size - 1).coerceAtLeast(0))
    val story = active.stories.getOrNull(index)
    val previous = currentStoryView(current)
    val sameView = story != null &&
        previous != null &&
        previous.peerId == active.peerId &&
        previous.storyId == story.id
    return StoryRefresh(
        peers = merged,
        activePeerId = activeId,
        index = index,
        viewChanged = !sameView,
        keepReadStatus = sameView,
    )
}
