package com.ayurust.feature.chats.stories

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ayurust.ui.strings.LocalUiStrings
import java.io.File

/**
 * Telegram-style story rings above the chat list. The first ring publishes a new
 * story; unread peers get an accent ring that disappears once the viewer sends
 * the read receipt.
 */
@Composable
fun StoriesStrip(
    stories: List<StoryPeer>,
    avatars: Map<Long, String>,
    avatarState: androidx.compose.runtime.State<Map<Long, String>>? = null,
    loading: Boolean,
    adding: Boolean,
    addError: String?,
    onOpen: (Long) -> Unit,
    onNeedAvatar: (Long) -> Unit,
    onAddStory: (Uri, Boolean) -> Unit,
    onDismissAddError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingVideo by remember { mutableStateOf(false) }
    var addMenuOpen by remember { mutableStateOf(false) }
    val strings = LocalUiStrings.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onAddStory(uri, pendingVideo)
    }

    Column(modifier) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "add-story") {
                AddStoryRing(
                    adding = adding,
                    onPickPhoto = {
                        pendingVideo = false
                        picker.launch("image/*")
                    },
                    onPickVideo = {
                        pendingVideo = true
                        picker.launch("video/*")
                    },
                    menuOpen = addMenuOpen,
                    onMenuOpenChange = { addMenuOpen = it },
                )
            }
            if (loading && stories.isEmpty()) {
                items(4) { index ->
                    StoryRingSkeleton(key = index)
                }
            } else {
                items(stories, key = { it.peerId }) { peer ->
                    StoryRing(
                        peer = peer,
                        avatarPath = avatarState?.value?.get(peer.peerId)
                            ?: avatars[peer.peerId],
                        onNeedAvatar = onNeedAvatar,
                        onClick = { onOpen(peer.peerId) },
                    )
                }
            }
        }
        addError?.let { error ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = String.format(strings.storyNotPublished, error),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismissAddError) { Text(strings.dismiss) }
            }
        }
    }
}

@Composable
private fun AddStoryRing(
    adding: Boolean,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onPickPhoto: () -> Unit,
    onPickVideo: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Box {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(72.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(enabled = !adding) { onMenuOpenChange(true) },
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .padding(3.dp),
            ) {
                InitialsAvatar(
                    title = strings.meLabel,
                    color = 0xFF3390EC.toInt(),
                    size = 56.dp,
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(22.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (adding) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = strings.addStory,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (adding) strings.uploading else strings.yourStory,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        androidx.compose.material3.DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { onMenuOpenChange(false) },
        ) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(strings.photoStory) },
                onClick = {
                    onMenuOpenChange(false)
                    onPickPhoto()
                },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(strings.videoStory) },
                onClick = {
                    onMenuOpenChange(false)
                    onPickVideo()
                },
            )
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
    val strings = LocalUiStrings.current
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
            text = peer.title.ifBlank { strings.stories },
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
