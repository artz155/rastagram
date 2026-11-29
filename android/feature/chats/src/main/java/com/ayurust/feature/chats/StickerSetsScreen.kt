package com.ayurust.feature.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.data.model.StickerPreview
import com.ayurust.data.model.StickerSet
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch

/**
 * UI state of the sticker-set manager, kept inside [ChatUiState] so the screen
 * survives recomposition and is owned by [ChatViewModel].
 */
data class StickerSetsUiState(
    val sets: List<StickerSet> = emptyList(),
    val loading: Boolean = false,
    /** A delete or reorder is in flight; row controls are disabled meanwhile. */
    val busy: Boolean = false,
    val failure: StickerSetsFailure? = null,
)

/**
 * Sticker-set manager opened from the sticker panel. Lists the installed sets
 * in display order, lets the account remove one with confirmation and swap
 * neighbours with the arrows. Reordering always sends the full id list.
 *
 * Tapping a set title opens [StickerPreviewScreen]. The preview and install
 * calls are injected as suspend lambdas so this file stays independent of the
 * ViewModel; when [previewLoader] is null the titles are plain labels.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerSetsScreen(
    state: StickerSetsUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onUninstall: (StickerSet) -> Unit,
    onMove: (index: Int, delta: Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Loads one set for the preview grid; `null` disables opening a preview. */
    previewLoader: (suspend (StickerSet) -> Result<StickerPreview>)? = null,
    /** Installs the previewed set; `null` keeps the button in "unavailable". */
    installAction: (suspend (StickerSet) -> Result<Boolean>)? = null,
    /** Loads a preview from a `t.me/addstickers/...` link; `null` hides the action. */
    linkPreviewLoader: (suspend (String) -> Result<StickerPreview>)? = null,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var pendingUninstall by remember { mutableStateOf<StickerSet?>(null) }
    var preview by remember { mutableStateOf<StickerPreviewUiState?>(null) }
    var linkDialog by remember { mutableStateOf(false) }
    var linkText by remember { mutableStateOf("") }
    var linkBusy by remember { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }

    fun loadPreview(target: StickerSet) {
        val loader = previewLoader ?: return
        preview = StickerPreviewUiState(set = target, installed = true, loading = true)
        scope.launch {
            val result = loader(target)
            val current = preview ?: return@launch
            if (current.set.id != target.id) return@launch
            preview = result.fold(
                onSuccess = { current.withPreview(it) },
                onFailure = {
                    current.copy(loading = false, failure = StickerSetErrors.classify(it))
                },
            )
        }
    }

    fun installPreviewed() {
        val action = installAction ?: return
        val current = preview ?: return
        if (!StickerPreviewLogic.canInstall(current.installState)) return
        preview = current.copy(installing = true)
        scope.launch {
            val result = action(current.set)
            val latest = preview ?: return@launch
            if (latest.set.id != current.set.id) return@launch
            preview = result.fold(
                onSuccess = { installed ->
                    if (installed) {
                        // The manager's list is stale until it reloads.
                        onRetry()
                    }
                    latest.copy(installing = false, installed = installed || latest.installed)
                },
                onFailure = {
                    latest.copy(installing = false, failure = StickerSetErrors.classify(it))
                },
            )
        }
    }

    preview?.let { current ->
        StickerPreviewScreen(
            state = current,
            onBack = { preview = null },
            onRetry = { loadPreview(current.set) },
            onInstall = { installPreviewed() },
            modifier = modifier,
        )
        return
    }

    val failureText = when (state.failure) {
        StickerSetsFailure.UNSUPPORTED -> strings.stickerSetsUnsupported
        StickerSetsFailure.NETWORK -> strings.stickerSetsNetworkError
        StickerSetsFailure.UNKNOWN -> strings.stickerSetsError
        null -> null
    }
    val controlsEnabled = !state.loading && !state.busy

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(strings.stickerSetsTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                        )
                    }
                },
                actions = {
                    linkPreviewLoader?.let { loader ->
                        IconButton(
                            enabled = controlsEnabled && !linkBusy,
                            onClick = {
                                linkText = ""
                                linkFailed = false
                                linkDialog = true
                            },
                        ) {
                            Icon(Icons.Filled.Link, contentDescription = strings.stickerSetOpenLink)
                        }
                    }
                    IconButton(enabled = controlsEnabled, onClick = onRetry) {
                        Icon(Icons.Filled.Refresh, contentDescription = strings.retry)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.loading || state.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            when {
                state.loading && state.sets.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }

                state.sets.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = failureText ?: strings.stickerSetsEmpty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (failureText != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (failureText != null) {
                            TextButton(onClick = onRetry, enabled = controlsEnabled) {
                                Text(strings.retry)
                            }
                        }
                    }
                }

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    failureText?.let { message ->
                        item(key = "failure") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onRetry, enabled = controlsEnabled) {
                                    Text(strings.retry)
                                }
                            }
                        }
                    }
                    itemsIndexed(
                        items = state.sets,
                        key = { _, set -> set.id.toString() },
                    ) { index, set ->
                        StickerSetRow(
                            set = set,
                            first = index == 0,
                            last = index == state.sets.lastIndex,
                            enabled = controlsEnabled,
                            onOpen = if (previewLoader != null) ({ loadPreview(set) }) else null,
                            onMoveUp = { onMove(index, -1) },
                            onMoveDown = { onMove(index, 1) },
                            onDelete = { pendingUninstall = set },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }

    if (linkDialog) {
        val loader = linkPreviewLoader
        AlertDialog(
            onDismissRequest = { if (!linkBusy) linkDialog = false },
            title = { Text(strings.stickerSetOpenLink) },
            text = {
                Column {
                    OutlinedTextField(
                        value = linkText,
                        onValueChange = {
                            linkText = it
                            linkFailed = false
                        },
                        singleLine = true,
                        enabled = !linkBusy,
                        placeholder = { Text(strings.stickerSetLinkHint) },
                    )
                    if (linkFailed) {
                        Text(
                            text = strings.stickerSetLinkError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !linkBusy && linkText.isNotBlank() && loader != null,
                    onClick = {
                        val name = StickerSetLink.parse(linkText)
                        if (name == null) {
                            linkFailed = true
                            return@TextButton
                        }
                        val target = loader ?: return@TextButton
                        linkBusy = true
                        linkFailed = false
                        scope.launch {
                            val result = target(name)
                            linkBusy = false
                            result.fold(
                                onSuccess = { loaded ->
                                    linkDialog = false
                                    linkText = ""
                                    val set = StickerSet(
                                        id = loaded.id,
                                        accessHash = loaded.accessHash,
                                        title = loaded.title.ifBlank { name },
                                        count = loaded.count,
                                        hasThumb = false,
                                        archived = loaded.archived,
                                    )
                                    preview = StickerPreviewUiState(
                                        set = set,
                                        installed = state.sets.any { it.id == loaded.id },
                                        loading = false,
                                    ).withPreview(loaded)
                                },
                                onFailure = { linkFailed = true },
                            )
                        }
                    },
                ) { Text(strings.stickerSetLinkOpen) }
            },
            dismissButton = {
                TextButton(
                    enabled = !linkBusy,
                    onClick = { linkDialog = false },
                ) { Text(strings.cancel) }
            },
        )
    }

    pendingUninstall?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!state.busy) pendingUninstall = null },
            title = {
                Text(String.format(strings.stickerSetsRemoveQuestion, target.title))
            },
            text = { Text(strings.stickerSetsRemoveText) },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = {
                        pendingUninstall = null
                        onUninstall(target)
                    },
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = { pendingUninstall = null },
                ) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@Composable
private fun StickerSetRow(
    set: StickerSet,
    first: Boolean,
    last: Boolean,
    enabled: Boolean,
    onOpen: (() -> Unit)?,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(end = 8.dp)
                .clickable(enabled = onOpen != null) { onOpen?.invoke() },
        ) {
            Text(
                text = set.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = String.format(strings.stickerSetsCount, set.count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(enabled = enabled && !first, onClick = onMoveUp) {
            Icon(
                Icons.Filled.KeyboardArrowUp,
                contentDescription = strings.stickerSetsMoveUp,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(enabled = enabled && !last, onClick = onMoveDown) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = strings.stickerSetsMoveDown,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(enabled = enabled, onClick = onDelete) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = strings.delete,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
