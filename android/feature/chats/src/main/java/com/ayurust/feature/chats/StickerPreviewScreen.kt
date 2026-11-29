package com.ayurust.feature.chats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.data.model.StickerItem
import com.ayurust.data.model.StickerPreview
import com.ayurust.data.model.StickerSet
import com.ayurust.ui.strings.LocalUiStrings

/**
 * UI state of one sticker-set preview. Owned by [StickerSetsScreen] for sets
 * opened from the manager; a future search screen can build the same state for
 * a not-installed set by passing `installed = false`.
 */
data class StickerPreviewUiState(
    /** The set as it appeared in the list; supplies id, hash and a fallback title. */
    val set: StickerSet,
    /** The set is on the account, so the install button is a disabled label. */
    val installed: Boolean,
    val title: String = set.title,
    /** Server-reported size of the whole set, not the grid length. */
    val count: Int = set.count,
    /** Stable machine value: `regular`, `mask` or `emoji`. */
    val setType: String = "",
    val stickers: List<StickerItem> = emptyList(),
    /** The preview response arrived, even if the set itself is empty. */
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val installing: Boolean = false,
    val failure: StickerSetsFailure? = null,
) {
    /** Fixed four-column rows; computed once per state instead of per cell. */
    val rows: List<List<StickerItem>> get() = StickerPreviewLogic.rows(stickers)

    val installState: StickerInstallState
        get() = StickerPreviewLogic.installState(installed, installing, loaded)

    /** Applies a successful `messages.getStickerSet` response. */
    fun withPreview(preview: StickerPreview): StickerPreviewUiState = copy(
        title = preview.title.ifBlank { set.title },
        count = preview.count,
        setType = preview.setType,
        stickers = preview.stickers,
        loaded = true,
        loading = false,
        failure = null,
    )
}

/**
 * Grid of one sticker set. Sticker bytes are not fetched here: each cell shows
 * the emoji binding as a placeholder, which keeps the preview instant and
 * avoids downloading up to 120 files just to browse.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerPreviewScreen(
    state: StickerPreviewUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    BackHandler(onBack = onBack)
    val failureText = when (state.failure) {
        StickerSetsFailure.UNSUPPORTED -> strings.stickerSetsUnsupported
        StickerSetsFailure.NETWORK -> strings.stickerSetsNetworkError
        StickerSetsFailure.UNKNOWN -> strings.stickerSetsError
        null -> null
    }
    val refreshEnabled = !state.loading && !state.installing
    val installState = state.installState

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(strings.stickerPreviewTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                        )
                    }
                },
                actions = {
                    IconButton(enabled = refreshEnabled, onClick = onRetry) {
                        Icon(Icons.Filled.Refresh, contentDescription = strings.retry)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.loading || state.installing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.title.ifBlank { strings.stickerPreviewTitle },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = String.format(strings.stickerSetsCount, state.count),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && state.stickers.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }

                    failureText != null && state.stickers.isEmpty() -> Box(
                        Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = failureText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = onRetry, enabled = refreshEnabled) {
                                Text(strings.retry)
                            }
                        }
                    }

                    state.stickers.isEmpty() -> Box(
                        Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = strings.sharedMediaEmpty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        items(state.rows) { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                row.forEach { item -> StickerCell(item, Modifier.weight(1f)) }
                                repeat(StickerPreviewLogic.COLUMNS - row.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Button(
                    onClick = onInstall,
                    enabled = StickerPreviewLogic.canInstall(installState),
                ) {
                    if (installState == StickerInstallState.INSTALLING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(
                        when (installState) {
                            StickerInstallState.INSTALLED -> strings.stickerInstalled
                            else -> strings.stickerInstall
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StickerCell(item: StickerItem, modifier: Modifier = Modifier) {
    val ratio = StickerPreviewLogic.aspectRatio(item).coerceIn(0.5f, 2f)
    Box(
        modifier = modifier
            .padding(4.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = StickerPreviewLogic.caption(item),
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}
