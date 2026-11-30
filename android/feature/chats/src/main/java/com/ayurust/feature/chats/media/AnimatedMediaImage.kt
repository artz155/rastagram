package com.ayurust.feature.chats.media

import android.view.TextureView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieConstants
import com.ayurust.ui.media.AnimatedMediaFiles
import com.ayurust.ui.media.AnimatedMediaProbe
import com.ayurust.ui.media.AnimatedMediaRenderMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A file plus the header probe that decided how to render it. */
private data class PreparedMedia(
    val key: String,
    val path: String,
    val probe: AnimatedMediaProbe,
)

/**
 * One animated-or-static media tile.
 *
 * The static [fallback] always exists, so a missing file, an unsupported
 * container, a disabled animation setting or a decoder-limit rejection all keep
 * the previous UI. TGS/WebM files are preferred over a sibling thumbnail when
 * both are present; otherwise this is exactly the old image path.
 */
@Composable
fun AnimatedMediaImage(
    path: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    requiresAlpha: Boolean = true,
    fallback: @Composable (Modifier) -> Unit,
) {
    var prepared by remember(path) { mutableStateOf<PreparedMedia?>(null) }
    LaunchedEffect(path) {
        prepared = withContext(Dispatchers.IO) {
            val source = AnimatedMediaFiles.preferAnimatedSource(path)
            val file = File(source)
            AnimatedMediaFiles.probe(file)?.let { probe ->
                PreparedMedia(
                    key = "$source|${probe.cacheKey}",
                    path = source,
                    probe = probe,
                )
            }
        }
    }
    val animationsEnabled = rememberAnimationsEnabled()
    val engine = rememberStickerAnimationEngine()
    val assignments by engine.assignments.collectAsState()
    val compositions by engine.loadedCompositions.collectAsState()
    val snapshot = prepared

    DisposableEffect(snapshot?.key, animationsEnabled) {
        if (snapshot == null) return@DisposableEffect onDispose { }
        val handle = engine.attach(
            key = snapshot.key,
            file = File(snapshot.path),
            format = snapshot.probe.format,
            requiresAlpha = requiresAlpha,
            enabled = animationsEnabled,
        )
        onDispose { engine.detach(handle) }
    }

    val mode = snapshot?.let { assignments[it.key] } ?: AnimatedMediaRenderMode.STATIC_IMAGE
    when (mode) {
        AnimatedMediaRenderMode.LOTTIE -> {
            val composition = snapshot?.let { compositions[it.key] }
            if (composition == null) {
                fallback(modifier)
            } else {
                LottieAnimation(
                    composition = composition,
                    modifier = modifier.mediaDescription(contentDescription),
                    iterations = LottieConstants.IterateForever,
                    contentScale = ContentScale.Fit,
                )
            }
        }
        AnimatedMediaRenderMode.VIDEO -> {
            val player = remember(snapshot?.key, snapshot?.path, mode) {
                snapshot?.let { engine.playerFor(it.key, it.path) }
            }
            DisposableEffect(player) {
                onDispose {
                    if (player != null) snapshot?.let { engine.releasePlayer(it.key) }
                }
            }
            if (player == null) {
                fallback(modifier)
            } else {
                AnimatedVideo(player, modifier.mediaDescription(contentDescription))
            }
        }
        AnimatedMediaRenderMode.STATIC_IMAGE -> fallback(modifier)
    }
}

private fun Modifier.mediaDescription(description: String?): Modifier =
    if (description.isNullOrBlank()) this else semantics { contentDescription = description }

@Composable
private fun AnimatedVideo(player: ExoPlayer, modifier: Modifier) {
    AndroidView(
        factory = { context ->
            TextureView(context).also { view -> player.setVideoTextureView(view) }
        },
        modifier = modifier,
    )
}

/**
 * Inline custom-emoji image with the shared engine. The JPEG/WebP thumbnail is
 * the fallback; a sibling `.tgs`/`.webm` full file is animated when present.
 */
@Composable
internal fun CustomEmojiImage(path: String) {
    AnimatedMediaImage(
        path = path,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
        requiresAlpha = true,
    ) { fallbackModifier ->
        AsyncImage(
            model = File(AnimatedMediaFiles.staticPreviewPath(path)),
            contentDescription = null,
            modifier = fallbackModifier,
        )
    }
}

/**
 * Sticker thumbnail with the shared engine; static WebP stays on Coil.
 */
@Composable
fun AnimatedStickerImage(
    path: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    AnimatedMediaImage(
        path = path,
        contentDescription = contentDescription,
        modifier = modifier,
        requiresAlpha = true,
    ) { fallbackModifier ->
        AsyncImage(
            model = File(AnimatedMediaFiles.staticPreviewPath(path)),
            contentDescription = contentDescription,
            modifier = fallbackModifier,
        )
    }
}
