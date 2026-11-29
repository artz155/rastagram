package com.ayurust.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.model.Chat
import com.ayurust.data.model.DialogFolder
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings
import kotlinx.coroutines.launch

/**
 * Settings → Folders. Lists the account's server-side chat folders and edits
 * them through `messages.updateDialogFilter`.
 *
 * Chat selection is intentionally limited to dialogs the app already loaded:
 * the editor never triggers a paged dialog fetch of its own, so it stays cheap
 * and works offline for the lists that are already cached.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val chatState by container.chatRepository.state.collectAsState()

    var folders by remember { mutableStateOf<List<DialogFolder>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<FolderEditorState?>(null) }
    var deleting by remember { mutableStateOf<DialogFolder?>(null) }

    suspend fun reload() {
        loading = true
        container.telegramRepository.dialogFolders()
            .onSuccess {
                folders = it
                loadFailed = false
            }
            .onFailure { loadFailed = true }
        loading = false
    }

    suspend fun refreshAfterChange() {
        // A full dialog sync recomputes folder membership from the new rules;
        // the chat list is reloaded from the refreshed cache afterwards.
        container.telegramRepository.syncDialogs()
        container.chatRepository.refresh()
        reload()
    }

    LaunchedEffect(Unit) { reload() }

    if (editor != null) {
        FolderEditor(
            state = editor!!,
            chats = chatState.chats,
            strings = strings,
            busy = busy,
            notice = notice,
            onStateChange = { editor = it },
            onDismissNotice = { notice = null },
            onBack = {
                editor = null
                notice = null
            },
            onSave = { draftState ->
                when (val result = FolderRules.validate(
                    id = draftState.id,
                    title = draftState.title,
                    emoticon = draftState.emoticon,
                    includeIds = draftState.includeIds.toList(),
                    excludeIds = draftState.excludeIds.toList(),
                )) {
                    is FolderDraftResult.Invalid -> {
                        notice = validationMessage(strings, result.error)
                    }
                    is FolderDraftResult.Valid -> scope.launch {
                        busy = true
                        notice = null
                        container.telegramRepository.saveFolder(
                            id = result.draft.id,
                            title = result.draft.title,
                            emoticon = result.draft.emoticon,
                            includeIds = result.draft.includeIds,
                            excludeIds = result.draft.excludeIds,
                        ).onSuccess {
                            refreshAfterChange()
                            editor = null
                        }.onFailure {
                            notice = strings.folderSaveFailed
                        }
                        busy = false
                    }
                }
            },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.folders) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    IconButton(onClick = { notice = null; editor = FolderEditorState.create() }) {
                        Icon(Icons.Filled.Add, contentDescription = strings.folderAdd)
                    }
                },
            )
        },
    ) { padding ->
        when {
            loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
            }

            loadFailed -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(strings.folderLoadFailed, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { scope.launch { reload() } }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Text(strings.retry, modifier = Modifier.padding(start = 8.dp))
                }
            }

            folders.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(40.dp))
                Text(
                    strings.folderEmpty,
                    modifier = Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    strings.folderEmptyHint,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { editor = FolderEditorState.create() },
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(strings.folderAdd)
                }
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(key = "folders-header") { TelegramSectionGap() }
                item(key = "folders-note") {
                    Text(
                        strings.foldersDescription,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(folders, key = { it.id }) { folder ->
                    TelegramSettingsRow(
                        title = folderTitle(folder),
                        subtitle = String.format(strings.folderChatCount, folder.includeIds.size),
                        icon = Icons.Filled.Folder,
                        tone = TelegramTileTone.Green,
                        onClick = {
                            notice = null
                            editor = FolderEditorState.from(folder)
                        },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    notice = null
                                    editor = FolderEditorState.from(folder)
                                }) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = strings.edit,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(onClick = {
                                    notice = null
                                    deleting = folder
                                }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = strings.folderDelete,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    if (deleting != null) {
        val target = deleting!!
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text(strings.folderDelete) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(String.format(strings.folderDeleteConfirm, folderTitle(target)))
                    if (notice != null) {
                        Text(notice!!, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            container.telegramRepository.deleteFolder(target.id)
                                .onSuccess {
                                    deleting = null
                                    refreshAfterChange()
                                }
                                .onFailure { notice = strings.folderDeleteFailed }
                            busy = false
                        }
                    },
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { deleting = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderEditor(
    state: FolderEditorState,
    chats: List<Chat>,
    strings: UiStrings,
    busy: Boolean,
    notice: String?,
    onStateChange: (FolderEditorState) -> Unit,
    onDismissNotice: () -> Unit,
    onBack: () -> Unit,
    onSave: (FolderEditorState) -> Unit,
) {
    var query by rememberSaveable(state.id) { mutableStateOf("") }
    var excluding by rememberSaveable(state.id) { mutableStateOf(false) }

    val selected = if (excluding) state.excludeIds else state.includeIds
    val visibleChats = remember(chats, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            chats
        } else {
            chats.filter { chat -> chat.displayTitle.contains(trimmed, ignoreCase = true) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (state.id == 0L) strings.folderAdd else strings.folderEdit)
                },
                navigationIcon = {
                    IconButton(enabled = !busy, onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    TextButton(enabled = !busy, onClick = { onSave(state) }) {
                        Text(strings.save)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "name") {
                OutlinedTextField(
                    value = state.title,
                    onValueChange = {
                        onDismissNotice()
                        onStateChange(state.copy(title = it))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    enabled = !busy,
                    singleLine = true,
                    isError = notice == strings.folderNameError,
                    label = { Text(strings.folderName) },
                    supportingText = {
                        Text("${codePoints(state.title)}/${FolderRules.MAX_TITLE_LENGTH}")
                    },
                )
            }
            item(key = "emoticon") {
                OutlinedTextField(
                    value = state.emoticon,
                    onValueChange = {
                        onDismissNotice()
                        onStateChange(state.copy(emoticon = it))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    enabled = !busy,
                    singleLine = true,
                    isError = notice == strings.folderEmoticonError,
                    label = { Text(strings.folderEmoticon) },
                    supportingText = {
                        Text(
                            "${codePoints(state.emoticon)}/${FolderRules.MAX_EMOTICON_LENGTH}" +
                                " · " + strings.folderEmoticonHint,
                        )
                    },
                )
            }
            if (notice != null) {
                item(key = "notice") {
                    Text(
                        notice,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            item(key = "selection-header") { TelegramSectionGap() }
            item(key = "selection") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = !excluding,
                        enabled = !busy,
                        onClick = { excluding = false },
                        label = {
                            Text(
                                strings.folderInclude + " (" + state.includeIds.size + ")",
                            )
                        },
                    )
                    FilterChip(
                        selected = excluding,
                        enabled = !busy,
                        onClick = { excluding = true },
                        label = {
                            Text(
                                strings.folderExclude + " (" + state.excludeIds.size + ")",
                            )
                        },
                    )
                }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    enabled = !busy,
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    placeholder = { Text(strings.folderSearchChats) },
                )
            }
            if (visibleChats.isEmpty()) {
                item(key = "no-chats") {
                    Text(
                        strings.folderNoChatsFound,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(visibleChats, key = { it.id }) { chat ->
                    val checked = selected.contains(chat.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = checked,
                                enabled = !busy,
                                onValueChange = { value ->
                                    onDismissNotice()
                                    val target = if (excluding) {
                                        state.excludeIds
                                    } else {
                                        state.includeIds
                                    }.toMutableSet()
                                    if (value) target.add(chat.id) else target.remove(chat.id)
                                    onStateChange(
                                        if (excluding) {
                                            state.copy(
                                                excludeIds = target,
                                                // A peer cannot be both; moving it here
                                                // clears the other side.
                                                includeIds = state.includeIds - chat.id,
                                            )
                                        } else {
                                            state.copy(
                                                includeIds = target,
                                                excludeIds = state.excludeIds - chat.id,
                                            )
                                        },
                                    )
                                },
                            )
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                        Text(
                            chat.displayTitle,
                            modifier = Modifier.padding(start = 12.dp).weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Mutable editor payload; sets keep checkbox toggles O(1) and unique. */
