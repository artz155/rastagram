package com.ayurust.feature.chats

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import kotlin.math.abs
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.Chat
import com.ayurust.data.model.StartupPhase
import com.ayurust.data.repository.ChatListState
import com.ayurust.feature.chats.stories.StoriesStrip
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
import com.ayurust.ui.components.ChatListSkeleton
import com.ayurust.ui.components.FolderTabs
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.components.SectionHeader
import com.ayurust.ui.components.UiFolder
import com.ayurust.ui.components.formatListTimestamp
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File

/**
 * Telegram-style dialog list: compact app bar with inline search, folder tabs,
 * pinned dialogs above an "All chats" caption, and dense 72dp rows.
 *
 * [folders] is empty by default, so callers that do not use dialog folders keep
 * the plain single-list layout. Search only filters already loaded dialogs; the
 * extra "Search messages" row delegates server-side search through
 * [onSearchMessages].
 */
@Composable
fun ChatListScreen(
    state: ChatListState,
    bridgeStatus: BridgeStatus,
    startupPhase: StartupPhase,
    onChatClick: (Chat) -> Unit,
    onOpenSettings: () -> Unit,
    onSearchMessages: (String) -> Unit,
    onToggleArchived: () -> Unit,
    onMarkAllRead: () -> Unit = {},
    onLoadMore: () -> Unit,
    folders: List<com.ayurust.data.model.Folder> = emptyList(),
    selectedFolderId: Long? = null,
    onSelectFolder: (Long?) -> Unit = {},
    avatars: Map<Long, String> = emptyMap(),
    onNeedAvatar: (Long) -> Unit = {},
    stories: List<com.ayurust.data.model.StoryPeer> = emptyList(),
    storiesLoading: Boolean = false,
    storiesAdding: Boolean = false,
    storiesError: String? = null,
    onOpenStories: (Long) -> Unit = {},
    onAddStory: (android.net.Uri, Boolean) -> Unit = { _, _ -> },
    onDismissStoriesError: () -> Unit = {},
    onToggleMute: (Chat) -> Unit = {},
    onMuteFor: (Chat, Long?) -> Unit = { _, _ -> },
    onTogglePin: (Chat) -> Unit = {},
    onMarkRead: (Chat) -> Unit = {},
    onDeleteChat: (Chat) -> Unit = {},
    swipeActionsEnabled: Boolean = true,
    onStartChat: (String) -> Unit = {},
    onOpenGroupCreate: () -> Unit = {},
    onOpenChannelCreate: () -> Unit = {},
    onOpenContacts: () -> Unit = {},
    newChatError: String? = null,
    onClearNewChatError: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var actionChat by remember { mutableStateOf<Chat?>(null) }
    var newChatOpen by remember { mutableStateOf(false) }
    var newChatName by remember { mutableStateOf("") }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val motionEnabled = LocalAyuMotionEnabled.current
    val strings = LocalUiStrings.current

    // Page 0 is "All chats"; the rest follow the server folder order.
    val pages = remember(folders) { listOf<Long?>(null) + folders.map { it.id } }
    val pagerState = rememberPagerState(pageCount = { pages.size })

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                onSelectFolder(pages.getOrNull(page))
            }
    }

    // Keep the pager and the external selection (e.g. after a notification
    // opens a chat, or on first composition) in sync.
    LaunchedEffect(selectedFolderId, pages, motionEnabled) {
        val target = pages.indexOf(selectedFolderId)
        if (target >= 0 && target != pagerState.currentPage) {
            if (motionEnabled) pagerState.animateScrollToPage(target) else pagerState.scrollToPage(target)
        }
    }

    val uiFolders = remember(folders, pagerState.currentPage, motionEnabled) {
        folders.mapIndexed { index, folder ->
            UiFolder(
                id = folder.id,
                title = folder.emoticon?.let { "$it ${folder.title}" } ?: folder.title,
                unread = folder.unreadCount,
                selected = pagerState.currentPage == index + 1,
                onClick = {
                    scope.launch {
                        if (motionEnabled) {
                            pagerState.animateScrollToPage(index + 1)
                        } else {
                            pagerState.scrollToPage(index + 1)
                        }
                    }
                },
            )
        }
    }

    LaunchedEffect(searchActive) {
        if (searchActive) {
            searchFocus.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    Scaffold(
        modifier = modifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.surface,
        floatingActionButton = {
            androidx.compose.material3.ExtendedFloatingActionButton(
                onClick = { newChatOpen = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = strings.newMessage) },
                text = { Text(strings.newMessage) },
            )
        },
        topBar = {
            ChatListAppBar(
                archived = state.archived,
                searchActive = searchActive,
                query = query,
                onQueryChange = { query = it },
                onOpenSearch = { searchActive = true },
                onCloseSearch = {
                    searchActive = false
                    query = ""
                },
                focusRequester = searchFocus,
                folders = uiFolders,
                onAllFoldersClick = {
                    scope.launch {
                        if (motionEnabled) pagerState.animateScrollToPage(0) else pagerState.scrollToPage(0)
                    }
                },
                onToggleArchived = onToggleArchived,
                onOpenSettings = onOpenSettings,
                onMarkAllRead = onMarkAllRead,
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (bridgeStatus is BridgeStatus.Unavailable) {
                MessageBanner(String.format(strings.rustCoreUnavailableReason, bridgeStatus.reason))
            }
            state.error?.let { error ->
                if (state.chats.isNotEmpty()) {
                    MessageBanner(String.format(strings.syncError, error))
                }
            }
            if (query.isNotBlank()) {
                val trimmedQuery = query.trim()
                SearchMessagesRow(
                    query = trimmedQuery,
                    onClick = { onSearchMessages(trimmedQuery) },
                )
            }

            StoriesStrip(
                stories = if (state.archived) emptyList() else stories,
                avatars = avatars,
                loading = storiesLoading && !state.archived,
                adding = storiesAdding,
                addError = storiesError,
                onOpen = onOpenStories,
                onNeedAvatar = onNeedAvatar,
                onAddStory = onAddStory,
                onDismissAddError = onDismissStoriesError,
            )

            Box(Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    key = { page -> pages.getOrNull(page) ?: 0L },
                ) { page ->
                    ChatPage(
                        pageFolderId = pages.getOrNull(page),
                        state = state,
                        query = query,
                        avatars = avatars,
                        onNeedAvatar = onNeedAvatar,
                        onChatClick = onChatClick,
                        onChatLongClick = { chat -> actionChat = chat },
                        swipeActionsEnabled = swipeActionsEnabled,
                        onLoadMore = onLoadMore,
                        startupPhase = startupPhase,
                        bridgeStatus = bridgeStatus,
                        onTogglePin = onTogglePin,
                        onToggleMute = onToggleMute,
                    )
                }
                if (!state.archived && pages.size > 1) {
                    FolderSwipeBar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(18.dp),
                        onSwipe = { direction ->
                            android.util.Log.d(
                                "AyuFolder",
                                "bar swipe dir=$direction page=${pagerState.currentPage}",
                            )
                            val target = (pagerState.currentPage + direction)
                                .coerceIn(0, pages.lastIndex)
                            if (target != pagerState.currentPage) {
                                scope.launch { pagerState.animateScrollToPage(target) }
                            }
                        },
                    )
                }
            }
        }
    }

    if (newChatOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                newChatOpen = false
                onClearNewChatError()
            },
            title = { Text(strings.newMessage) },
            text = {
                Column {
                    Text(
                        text = strings.newMessageHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = newChatName,
                        onValueChange = { newChatName = it },
                        label = { Text(strings.username) },
                        placeholder = { Text("@durov") },
                        singleLine = true,
                    )
                    newChatError?.let { error ->
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = newChatName.isNotBlank(),
                    onClick = { onStartChat(newChatName.trim()) },
                ) { Text(strings.openChat) }
            },
            dismissButton = {
                Row {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            newChatOpen = false
                            newChatName = ""
                            onOpenGroupCreate()
                        },
                    ) { Text(strings.newGroup) }
                    androidx.compose.material3.TextButton(
                        onClick = {
                            newChatOpen = false
                            newChatName = ""
                            onOpenChannelCreate()
                        },
                    ) { Text(strings.newChannel) }
                    androidx.compose.material3.TextButton(
                        onClick = {
                            newChatOpen = false
                            onOpenContacts()
                        },
                    ) { Text(strings.contacts) }
                    androidx.compose.material3.TextButton(onClick = { newChatOpen = false }) {
                        Text(strings.cancel)
                    }
                }
            },
        )
    }

    actionChat?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { actionChat = null },
            title = {
                Text(
                    text = target.displayTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onTogglePin(target)
                            actionChat = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (target.pinned) strings.unpin else strings.pin)
                    }
                    if (target.muted) {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                onToggleMute(target)
                                actionChat = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(strings.unmuteChat)
                        }
                    } else {
                        listOf(
                            strings.muteForHour to 3_600L,
                            strings.muteForEightHours to 28_800L,
                            strings.muteForTwoDays to 172_800L,
                            strings.muteForever to null,
                        ).forEach { (label, seconds) ->
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    onMuteFor(target, seconds)
                                    actionChat = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(label)
                            }
                        }
                    }
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onMarkRead(target)
                            actionChat = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.markAsRead)
                    }
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onDeleteChat(target)
                            actionChat = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(strings.deleteChat, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { actionChat = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

/**
 * One folder page: pinned section, the rest of the chats and the paging
 * triggers. Each page owns its scroll position, so swiping back restores it.
 */
@Composable
private fun ChatPage(
    pageFolderId: Long?,
    state: ChatListState,
    query: String,
    avatars: Map<Long, String>,
    onNeedAvatar: (Long) -> Unit,
    onChatClick: (Chat) -> Unit,
    onChatLongClick: (Chat) -> Unit,
    swipeActionsEnabled: Boolean = true,
    onLoadMore: () -> Unit,
    startupPhase: StartupPhase,
    bridgeStatus: BridgeStatus,
    onTogglePin: (Chat) -> Unit = {},
    onToggleMute: (Chat) -> Unit = {},
) {
    val listState = rememberLazyListState()
    val motionEnabled = LocalAyuMotionEnabled.current
    val strings = LocalUiStrings.current
    val filtered = remember(state.chats, query, pageFolderId) {
        val inFolder = if (pageFolderId == null) {
            state.chats
        } else {
            state.chats.filter { pageFolderId in it.folderIds }
        }
        if (query.isBlank()) {
            inFolder
        } else {
            inFolder.filter { chat ->
                chat.title.contains(query, ignoreCase = true) ||
                    chat.lastMessagePreview.contains(query, ignoreCase = true)
            }
        }
    }
    val pinned = remember(filtered, query) {
        if (query.isBlank()) filtered.filter { it.pinned } else emptyList()
    }
    val rest = remember(filtered, query) {
        if (query.isBlank()) filtered.filterNot { it.pinned } else filtered
    }

    LaunchedEffect(listState, filtered.size, state.endReached) {
        if (filtered.isEmpty() || state.endReached) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                val total = listState.layoutInfo.totalItemsCount
                if (total > 0 && lastVisible >= total - 9) onLoadMore()
            }
    }

    Crossfade(
        targetState = state.loading && state.chats.isEmpty(),
        animationSpec = if (motionEnabled) AyuMotion.tween(AyuMotion.Standard) else snap(),
        label = "Chat list loading",
    ) { loading ->
        when {
            loading -> ChatListSkeleton()
            filtered.isEmpty() && state.chats.isNotEmpty() -> NoMatches(query)
            filtered.isEmpty() && state.error != null -> ErrorState(state.error.orEmpty())
            filtered.isEmpty() -> EmptyChats(
                archived = state.archived,
                syncDeferred = startupPhase == StartupPhase.SyncDeferred,
                unavailableReason = (bridgeStatus as? BridgeStatus.Unavailable)?.reason,
            )
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (query.isBlank() && pinned.isNotEmpty()) {
                    items(
                        items = pinned,
                        key = { chat -> "chat-${chat.id}" },
                        contentType = { "chat" },
                    ) { chat ->
                        ChatListItem(
                            chat = chat,
                            avatarPath = avatars[chat.id],
                            draft = state.drafts[chat.id],
                            onNeedAvatar = onNeedAvatar,
                            onClick = { onChatClick(chat) },
                            onLongClick = { onChatLongClick(chat) },
                            onSwipePin = { onTogglePin(chat) },
                            onSwipeMute = { onToggleMute(chat) },
                            swipeEnabled = swipeActionsEnabled,
                            modifier = chatItemMotion(motionEnabled),
                        )
                    }
                    if (rest.isNotEmpty()) {
                        item(key = "header-all-chats", contentType = "header") {
                            SectionHeader(
                                title = strings.allChats,
                                modifier = chatItemMotion(motionEnabled),
                            )
                        }
                    }
                }
                items(
                    items = rest,
                    key = { chat -> "chat-${chat.id}" },
                    contentType = { "chat" },
                ) { chat ->
                    ChatListItem(
                        chat = chat,
                        avatarPath = avatars[chat.id],
                        draft = state.drafts[chat.id],
                        onNeedAvatar = onNeedAvatar,
                        onClick = { onChatClick(chat) },
                        onLongClick = { onChatLongClick(chat) },
                        onSwipePin = { onTogglePin(chat) },
                        onSwipeMute = { onToggleMute(chat) },
                            swipeEnabled = swipeActionsEnabled,
                        modifier = chatItemMotion(motionEnabled),
                    )
                }
                if (state.loadingMore) {
                    item(key = "loading-more", contentType = "footer") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact Telegram-style bar. Search replaces the title and actions in place,
 * while the folder strip stays visible below it.
 */
@Composable
private fun ChatListAppBar(
    archived: Boolean,
    searchActive: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    focusRequester: FocusRequester,
    folders: List<UiFolder>,
    onAllFoldersClick: () -> Unit,
    onToggleArchived: () -> Unit,
    onOpenSettings: () -> Unit,
    onMarkAllRead: () -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    val strings = LocalUiStrings.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (searchActive) {
                    IconButton(onClick = onCloseSearch) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.closeSearch,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                            .focusRequester(focusRequester),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = strings.searchLocalChats,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = strings.clearSearch,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (archived) strings.chats else "AyuRust",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (archived) {
                            Text(
                                text = strings.archived,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = strings.searchChats,
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = strings.moreOptions,
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (archived) strings.leaveArchive else strings.archiveAction)
                                },
                                onClick = {
                                    menuOpen = false
                                    onToggleArchived()
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (archived) {
                                            Icons.Filled.Unarchive
                                        } else {
                                            Icons.Filled.Archive
                                        },
                                        contentDescription = null,
                                    )
                                },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DropdownMenuItem(
                                text = { Text(strings.markAllRead) },
                                onClick = {
                                    menuOpen = false
                                    onMarkAllRead()
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.DoneAll,
                                        contentDescription = null,
                                    )
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(strings.settings) },
                                onClick = {
                                    menuOpen = false
                                    onOpenSettings()
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = null,
                                    )
                                },
                            )
                        }
                    }
                }
            }
            FolderTabs(
                folders = folders,
                onAllClick = onAllFoldersClick,
            )
            if (folders.isEmpty()) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
    }
}

