package com.ayurust.feature.chats.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ayurust.data.model.StoryPeer
import com.ayurust.ui.components.InitialsAvatar
import java.io.File

/**
 * Telegram-style story rings above the chat list. Unread peers get an accent
 * ring; viewing a story removes it through the shared [StoriesViewModel] state.
 */
@Composable
fun StoriesStrip(
    stories: List<StoryPeer>,
    avatars: Map<Long, String>,
    loading: Boolean,
    onOpen: (Long) -> Unit,
    onNeedAvatar: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!loading && stories.isEmpty()) return
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (loading && stories.isEmpty()) {
            items(5) { index ->
                StoryRingSkeleton(key = index)
            }
        } else {
            items(stories, key = { it.peerId }) { peer ->
                StoryRing(
                    peer = peer,
                    avatarPath = avatars[peer.peerId],
                    onNeedAvatar = onNeedAvatar,
                    onClick = { onOpen(peer.peerId) },
                )
            }
        }
    }
}

@Composable
private fun StoryRing(
    peer: StoryPeer,
    avatarPath: String?,
    onNeedAvatar: (Long) -> Unit,
    onClick: () -> Unit,
) {
    LaunchedEffect(peer.peerId, avatarPath) {
        if (avatarPath == null) onNeedAvatar(peer.peerId)
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(72.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
    ) {
        val ringColor = if (peer.hasUnread) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        }
        Box(
            modifier = Modifier
                .size(62.dp)
                .border(2.dp, ringColor, CircleShape)
                .padding(3.dp),
        ) {
            if (avatarPath != null) {
                AsyncImage(
                    model = File(avatarPath),
                    contentDescription = peer.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape),
                )
            } else {
                InitialsAvatar(
                    title = peer.title,
                    color = 0xFF3390EC.toInt(),
                    size = 56.dp,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = peer.title.ifBlank { "Stories" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StoryRingSkeleton(key: Int) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(72.dp).padding(vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .border(
                    width = 2.dp,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = CircleShape,
                )
                .padding(3.dp),
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .size(width = 44.dp, height = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
        )
    }
}