private data class FolderEditorState(
    val id: Long,
    val title: String,
    val emoticon: String,
    val includeIds: Set<Long>,
    val excludeIds: Set<Long>,
) {
    companion object {
        fun create(): FolderEditorState = FolderEditorState(
            id = 0L,
            title = "",
            emoticon = "",
            includeIds = emptySet(),
            excludeIds = emptySet(),
        )

        fun from(folder: DialogFolder): FolderEditorState = FolderEditorState(
            id = folder.id,
            title = folder.title,
            emoticon = folder.emoticon.orEmpty(),
            includeIds = folder.includeIds.toSet(),
            excludeIds = folder.excludeIds.toSet(),
        )
    }
}

private fun folderTitle(folder: DialogFolder): String =
    if (folder.emoticon.isNullOrEmpty()) folder.title else "${folder.emoticon}  ${folder.title}"

private fun codePoints(value: String): Int = value.codePointCount(0, value.length)

private fun validationMessage(strings: UiStrings, error: FolderValidationError): String =
    when (error) {
        FolderValidationError.TITLE_LENGTH -> strings.folderNameError
        FolderValidationError.EMOTICON_LENGTH -> strings.folderEmoticonError
        FolderValidationError.TOO_MANY_INCLUDES -> strings.folderTooManyInclude
        FolderValidationError.TOO_MANY_EXCLUDES -> strings.folderTooManyExclude
        FolderValidationError.RESERVED_ID -> strings.folderReserved
    }
