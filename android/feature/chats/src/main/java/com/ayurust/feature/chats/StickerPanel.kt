package com.ayurust.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayurust.data.model.Sticker
import com.ayurust.data.model.StickerSet
import com.ayurust.feature.chats.media.AnimatedEmojiItem
import com.ayurust.feature.chats.media.AnimatedEmojiPicker
import com.ayurust.feature.chats.media.AnimatedStickerImage
import com.ayurust.ui.strings.LocalUiStrings

/**
 * Recent-sticker picker above the composer. Static stickers use the downloaded
 * webp preview; animated or not-yet-downloaded ones fall back to the bound emoji
 * so the grid is always usable.
 *
 * The top row repeats the stickers sent from this panel, newest first: a tap
 * sends one again and a long press forgets it. The row is hidden while empty, so
 * a fresh install looks exactly like the plain grid.
 */
@Composable
fun StickerPanel(
    stickers: List<Sticker>,
    thumbs: Map<Long, String>,
    loading: Boolean,
    error: String?,
    onSend: (Sticker) -> Unit,
    modifier: Modifier = Modifier,
    onManageSets: () -> Unit = {},
    recents: List<RecentSticker> = emptyList(),
    onRemoveRecent: (Long) -> Unit = {},
    recentEmojis: List<String> = emptyList(),
    customEmojis: List<AnimatedEmojiItem> = emptyList(),
    onEmojiPick: ((String) -> Unit)? = null,
    onCustomEmojiPick: ((documentId: Long, fallbackEmoji: String) -> Unit)? = null,
    sets: List<StickerSet> = emptyList(),
    activeSetId: ULong? = null,
    onSelectSet: (StickerSet) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val emojiTabAvailable = onEmojiPick != null || onCustomEmojiPick != null
    var emojiMode by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(if (recents.isEmpty()) 232.dp else 300.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onManageSets)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = strings.stickerSetsManage,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (emojiTabAvailable) {
                    Text(
                        text = if (emojiMode) "🙂" else "😀",
                        fontSize = 20.sp,
                        modifier = Modifier
                            .clickable { emojiMode = !emojiMode }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .clearAndSetSemantics { contentDescription = "Emoji" },
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (!emojiMode && sets.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(sets, key = { it.id.toString() }) { set ->
                        val selected = set.id == activeSetId
                        Text(
                            text = set.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                )
                                .clickable { onSelectSet(set) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (emojiMode && emojiTabAvailable) {
                AnimatedEmojiPicker(
                    onPick = { item ->
                        if (item.isCustom) {
                            onCustomEmojiPick?.invoke(item.documentId ?: 0L, item.emoji)
                        } else {
                            onEmojiPick?.invoke(item.emoji)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    recent = recentEmojis,
                    customEmojis = customEmojis,
                )
            } else {
                StickerGrid(
                    stickers = stickers,
                    thumbs = thumbs,
                    loading = loading,
                    error = error,
                    recents = recents,
                    onSend = onSend,
                    onRemoveRecent = onRemoveRecent,
                )
            }
        }
    }
}

@Composable
private fun StickerGrid(
    stickers: List<Sticker>,
    thumbs: Map<Long, String>,
    loading: Boolean,
    error: String?,
    recents: List<RecentSticker>,
    onSend: (Sticker) -> Unit,
    onRemoveRecent: (Long) -> Unit,
) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxSize()) {
        if (recents.isNotEmpty()) {
            Text(
                text = strings.stickerRecent,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp),
            )
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(recents, key = { it.id }) { entry ->
                    RecentStickerTile(
                        entry = entry,
                        onSend = onSend,
                        onRemove = onRemoveRecent,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                loading && stickers.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(Modifier.height(22.dp), strokeWidth = 2.dp) }

                error != null && stickers.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Could not load stickers: $error",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                stickers.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No recent stickers yet. Send one from another client and it appears here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    gridItems(stickers, key = { it.id }) { sticker ->
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clickable { onSend(sticker) },
                            contentAlignment = Alignment.Center,
                        ) {
                            val path = thumbs[sticker.id]
                            if (path != null) {
                                AnimatedStickerImage(
                                    path = path,
                                    contentDescription = sticker.emoji,
                                    modifier = Modifier.fillMaxSize().padding(4.dp),
                                )
                            } else {
                                Text(
                                    text = sticker.emoji,
                                    fontSize = 28.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * One tile of the recent row. Long press removes the entry locally; it is not
 * deleted on the server, so it can come back when the sticker is sent again.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentStickerTile(
    entry: RecentSticker,
    onSend: (Sticker) -> Unit,
    onRemove: (Long) -> Unit,
) {
    // Stickers without a bound emoji still need a stable spoken label.
    val label = entry.emoji.ifBlank { entry.id.toString() }
    Box(
        modifier = Modifier
            .size(52.dp)
            .combinedClickable(
                onClick = { onSend(entry.toSticker()) },
                onLongClick = { onRemove(entry.id) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (entry.filePath.isNotBlank()) {
            AnimatedStickerImage(
                path = entry.filePath,
                contentDescription = label,
                modifier = Modifier.fillMaxSize().padding(6.dp),
            )
        } else {
            Text(
                text = entry.emoji,
                fontSize = 26.sp,
                modifier = Modifier.clearAndSetSemantics { contentDescription = label },
            )
        }
    }
}
