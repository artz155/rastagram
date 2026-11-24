package com.ayurust.feature.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ayurust.data.model.Sticker
import java.io.File

/**
 * Recent-sticker picker above the composer. Static stickers use the downloaded
 * webp preview; animated or not-yet-downloaded ones fall back to the bound emoji
 * so the grid is always usable.
 */
@Composable
fun StickerPanel(
    stickers: List<Sticker>,
    thumbs: Map<Long, String>,
    loading: Boolean,
    error: String?,
    onSend: (Sticker) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().height(232.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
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
                items(stickers, key = { it.id }) { sticker ->
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clickable { onSend(sticker) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val path = thumbs[sticker.id]
                        if (path != null) {
                            AsyncImage(
                                model = File(path),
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
