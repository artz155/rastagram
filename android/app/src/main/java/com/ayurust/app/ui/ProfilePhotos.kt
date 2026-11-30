package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.widget.VideoView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.data.model.ProfilePhoto
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch
import java.io.File

/** Page size used by both the Rust call and the gallery's load-more trigger. */
private const val PROFILE_PHOTOS_PAGE_SIZE = 20

/** Start loading the next page this many items before the row's end. */
private const val PROFILE_PHOTOS_PREFETCH = 4

/**
 * "Profile photos" settings row plus its gallery dialog. The caller only needs
 * the user id; the cache directory and paging state stay local to this widget.
 */
@Composable
internal fun ProfilePhotosRow(
    container: AppContainer,
    userId: Long,
    divider: Boolean = true,
) {
    val strings = LocalUiStrings.current
    var open by remember(userId) { mutableStateOf(false) }
    TelegramSettingsRow(
        icon = Icons.Filled.PhotoLibrary,
        title = strings.profilePhotos,
        divider = divider,
        onClick = { open = true },
    )
    if (open) {
        ProfilePhotosDialog(
            container = container,
            userId = userId,
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun ProfilePhotosDialog(
    container: AppContainer,
    userId: Long,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val directory = remember(userId) {
        File(context.cacheDir, "profile_photos/$userId")
    }
    var photos by remember(userId) { mutableStateOf<List<ProfilePhoto>>(emptyList()) }
    var loading by remember(userId) { mutableStateOf(false) }
    var failed by remember(userId) { mutableStateOf(false) }
    var endReached by remember(userId) { mutableStateOf(false) }
    var nextOffset by remember(userId) { mutableIntStateOf(0) }
    var viewerIndex by remember(userId) { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()

    suspend fun loadPage() {
        if (loading || endReached) return
        loading = true
        failed = false
        container.telegramRepository
            .userPhotos(
                userId = userId,
                offset = nextOffset,
                limit = PROFILE_PHOTOS_PAGE_SIZE,
                directory = directory,
            )
            .onSuccess { page ->
                val known = photos.mapTo(HashSet()) { it.id }
                photos = photos + page.filterNot { it.id in known }
                nextOffset += PROFILE_PHOTOS_PAGE_SIZE
                if (page.size < PROFILE_PHOTOS_PAGE_SIZE) endReached = true
            }
            .onFailure { failed = true }
        loading = false
    }

    LaunchedEffect(userId) { loadPage() }

    // Only fetch when the user actually reaches the end: after a successful
    // page the effect restarts but the new last index is still far away.
    LaunchedEffect(listState, photos.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (
                    last >= photos.lastIndex - PROFILE_PHOTOS_PREFETCH &&
                    !loading &&
                    !failed &&
                    !endReached
                ) {
                    loadPage()
                }
            }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = strings.close)
                    }
                    Text(
                        text = strings.profilePhotos,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(48.dp))
                }
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        photos.isEmpty() && failed -> GalleryError(
                            message = strings.profilePhotosLoadFailed,
                            retryLabel = strings.retry,
                            onRetry = { scope.launch { loadPage() } },
                        )
                        photos.isEmpty() && endReached -> Text(
                            text = strings.profilePhotosEmpty,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        photos.isEmpty() -> CircularProgressIndicator()
                        else -> LazyRow(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            itemsIndexed(photos, key = { _, photo -> photo.id }) { index, photo ->
                                Box(
                                    modifier = Modifier
                                        .size(120.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { viewerIndex = index },
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(File(photo.path))
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = strings.profilePhotos,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (photo.videoPath != null) {
                                        Icon(
                                            Icons.Filled.PlayCircle,
                                            contentDescription = strings.profileVideoAvatar,
                                            tint = Color.White,
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .size(36.dp),
                                        )
                                    }
                                }
                            }
                            if (!endReached) {
                                item {
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (failed) {
                                            TextButton(
                                                onClick = { scope.launch { loadPage() } },
                                            ) { Text(strings.retry) }
                                        } else {
                                            CircularProgressIndicator(Modifier.size(24.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val startIndex = viewerIndex
    if (startIndex != null) {
        ProfilePhotoViewer(
            photos = photos,
            startIndex = startIndex,
            onDismiss = { viewerIndex = null },
        )
    }
}

@Composable
private fun GalleryError(
    message: String,
    retryLabel: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRetry) { Text(retryLabel) }
    }
}

@Composable
private fun ProfilePhotoViewer(
    photos: List<ProfilePhoto>,
    startIndex: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val strings = LocalUiStrings.current
    val pagerState = rememberPagerState(initialPage = startIndex) { photos.size }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black,
        ) {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val photo = photos[page]
                    val videoPath = photo.videoPath
                    val active = pagerState.currentPage == page
                    if (videoPath != null) {
                        AnimatedAvatarVideo(
                            path = videoPath,
                            description = strings.profileVideoAvatar,
                            active = active,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(File(photo.path))
                                .crossfade(true)
                                .build(),
                            contentDescription = strings.profilePhotos,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .systemBarsPadding()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = strings.close,
                            tint = Color.White,
                        )
                    }
                    Text(
                        text = String.format(
                            strings.profilePhotoCounter,
                            pagerState.currentPage + 1,
                            photos.size,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.width(48.dp))
                }
            }
        }
    }
}

/**
 * Looping animated avatar. `VideoView` is only created for the visible page and
 * stops on dispose, so leaving the viewer never keeps a decoder alive.
 */
@Composable
private fun AnimatedAvatarVideo(
    path: String,
    description: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activeNow = rememberUpdatedState(active)
    val video = remember(path) {
        VideoView(context).apply {
            contentDescription = description
            setVideoPath(path)
            setOnPreparedListener { prepared ->
                prepared.isLooping = true
                prepared.setVolume(0f, 0f)
                if (activeNow.value) start()
            }
            setOnErrorListener { _, _, _ -> true }
        }
    }
    DisposableEffect(video) {
        onDispose { video.stopPlayback() }
    }
    // Adjacent pager pages stay composed; only the visible avatar may play.
    LaunchedEffect(active, video) {
        if (active) {
            if (!video.isPlaying) video.start()
        } else if (video.isPlaying) {
            video.pause()
        }
    }
    AndroidView(
        factory = { video },
        modifier = modifier,
    )
}
