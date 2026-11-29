package com.ayurust.feature.chats

import com.ayurust.data.model.StickerItem
import com.ayurust.data.model.StickerSet

/**
 * Pure decisions of the sticker-set preview screen.
 *
 * The grid is chunked here instead of relying on `LazyVerticalGrid` so the
 * layout can be checked on the JVM: one row is one chunk, four cells wide.
 */
object StickerPreviewLogic {

    /** Cells per grid row, matching Telegram's sticker picker. */
    const val COLUMNS = 4

    /** The server returns at most this many stickers; the UI knows the cap. */
    const val PREVIEW_LIMIT = 120

    /** Shown when a sticker has no emoji binding (older sets omit `alt`). */
    const val FALLBACK_EMOJI = "🙂"

    /**
     * Splits [items] into fixed-size rows of [columns] cells. A non-positive
     * column count or an empty list yields no rows, so the caller renders the
     * empty state instead of an invalid grid.
     */
    fun rows(items: List<StickerItem>, columns: Int = COLUMNS): List<List<StickerItem>> {
        if (columns <= 0 || items.isEmpty()) return emptyList()
        return items.chunked(columns)
    }

    /**
     * Text placeholder under a sticker: the trimmed emoji binding, or
     * [FALLBACK_EMOJI] when the set carries no `alt`.
     */
    fun caption(item: StickerItem): String =
        item.emoji.trim().ifEmpty { FALLBACK_EMOJI }

    /**
     * Width/height ratio of the cell. Telegram stickers are usually square, but
     * masks can be wide; a missing or zero size falls back to 1:1 so the grid
     * never divides by zero.
     */
    fun aspectRatio(item: StickerItem): Float {
        if (item.width <= 0 || item.height <= 0) return 1f
        return item.width.toFloat() / item.height.toFloat()
    }

    /** Whether [target] is already installed, judged by the loaded sets. */
    fun isInstalled(target: StickerSet, installed: List<StickerSet>): Boolean =
        installed.any { it.id == target.id }

    /**
     * The single install-button state:
     * - [StickerInstallState.INSTALLED] once the set is on the account;
     * - [StickerInstallState.INSTALLING] while the call is in flight;
     * - [StickerInstallState.UNAVAILABLE] until a preview has loaded (or after
     *   it failed), so a retry cannot race the fetch;
     * - [StickerInstallState.READY] when tapping would install it.
     */
    fun installState(
        installed: Boolean,
        installing: Boolean,
        loaded: Boolean,
    ): StickerInstallState = when {
        installed -> StickerInstallState.INSTALLED
        installing -> StickerInstallState.INSTALLING
        !loaded -> StickerInstallState.UNAVAILABLE
        else -> StickerInstallState.READY
    }

    /** A ready button is the only tappable state. */
    fun canInstall(state: StickerInstallState): Boolean =
        state == StickerInstallState.READY
}

/** Install-button states; the screen maps each one to text and enabled. */
enum class StickerInstallState { READY, INSTALLING, INSTALLED, UNAVAILABLE }