/**
 * Telegram renders the jump to message search as the first list row instead of
 * a separate button above the list.
 */
@Composable
private fun SearchMessagesRow(query: String, onClick: () -> Unit) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .height(52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = String.format(strings.searchMessagesFor, query),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = 50.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

private fun LazyItemScope.chatItemMotion(enabled: Boolean): Modifier =
    if (enabled) {
        Modifier.animateItem(AyuMotion.itemFadeIn, AyuMotion.itemPlacement, AyuMotion.itemFadeOut)
    } else {
        Modifier
    }

@Composable
private fun ChatListItem(
    chat: Chat,
    avatarPath: String?,
    draft: String?,
    onNeedAvatar: (Long) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onSwipePin: () -> Unit = {},
    onSwipeMute: () -> Unit = {},
    swipeEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(chat.id, avatarPath) {
        if (avatarPath == null) onNeedAvatar(chat.id)
    }
    Column(modifier) {
        ChatRow(
            chat = chat,
            avatarPath = avatarPath,
            draft = draft,
            onClick = onClick,
            onLongClick = onLongClick,
            onSwipePin = onSwipePin,
            onSwipeMute = onSwipeMute,
            swipeEnabled = swipeEnabled,
        )
        HorizontalDivider(
            modifier = Modifier.padding(start = 78.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/** Fraction of the row width a swipe must travel before its action fires. */
private const val SwipeActionThreshold = 0.30f

/**
 * Telegram-style quick actions: swiping right pins/unpins, swiping left
 * mutes/unmutes. `confirmValueChange` vetoes the dismissal after the callback
 * ran, so the row springs back into place instead of leaving the list.
 */
@Composable
private fun ChatRow(
    chat: Chat,
    avatarPath: String?,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onSwipePin: () -> Unit = {},
    onSwipeMute: () -> Unit = {},
    swipeEnabled: Boolean = true,
) {
    if (!swipeEnabled) {
        ChatRowContent(
            chat = chat,
            avatarPath = avatarPath,
            draft = draft,
            onClick = onClick,
            onLongClick = onLongClick,
        )
        return
    }
    key(chat.id, chat.muted) {
        val dismissState = rememberSwipeToDismissBoxState(
            positionalThreshold = { totalDistance -> totalDistance * SwipeActionThreshold },
            confirmValueChange = { target ->
                when (target) {
                    SwipeToDismissBoxValue.StartToEnd -> {
                        onSwipePin()
                        false
                    }
                    SwipeToDismissBoxValue.EndToStart -> {
                        onSwipeMute()
                        false
                    }
                    SwipeToDismissBoxValue.Settled -> true
                }
            },
        )
        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = {
                ChatSwipeBackground(chat = chat, direction = dismissState.dismissDirection)
            },
            enableDismissFromStartToEnd = true,
            enableDismissFromEndToStart = true,
            gesturesEnabled = true,
        ) {
            ChatRowContent(
                chat = chat,
                avatarPath = avatarPath,
                draft = draft,
                onClick = onClick,
                onLongClick = onLongClick,
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatRowContent(
    chat: Chat,
    avatarPath: String?,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val unread = chat.unreadCount > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (avatarPath != null) {
            coil.compose.AsyncImage(
                model = File(avatarPath),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape),
            )
        } else {
            InitialsAvatar(title = chat.title, color = chat.avatarColor)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = chat.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (chat.pinned) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = strings.pinned,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = draft?.takeIf { it.isNotBlank() }
                        ?.let { strings.draftPrefix + it }
                        ?: chat.lastMessagePreview.ifBlank { strings.noMessagesYet },
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        !draft.isNullOrBlank() -> MaterialTheme.colorScheme.error
                        unread && !chat.muted -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (chat.muted) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Filled.NotificationsOff,
                        contentDescription = strings.muted,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(
            modifier = Modifier.height(44.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatListTimestamp(chat.lastMessageTs),
                style = MaterialTheme.typography.labelSmall,
                color = if (unread && !chat.muted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
            )
            if (unread) {
                UnreadBadge(count = chat.unreadCount, muted = chat.muted)
            }
        }
    }
}

/**
 * Coloured strip revealed under the row while it is dragged: pin on the start
 * side, mute/unmute on the end side, with the action that a completed swipe
 * performs.
 */
@Composable
private fun ChatSwipeBackground(chat: Chat, direction: SwipeToDismissBoxValue) {
    val strings = LocalUiStrings.current
    when (direction) {
        SwipeToDismissBoxValue.Settled -> Unit
        SwipeToDismissBoxValue.StartToEnd -> SwipeActionBackground(
            container = MaterialTheme.colorScheme.primary,
            content = MaterialTheme.colorScheme.onPrimary,
            icon = Icons.Filled.PushPin,
            label = if (chat.pinned) strings.unpin else strings.pin,
            alignToStart = true,
        )
        SwipeToDismissBoxValue.EndToStart -> SwipeActionBackground(
            container = MaterialTheme.colorScheme.secondaryContainer,
            content = MaterialTheme.colorScheme.onSecondaryContainer,
            icon = if (chat.muted) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
            label = if (chat.muted) strings.unmute else strings.mute,
            alignToStart = false,
        )
    }
}

@Composable
private fun SwipeActionBackground(
    container: Color,
    content: Color,
    icon: ImageVector,
    label: String,
    alignToStart: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(container)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (alignToStart) Arrangement.Start else Arrangement.End,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Unread counter pill: accent blue for normal chats, neutral grey for muted
 * ones, matching Telegram's distinction without a second colour palette.
 */
@Composable
private fun UnreadBadge(count: Int, muted: Boolean) {
    val motionEnabled = LocalAyuMotionEnabled.current
    val container = if (muted) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        MaterialTheme.colorScheme.primary
    }
    val content = if (muted) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .background(color = container, shape = RoundedCornerShape(50))
            .then(
                if (motionEnabled) Modifier.animateContentSize(AyuMotion.tween(AyuMotion.Standard)) else Modifier,
            )
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
        )
    }
}

@Composable
private fun MessageBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(text = text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StatusGlyph(
    icon: ImageVector,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(
        modifier = Modifier
            .size(76.dp)
            .clip(CircleShape)
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(34.dp),
        )
    }
}

@Composable
private fun EmptyChats(
    archived: Boolean,
    syncDeferred: Boolean,
    unavailableReason: String?,
) {
    val strings = LocalUiStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StatusGlyph(icon = if (archived) Icons.Filled.Archive else Icons.AutoMirrored.Filled.Chat)
        Spacer(Modifier.height(20.dp))
        Text(
            text = when {
                unavailableReason != null -> strings.rustCoreUnavailable
                archived -> strings.archiveEmpty
                else -> strings.noLocalChatsYet
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = when {
                unavailableReason != null ->
                    "$unavailableReason\n\n${strings.historyUnavailableNote}"
                syncDeferred -> strings.syncNotImplemented
                else -> strings.waitingForDatabase
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun NoMatches(query: String) {
    val strings = LocalUiStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StatusGlyph(icon = Icons.Filled.Search)
        Spacer(Modifier.height(20.dp))
        Text(
            text = strings.noMatches,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = String.format(strings.noLocalChatMatches, query),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ErrorState(message: String) {
    val strings = LocalUiStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StatusGlyph(
            icon = Icons.Filled.Warning,
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = strings.couldNotReadLocalChats,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Thin strip along the bottom of the chat list that pages folders even when
 * chat-row swipe actions are enabled. It sits outside the rows, so a swipe here
 * never pins or mutes a chat.
 */
@Composable
private fun FolderSwipeBar(
    modifier: Modifier,
    onSwipe: (Int) -> Unit,
) {
    var accumulated by remember { mutableFloatStateOf(0f) }
    Box(
        modifier = modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { accumulated = 0f },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    accumulated += amount
                },
                onDragEnd = {
                    val threshold = 10.dp.toPx()
                    when {
                        accumulated > threshold -> onSwipe(-1)
                        accumulated < -threshold -> onSwipe(1)
                    }
                    accumulated = 0f
                },
                onDragCancel = { accumulated = 0f },
            )
        },
    )
}
