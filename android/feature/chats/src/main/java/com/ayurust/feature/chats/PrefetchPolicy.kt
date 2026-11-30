package com.ayurust.feature.chats

import com.ayurust.data.model.Sticker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Every request a conversation makes when it opens. The history and the
 * composer permission are needed to paint the screen; the rest only decorates
 * it and is therefore deferred.
 */
enum class ChatStartupLoad {
    /** Newest history page; without it the screen has nothing to show. */
    HISTORY,

    /** Whether the account may post; a read-only channel hides the composer. */
    CAN_POST,

    /** Author display names for group bubbles. */
    PARTICIPANTS,

    /** Slash commands advertised by a bot in this chat. */
    BOT_COMMANDS,

    /** Pinned message shown above the history. */
    PINNED_MESSAGE,
}

/**
 * Ordering of the chat-open requests.
 *
 * The old code started eight calls at once, so the history page competed with
 * metadata it does not need. Here the critical pair starts immediately and the
 * optional calls wait for the first page, then run one at a time with a gap.
 */
object ChatStartupPolicy {

    /** Started as soon as the screen is created. */
    val immediate: List<ChatStartupLoad> = listOf(
        ChatStartupLoad.HISTORY,
        ChatStartupLoad.CAN_POST,
    )

    /** Started after the first page, in this order, spaced by [secondaryDelay]. */
    val deferred: List<ChatStartupLoad> = listOf(
        ChatStartupLoad.PARTICIPANTS,
        ChatStartupLoad.BOT_COMMANDS,
        ChatStartupLoad.PINNED_MESSAGE,
    )

    /** Quiet period after the first page before the first optional request. */
    const val SECONDARY_INITIAL_DELAY_MS = 350L

    /** Gap between two optional requests so the bridge is not hit by a burst. */
    const val SECONDARY_GAP_MS = 200L

    /** Upper bound for waiting on the first page before optional loads start. */
    const val FIRST_PAGE_WAIT_MS = 6_000L

    /** How often typing is polled while the chat is visible. */
    const val TYPING_POLL_INTERVAL_MS = 1_500L

    /** Gate re-check interval while the first page is still loading. */
    const val TYPING_GATE_POLL_MS = 50L

    /** Delay before the optional load at [index] of [deferred]. */
    fun secondaryDelay(index: Int): Long =
        SECONDARY_INITIAL_DELAY_MS + SECONDARY_GAP_MS * index.coerceAtLeast(0)

    /**
     * Typing is header decoration: it is polled only once the history is on
     * screen and the app is in the foreground, and it stops with the app.
     */
    fun pollTyping(firstPageLoaded: Boolean, appInForeground: Boolean): Boolean =
        firstPageLoaded && appInForeground
}

/** Budget of the sticker-preview prefetch. */
object StickerPrefetchPolicy {

    /** Previews visible in the grid without scrolling (5 columns, 5 rows). */
    const val VISIBLE_SLOTS = 25

    /** Downloads running at the same time. */
    const val MAX_PARALLEL = 4

    /**
     * How long the panel has to stay open before the previews below the first
     * screen are fetched. A quick tap on a recent sticker then costs nothing.
     */
    const val DEFERRED_BATCH_DELAY_MS = 1_200L
}

/** Sticker previews split by when the panel can show them. */
data class StickerPrefetchPlan(
    val visible: List<Sticker>,
    val deferred: List<Sticker>,
) {
    val isEmpty: Boolean get() = visible.isEmpty() && deferred.isEmpty()
}

/**
 * Stickers whose media is not on disk yet, in server order.
 *
 * Static stickers are skipped when any preview exists. Animated stickers are
 * only skipped when their full TGS/WebM file exists: a legacy WebP thumbnail
 * cannot animate, so it must not hide the full download. Duplicate ids are
 * downloaded once even when the server repeats a sticker, and the first
 * [visibleSlots] missing entries are separated so the visible grid fills first.
 */
fun stickerPrefetchPlan(
    stickers: List<Sticker>,
    cachedIds: Set<Long>,
    fullMediaIds: Set<Long> = emptySet(),
    visibleSlots: Int = StickerPrefetchPolicy.VISIBLE_SLOTS,
): StickerPrefetchPlan {
    require(visibleSlots >= 0) { "visibleSlots must not be negative" }
    val missing = ArrayList<Sticker>(stickers.size)
    val seen = HashSet<Long>(stickers.size)
    stickers.forEach { sticker ->
        if (!seen.add(sticker.id)) return@forEach
        if (sticker.animated) {
            if (sticker.id in fullMediaIds) return@forEach
        } else if (sticker.id in cachedIds) {
            return@forEach
        }
        missing += sticker
    }
    return StickerPrefetchPlan(
        visible = missing.take(visibleSlots),
        deferred = missing.drop(visibleSlots),
    )
}

/**
 * Runs [worker] for every item with at most [maxParallel] calls in flight and
 * reports each result as it lands. The caller's cancellation cancels the whole
 * batch, so closing the panel or the ViewModel stops pending downloads.
 *
 * A failing item is skipped instead of failing the batch; cancellation is still
 * propagated. Items are started in list order and the semaphore is fair, so the
 * first entries of the list get the free permits first.
 */
suspend fun <T, R : Any> prefetchWithLimit(
    items: List<T>,
    maxParallel: Int,
    worker: suspend (T) -> R?,
    onResult: (T, R) -> Unit,
) = coroutineScope {
    if (items.isEmpty() || maxParallel <= 0) return@coroutineScope
    val permits = Semaphore(maxParallel)
    items.map { item ->
        async {
            permits.withPermit {
                val result = try {
                    worker(item)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (result != null) onResult(item, result)
            }
        }
    }.awaitAll()
}
