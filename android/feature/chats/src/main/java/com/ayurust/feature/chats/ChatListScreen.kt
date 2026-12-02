package com.ayurust.feature.chats

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.StartupPhase
import com.ayurust.data.repository.ChatListState
import com.ayurust.feature.chats.stories.StoriesStrip
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
import com.ayurust.ui.components.ChatListSkeleton
import com.ayurust.ui.components.FolderCounterMode
import com.ayurust.ui.components.FolderTabMode
import com.ayurust.ui.components.FolderTabs
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.components.SectionHeader
import com.ayurust.ui.components.UiFolder
import com.ayurust.ui.components.formatListTimestamp
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.io.File

/**
 * One account slot rendered in the side drawer. The app module owns slot
 * storage and formats [title]/[subtitle]; this module only draws them.
 */
data class DrawerAccount(
    val slot: Int,
    val title: String,
    val subtitle: String?,
    val active: Boolean,
)

/** Keeps the multi-select ids across configuration changes and process death. */
private val SelectionIdsSaver = listSaver<Set<Long>, Long>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/**
 * Telegram-style dialog list: compact app bar with inline search, folder tabs,
 * pinned dialogs above an "All chats" caption, and dense 72dp rows.
 *
 * [folders] is empty by default, so callers that do not use dialog folders keep
 * the plain single-list layout. Search only filters already loaded dialogs; the
 * extra "Search messages" row delegates server-side search through
 * [onSearchMessages].
 *
 * [chatSwipeRightAction] and [chatSwipeLeftAction] are the logical swipe
 * directions a user sees; RTL layouts mirror the sides. Both default to the
 * behaviour that predates the setting: right pins, left mutes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    state: ChatListState,
    bridgeStatus: BridgeStatus,
    startupPhase: StartupPhase,
    onChatClick: (Chat) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProfile: (() -> Unit)? = null,
    onDrawerOpenChange: (Boolean) -> Unit = {},
    onOpenGhost: () -> Unit = {},
    onSearchMessages: (String) -> Unit,
    onToggleArchived: () -> Unit,
    onMarkAllRead: () -> Unit = {},
    onLoadMore: () -> Unit,
    folders: List<com.ayurust.data.model.Folder> = emptyList(),
    selectedFolderId: Long? = null,
    onSelectFolder: (Long?) -> Unit = {},
    /** Restores the list after the chat screen covered it. */
    scrollPosition: (String) -> ChatListScrollPosition? = { null },
    onScrollPositionChange: (String, Int, Int) -> Unit = { _, _, _ -> },
    folderCountersVisible: Boolean = true,
    folderIconsVisible: Boolean = true,
    folderTabMode: FolderTabMode = FolderTabMode.ICONS_AND_TITLES,
    folderCounterMode: FolderCounterMode = FolderCounterMode.ALL_UNREAD,
    hideAllChatsTab: Boolean = false,
    hideArchiveFromChatList: Boolean = false,
    blockArchiveUnarchiveSwipe: Boolean = false,
    hideNewMessageFab: Boolean = false,
    underlineActiveFolder: Boolean = false,
    centerTitle: Boolean = false,
    searchInTopBar: Boolean = true,
    ghostShortcutVisible: Boolean = true,
    archiveShortcutVisible: Boolean = true,
    roundedChatAvatars: Boolean = false,
    compactChatRows: Boolean = false,
    chatPreviewsVisible: Boolean = true,
    avatars: Map<Long, String> = emptyMap(),
    /**
     * Live avatar map for the app path. Rows read it themselves, so a finished
     * avatar download recomposes only that row instead of the whole list.
     */
    avatarState: androidx.compose.runtime.State<Map<Long, String>>? = null,
    onNeedAvatar: (Long) -> Unit = {},
    stories: List<com.ayurust.data.model.StoryPeer> = emptyList(),
    storiesVisible: Boolean = true,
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
    onMarkUnread: (Chat) -> Unit = {},
    onDeleteChat: (Chat) -> Unit = {},
    swipeActionsEnabled: Boolean = true,
    /** Logical action of a rightward swipe on a chat row; RTL mirrors the sides. */
    chatSwipeRightAction: ChatSwipeAction = ChatRowSwipePolicy.defaultRight,
    chatSwipeLeftAction: ChatSwipeAction = ChatRowSwipePolicy.defaultLeft,
    onToggleArchive: (Chat) -> Unit = {},
    onStartChat: (String) -> Unit = {},
    onOpenGroupCreate: () -> Unit = {},
    onOpenChannelCreate: () -> Unit = {},
    onOpenContacts: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
    profileName: String? = null,
    /** Cached photo of the signed-in account for the drawer header. */
    profileAvatarPath: String? = null,
    /** Registered account slots; empty keeps the single-account drawer. */
    drawerAccounts: List<DrawerAccount> = emptyList(),
    onAddAccount: (() -> Unit)? = null,
    onSwitchAccount: (Int) -> Unit = {},
    onDeleteAccount: (Int) -> Unit = {},
    newChatError: String? = null,
    onClearNewChatError: () -> Unit = {},
    /** One-shot confirmation/failure of a list action, shown as a toast. */
    notice: String? = null,
    onNoticeShown: () -> Unit = {},
    /** True while a multi-select batch is running; its buttons are disabled. */
    bulkInProgress: Boolean = false,
    /** Deletes the selected chats sequentially. */
    onDeleteChats: (List<Chat>) -> Unit = { chats -> chats.forEach(onDeleteChat) },
    /** Archives (`true`) or unarchives (`false`) the selected chats. */
    onArchiveChats: (List<Chat>, Boolean) -> Unit = { _, _ -> },
    /**
     * Full-cache search results for the current query. `null` keeps the local
     * filter over loaded rows; a list may be empty when nothing matches.
     */
    searchResults: List<Chat>? = null,
    /** Called on every search-field change so the ViewModel can query SQLite. */
    onSearchQueryChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var actionChat by remember { mutableStateOf<Chat?>(null) }
    var muteStepOpen by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<Chat?>(null) }
    var bulkDeleteTargets by remember { mutableStateOf<List<Chat>?>(null) }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable(stateSaver = SelectionIdsSaver) {
        mutableStateOf(emptySet<Long>())
    }
    LaunchedEffect(actionChat) {
        muteStepOpen = false
    }
    var newChatOpen by remember { mutableStateOf(false) }
    var newChatName by remember { mutableStateOf("") }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val motionEnabled = LocalAyuMotionEnabled.current
    val strings = LocalUiStrings.current
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(query) { onSearchQueryChange(query) }
    LaunchedEffect(notice) {
        notice?.let { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
            onNoticeShown()
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestDrawerOpenChange = rememberUpdatedState(onDrawerOpenChange)
    val drawer = remember(scope) {
        DrawerMotionState(scope) { open -> latestDrawerOpenChange.value(open) }
    }
    drawer.animationsEnabled = motionEnabled
    BackHandler(enabled = drawer.presented) {
        drawer.close()
    }
    val exitSelection = {
        selectionMode = false
        selectedIds = emptySet()
    }
    val enterSelection: (Chat?) -> Unit = { chat ->
        selectionMode = true
        selectedIds = chat?.let { setOf(it.id) } ?: emptySet()
    }
    val toggleSelected: (Chat) -> Unit = { chat ->
        selectedIds = ChatBulkPolicy.toggleSelection(selectedIds, chat.id)
    }
    BackHandler(enabled = selectionMode && !drawer.presented) {
        exitSelection()
    }
    val selectedChats = remember(state.chats, selectedIds) {
        state.chats.filter { it.id in selectedIds }
    }
    val canDeleteSelection = ChatBulkPolicy.allCanDelete(selectedChats)
    val canArchiveSelection = ChatBulkPolicy.allCanArchive(selectedChats)
    val selectionArchived = ChatBulkPolicy.archiveAction(selectedChats) == ChatBulkAction.UNARCHIVE
    DisposableEffect(Unit) {
        onDispose { onDrawerOpenChange(false) }
    }

    // Page 0 is "All chats" unless that tab is hidden; folder pages follow the
    // server order either way.
    val pages = remember(folders, hideAllChatsTab) {
        FolderTabPolicy.pages(folders, hideAllChatsTab)
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val effectiveFolderTabMode = remember(folderTabMode, folderIconsVisible) {
        FolderTabPolicy.effectiveMode(folderTabMode, folderIconsVisible)
    }

    LaunchedEffect(pagerState, pages) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            // The first emission is the initial page, often "All chats". Acting
            // on it cleared a folder restored from settings before the sync
            // effect below could move the pager there, so the strip highlighted
            // "Все" while the repository still filtered a user folder. Only
            // later (user or programmatic) page changes update the filter.
            .drop(1)
            .collect { page ->
                onSelectFolder(pages.getOrNull(page))
            }
    }

    // With the "All chats" tab hidden there is no page for a null selection;
    // select the first folder so the stored filter matches the visible page.
    LaunchedEffect(hideAllChatsTab, folders, selectedFolderId) {
        if (hideAllChatsTab && selectedFolderId == null) {
            pages.firstOrNull()?.let(onSelectFolder)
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

    val uiFolders = remember(
        folders,
        pages,
        state.chats,
        pagerState.currentPage,
        motionEnabled,
        folderCounterMode,
    ) {
        folders.map { folder ->
            val page = pages.indexOf(folder.id)
            UiFolder(
                id = folder.id,
                title = folder.title,
                icon = folder.emoticon,
                unread = FilterCountersPolicy.count(
                    mode = folderCounterMode,
                    serverUnread = folder.unreadCount,
                    folderId = folder.id,
                    chats = state.chats,
                ),
                selected = pages.getOrNull(pagerState.currentPage) == folder.id,
                onClick = {
                    if (page >= 0) {
                        scope.launch {
                            if (motionEnabled) {
                                pagerState.animateScrollToPage(page)
                            } else {
                                pagerState.scrollToPage(page)
                            }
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

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val drawerWidth = minOf(maxWidth * 0.9f, 360.dp)
        val drawerWidthPx = with(LocalDensity.current) { drawerWidth.toPx() }
        val drawerDirection = if (rtl) -1f else 1f
        // The chat list is normally drawn straight into the window: a layer is
        // only allocated while the drawer actually moves. Reading `progress`
        // inside the graphicsLayer block keeps the list out of recomposition.
        val drawerLayerActive by remember {
            derivedStateOf { DrawerMotion.clampProgress(drawer.progress) > 0.001f }
        }
        val drawerModifier = if (drawerLayerActive) {
            Modifier.graphicsLayer {
                val progress = DrawerMotion.clampProgress(drawer.progress)
                translationX = drawerDirection * DrawerMotion.parallax(progress) * density
                val scale = DrawerMotion.contentScale(progress)
                scaleX = scale
                scaleY = scale
            }
        } else {
            Modifier
        }

    Scaffold(
        modifier = modifier
            .imePadding()
            .then(drawerModifier),
        containerColor = MaterialTheme.colorScheme.surface,
        floatingActionButton = {
            if (!hideNewMessageFab) {
                androidx.compose.material3.FloatingActionButton(
                    onClick = { newChatOpen = true },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = strings.newMessage)
                }
            }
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
                folderCountersVisible = folderCountersVisible,
                folderCounterMode = folderCounterMode,
                folderTabMode = effectiveFolderTabMode,
                showAllChatsTab = !hideAllChatsTab,
                newChatInMenu = hideNewMessageFab,
                onNewChat = { newChatOpen = true },
                underlineActiveFolder = underlineActiveFolder,
                centerTitle = centerTitle,
                searchInTopBar = searchInTopBar,
                onAllFoldersClick = {
                    scope.launch {
                        if (motionEnabled) pagerState.animateScrollToPage(0) else pagerState.scrollToPage(0)
                    }
                },
                onToggleArchived = onToggleArchived,
                onOpenMenu = {
                    drawer.open()
                },
                onMarkAllRead = onMarkAllRead,
                selectionActive = selectionMode,
                selectedCount = selectedIds.size,
                canDeleteSelection = canDeleteSelection,
                canArchiveSelection = canArchiveSelection,
                selectionArchived = selectionArchived,
                bulkInProgress = bulkInProgress,
                onCancelSelection = { exitSelection() },
                onEnterSelection = { enterSelection(null) },
                onDeleteSelection = { bulkDeleteTargets = selectedChats },
                onArchiveSelection = {
                    val targets = selectedChats
                    val archive = !selectionArchived
                    exitSelection()
                    onArchiveChats(targets, archive)
                },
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

            if (storiesVisible) {
                StoriesStrip(
                    stories = if (state.archived) emptyList() else stories,
                    avatars = avatars,
                    avatarState = avatarState,
                    loading = storiesLoading && !state.archived,
                    adding = storiesAdding,
                    addError = storiesError,
                    onOpen = onOpenStories,
                    onNeedAvatar = onNeedAvatar,
                    onAddStory = onAddStory,
                    onDismissAddError = onDismissStoriesError,
                )
            }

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
                        scrollPosition = scrollPosition,
                        onScrollPositionChange = onScrollPositionChange,
                        searchResults = searchResults,
                        avatars = avatars,
                        avatarState = avatarState,
                        avatarShape = if (roundedChatAvatars) {
                            RoundedCornerShape(16.dp)
                        } else {
                            CircleShape
                        },
                        compactRows = compactChatRows,
                        chatPreviewsVisible = chatPreviewsVisible,
                        onNeedAvatar = onNeedAvatar,
                        onChatClick = { chat ->
                            if (selectionMode) toggleSelected(chat) else onChatClick(chat)
                        },
                        onChatLongClick = { chat ->
                            if (selectionMode) toggleSelected(chat) else actionChat = chat
                        },
                        selectionActive = selectionMode,
                        selectedIds = selectedIds,
                        swipeActionsEnabled = swipeActionsEnabled,
                        blockArchiveUnarchiveSwipe = blockArchiveUnarchiveSwipe,
                        chatSwipeRightAction = chatSwipeRightAction,
                        chatSwipeLeftAction = chatSwipeLeftAction,
                        onSwipeArchive = onToggleArchive,
                        onSwipeDelete = { chat -> deleteCandidate = chat },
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

        // A narrow strip at the logical start edge starts an opening drag.
        // It stays composed while the drawer animates so the gesture node is
        // not disposed mid-drag; when open, the sheet and scrim sit above it.
        Box(
            Modifier
                .align(Alignment.TopStart)
                .width(DrawerMotion.EdgeSwipeWidthDp.dp)
                .fillMaxHeight()
                .drawerDragGestures(
                    enabled = !drawer.isOpen,
                    rtl = rtl,
                    drawerWidthPx = drawerWidthPx,
                    edgeWidth = DrawerMotion.EdgeSwipeWidthDp.dp,
                    onDragStart = { drawer.startDrag() },
                    onDrag = { delta -> drawer.dragBy(delta) },
                    onDragEnd = { velocity -> drawer.endDrag(velocity) },
                ),
        )

        if (drawer.presented) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = DrawerMotion.scrimAlpha(drawer.progress)
                    }
                    .background(Color.Black)
                    .drawerScrimGestures(
                        rtl = rtl,
                        drawerWidthPx = drawerWidthPx,
                        onTap = { drawer.close() },
                        onDragStart = { drawer.startDrag() },
                        onDrag = { delta -> drawer.dragBy(delta) },
                        onDragEnd = { velocity -> drawer.endDrag(velocity) },
                    ),
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .width(drawerWidth)
                    .fillMaxHeight()
                    // The drag node must sit outside the translation layer:
                    // otherwise every move would shift the local pointer
                    // coordinate space and the sheet would stop following.
                    .drawerDragGestures(
                        enabled = true,
                        rtl = rtl,
                        drawerWidthPx = drawerWidthPx,
                        onDragStart = { drawer.startDrag() },
                        onDrag = { delta -> drawer.dragBy(delta) },
                        onDragEnd = { velocity -> drawer.endDrag(velocity) },
                    )
                    .graphicsLayer {
                        translationX =
                            drawerDirection * (drawer.progress - 1f) * size.width
                    },
            ) {
                ChatListDrawer(
                    profileName = profileName,
                    profileAvatarPath = profileAvatarPath,
                    archived = state.archived,
                    onClose = { drawer.close() },
                    onContacts = onOpenContacts,
                    onToggleArchived = onToggleArchived,
                    onNewGroup = onOpenGroupCreate,
                    onNewChannel = onOpenChannelCreate,
                    onSettings = onOpenSettings,
                    onProfile = onOpenProfile,
                    onGhost = onOpenGhost,
                    ghostShortcutVisible = ghostShortcutVisible,
                    archiveShortcutVisible = ArchiveVisibilityPolicy.showsArchiveRow(
                        shortcutVisible = archiveShortcutVisible,
                        hideFromChatList = hideArchiveFromChatList,
                    ),
                    onPlugins = onOpenPlugins,
                    accounts = drawerAccounts,
                    onAddAccount = onAddAccount,
                    onSwitchAccount = onSwitchAccount,
                    onDeleteAccount = onDeleteAccount,
                )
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
        ModalBottomSheet(
            onDismissRequest = {
                actionChat = null
                muteStepOpen = false
            },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
            ) {
                if (muteStepOpen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { muteStepOpen = false }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = strings.muteChat,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    listOf(
                        strings.muteForHour to 3_600L,
                        strings.muteForEightHours to 28_800L,
                        strings.muteForTwoDays to 172_800L,
                        strings.muteForever to null,
                    ).forEach { (label, seconds) ->
                        ChatActionRow(
                            icon = Icons.Filled.NotificationsOff,
                            label = label,
                            onClick = {
                                onMuteFor(target, seconds)
                                actionChat = null
                                muteStepOpen = false
                            },
                        )
                    }
                } else {
                    Text(
                        text = target.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                    )
                    ChatActionRow(
                        icon = Icons.Filled.PushPin,
                        label = if (target.pinned) strings.unpin else strings.pin,
                        onClick = {
                            onTogglePin(target)
                            actionChat = null
                        },
                    )
                    if (target.muted) {
                        ChatActionRow(
                            icon = Icons.Filled.NotificationsOff,
                            label = strings.unmuteChat,
                            onClick = {
                                onToggleMute(target)
                                actionChat = null
                            },
                        )
                    } else {
                        ChatActionRow(
                            icon = Icons.Filled.NotificationsOff,
                            label = strings.mute,
                            onClick = { muteStepOpen = true },
                        )
                    }
                    ChatActionRow(
                        icon = Icons.Filled.DoneAll,
                        label = strings.markAsRead,
                        onClick = {
                            onMarkRead(target)
                            actionChat = null
                        },
                    )
                    if (MarkUnreadPolicy.canMarkUnread(target.kind, target.unreadCount)) {
                        ChatActionRow(
                            icon = Icons.Filled.MarkChatUnread,
                            label = strings.markAsUnread,
                            onClick = {
                                onMarkUnread(target)
                                actionChat = null
                            },
                        )
                    }
                    ChatActionRow(
                        icon = Icons.Filled.CheckCircle,
                        label = strings.selectAll,
                        onClick = {
                            actionChat = null
                            enterSelection(target)
                        },
                    )
                    ChatActionRow(
                        icon = Icons.Filled.Delete,
                        label = strings.deleteChat,
                        tint = MaterialTheme.colorScheme.error,
                        onClick = { deleteCandidate = target },
                    )
                }
            }
        }
    }

    deleteCandidate?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text(strings.deleteChatQuestion) },
            text = { Text(strings.deleteChatText) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onDeleteChat(target)
                        deleteCandidate = null
                        actionChat = null
                    },
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { deleteCandidate = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    bulkDeleteTargets?.let { targets ->
        AlertDialog(
            onDismissRequest = { bulkDeleteTargets = null },
            title = { Text(strings.deleteChatQuestion) },
            text = { Text(strings.deleteChatText) },
            confirmButton = {
                TextButton(
                    enabled = !bulkInProgress,
                    onClick = {
                        // Drop the dialog before starting so a second tap
                        // cannot queue the same batch twice.
                        bulkDeleteTargets = null
                        exitSelection()
                        onDeleteChats(targets)
                    },
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { bulkDeleteTargets = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@Composable
private fun ChatActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint)
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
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
    scrollPosition: (String) -> ChatListScrollPosition? = { null },
    onScrollPositionChange: (String, Int, Int) -> Unit = { _, _, _ -> },
    searchResults: List<Chat>? = null,
    avatars: Map<Long, String>,
    avatarState: androidx.compose.runtime.State<Map<Long, String>>? = null,
    avatarShape: Shape,
    compactRows: Boolean,
    chatPreviewsVisible: Boolean,
    onNeedAvatar: (Long) -> Unit,
    onChatClick: (Chat) -> Unit,
    onChatLongClick: (Chat) -> Unit,
    selectionActive: Boolean = false,
    selectedIds: Set<Long> = emptySet(),
    swipeActionsEnabled: Boolean = true,
    blockArchiveUnarchiveSwipe: Boolean = false,
    chatSwipeRightAction: ChatSwipeAction = ChatRowSwipePolicy.defaultRight,
    chatSwipeLeftAction: ChatSwipeAction = ChatRowSwipePolicy.defaultLeft,
    onSwipeArchive: (Chat) -> Unit = {},
    onSwipeDelete: (Chat) -> Unit = {},
    onLoadMore: () -> Unit,
    startupPhase: StartupPhase,
    bridgeStatus: BridgeStatus,
    onTogglePin: (Chat) -> Unit = {},
    onToggleMute: (Chat) -> Unit = {},
) {
    val scrollKey = "${if (state.archived) "archive" else "main"}:${pageFolderId ?: 0L}"
    val initialScroll = remember(scrollKey) { scrollPosition(scrollKey) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialScroll?.index ?: 0,
        initialFirstVisibleItemScrollOffset = initialScroll?.offset ?: 0,
    )
    DisposableEffect(listState, scrollKey) {
        onDispose {
            onScrollPositionChange(
                scrollKey,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }
    }
    val motionEnabled = LocalAyuMotionEnabled.current
    val strings = LocalUiStrings.current
    val filtered = remember(state.chats, query, pageFolderId, searchResults) {
        val inFolder = if (pageFolderId == null) {
            state.chats
        } else {
            state.chats.filter { pageFolderId in it.folderIds }
        }
        if (query.isBlank()) {
            inFolder
        } else {
            // Prefer SQLite-wide results; fall back to the loaded window until
            // the asynchronous query returns.
            val source = searchResults
                ?: inFolder.filter { chat ->
                    chat.title.contains(query, ignoreCase = true) ||
                        chat.lastMessagePreview.contains(query, ignoreCase = true)
                }
            if (pageFolderId == null) {
                source
            } else {
                source.filter { pageFolderId in it.folderIds }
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
                modifier = Modifier.fillMaxSize()
                    .testTag("chat-list-${pageFolderId ?: "all"}"),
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
                            avatarPath = avatarState?.value?.get(chat.id) ?: avatars[chat.id],
                            avatarShape = avatarShape,
                            compactRows = compactRows,
                            chatPreviewsVisible = chatPreviewsVisible,
                            draft = state.drafts[chat.id],
                            onNeedAvatar = onNeedAvatar,
                            onClick = { onChatClick(chat) },
                            onLongClick = { onChatLongClick(chat) },
                            selectionActive = selectionActive,
                            selected = selectionActive && chat.id in selectedIds,
                            onSwipePin = { onTogglePin(chat) },
                            onSwipeMute = { onToggleMute(chat) },
                            onSwipeArchive = { onSwipeArchive(chat) },
                            onSwipeDelete = { onSwipeDelete(chat) },
                            swipeEnabled = swipeActionsEnabled && !selectionActive,
                            blockArchiveUnarchiveSwipe = blockArchiveUnarchiveSwipe,
                            swipeRightAction = chatSwipeRightAction,
                            swipeLeftAction = chatSwipeLeftAction,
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
                        avatarPath = avatarState?.value?.get(chat.id) ?: avatars[chat.id],
                        avatarShape = avatarShape,
                        compactRows = compactRows,
                        chatPreviewsVisible = chatPreviewsVisible,
                        draft = state.drafts[chat.id],
                        onNeedAvatar = onNeedAvatar,
                        onClick = { onChatClick(chat) },
                        onLongClick = { onChatLongClick(chat) },
                        selectionActive = selectionActive,
                        selected = selectionActive && chat.id in selectedIds,
                        onSwipePin = { onTogglePin(chat) },
                        onSwipeMute = { onToggleMute(chat) },
                        onSwipeArchive = { onSwipeArchive(chat) },
                        onSwipeDelete = { onSwipeDelete(chat) },
                        swipeEnabled = swipeActionsEnabled && !selectionActive,
                        blockArchiveUnarchiveSwipe = blockArchiveUnarchiveSwipe,
                        swipeRightAction = chatSwipeRightAction,
                        swipeLeftAction = chatSwipeLeftAction,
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
                } else if (state.syncing && !state.endReached && query.isBlank()) {
                    item(key = "syncing-dialogs", contentType = "footer") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.syncingChats,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
private fun ChatListDrawer(
    profileName: String?,
    profileAvatarPath: String?,
    archived: Boolean,
    onClose: () -> Unit,
    onContacts: () -> Unit,
    onToggleArchived: () -> Unit,
    onNewGroup: () -> Unit,
    onNewChannel: () -> Unit,
    onSettings: () -> Unit,
    onProfile: (() -> Unit)?,
    onGhost: () -> Unit,
    ghostShortcutVisible: Boolean,
    archiveShortcutVisible: Boolean = true,
    onPlugins: () -> Unit,
    accounts: List<DrawerAccount> = emptyList(),
    onAddAccount: (() -> Unit)? = null,
    onSwitchAccount: (Int) -> Unit = {},
    onDeleteAccount: (Int) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val name = profileName?.trim()?.takeIf { it.isNotEmpty() } ?: "AyuRust"
    val profileAction = onProfile
    val drawerItemColors = androidx.compose.material3.NavigationDrawerItemDefaults.colors(
        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.onSurface,
        unselectedIconColor = MaterialTheme.colorScheme.primary,
        unselectedTextColor = MaterialTheme.colorScheme.onSurface,
    )
    var deleteCandidate by remember { mutableStateOf<DrawerAccount?>(null) }
    ModalDrawerSheet {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
                    .then(
                        if (profileAction != null) {
                            Modifier.clickable(
                                role = Role.Button,
                                onClickLabel = strings.openProfile,
                            ) {
                                onClose()
                                profileAction()
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 20.dp, vertical = 22.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        if (profileAvatarPath != null) {
                            coil.compose.AsyncImage(
                                model = java.io.File(profileAvatarPath),
                                contentDescription = null,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape),
                            )
                        } else {
                            InitialsAvatar(
                                title = name,
                                color = 0xFF3390EC.toInt(),
                                size = 64.dp,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = name,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = strings.drawerSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (profileAction != null) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (accounts.isNotEmpty()) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Text(
                    text = strings.accounts,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
                )
                accounts.forEach { account ->
                    DrawerAccountRow(
                        account = account,
                        onSwitch = { onSwitchAccount(account.slot) },
                        onDelete = { deleteCandidate = account },
                    )
                }
                if (onAddAccount != null) {
                    TextButton(
                        onClick = onAddAccount,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(strings.addAccount)
                    }
                }
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            NavigationDrawerItem(
                label = { Text(strings.contacts) },
                icon = { Icon(Icons.Filled.People, contentDescription = null) },
                selected = false,
                colors = drawerItemColors,
                onClick = { onClose(); onContacts() },
            )
            if (archiveShortcutVisible) {
                NavigationDrawerItem(
                    label = {
                        Text(if (archived) strings.leaveArchive else strings.archiveAction)
                    },
                    icon = {
                        Icon(
                            if (archived) Icons.Filled.Unarchive else Icons.Filled.Archive,
                            contentDescription = null,
                        )
                    },
                    selected = false,
                colors = drawerItemColors,
                    onClick = { onClose(); onToggleArchived() },
                )
            }
            NavigationDrawerItem(
                label = { Text(strings.newGroup) },
                icon = { Icon(Icons.Filled.GroupAdd, contentDescription = null) },
                selected = false,
                colors = drawerItemColors,
                onClick = { onClose(); onNewGroup() },
            )
            NavigationDrawerItem(
                label = { Text(strings.newChannel) },
                icon = { Icon(Icons.Filled.Campaign, contentDescription = null) },
                selected = false,
                colors = drawerItemColors,
                onClick = { onClose(); onNewChannel() },
            )
            NavigationDrawerItem(
                label = { Text(strings.settings) },
                icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                selected = false,
                colors = drawerItemColors,
                onClick = { onClose(); onSettings() },
            )
            NavigationDrawerItem(
                label = { Text(strings.plugins) },
                icon = { Icon(Icons.Filled.Extension, contentDescription = null) },
                selected = false,
                colors = drawerItemColors,
                onClick = { onClose(); onPlugins() },
            )
            if (ghostShortcutVisible) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                NavigationDrawerItem(
                    label = {
                        Column {
                            Text(strings.ghostMode)
                            Text(
                                strings.ghostModeHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    icon = { Icon(Icons.Filled.NotificationsOff, contentDescription = null) },
                    selected = false,
                colors = drawerItemColors,
                    onClick = { onClose(); onGhost() },
                )
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
    deleteCandidate?.let { account ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text(strings.deleteAccountConfirmTitle) },
            text = {
                Text(String.format(strings.deleteAccountConfirmText, account.title))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCandidate = null
                        onDeleteAccount(account.slot)
                    },
                ) { Text(strings.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text(strings.cancel) }
            },
        )
    }
}

/** One slot row: name/handle, active marker, switch and delete actions. */
@Composable
private fun DrawerAccountRow(
    account: DrawerAccount,
    onSwitch: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialsAvatar(
            title = account.title,
            color = 0xFF3390EC.toInt(),
            size = 36.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = account.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            account.subtitle?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (account.active) {
            Icon(
                Icons.Filled.Check,
                contentDescription = strings.activeAccount,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
        } else {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(
                    onClick = onSwitch,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(strings.switchAccount, style = MaterialTheme.typography.labelSmall)
                }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        strings.delete,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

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
    folderCountersVisible: Boolean = true,
    folderCounterMode: FolderCounterMode = FolderCounterMode.ALL_UNREAD,
    folderTabMode: FolderTabMode = FolderTabMode.ICONS_AND_TITLES,
    showAllChatsTab: Boolean = true,
    newChatInMenu: Boolean = false,
    onNewChat: () -> Unit = {},
    underlineActiveFolder: Boolean = false,
    centerTitle: Boolean = false,
    searchInTopBar: Boolean = true,
    onAllFoldersClick: () -> Unit,
    onToggleArchived: () -> Unit,
    onOpenMenu: () -> Unit,
    onMarkAllRead: () -> Unit = {},
    selectionActive: Boolean = false,
    selectedCount: Int = 0,
    canDeleteSelection: Boolean = false,
    canArchiveSelection: Boolean = false,
    selectionArchived: Boolean = false,
    bulkInProgress: Boolean = false,
    onCancelSelection: () -> Unit = {},
    onEnterSelection: () -> Unit = {},
    onDeleteSelection: () -> Unit = {},
    onArchiveSelection: () -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    val strings = LocalUiStrings.current
    Surface(
        // Black-to-accent wash keeps the header part of the Ayu canvas instead of
        // a flat grey band; the accent is the user's palette (red by default).
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.background(
            Brush.verticalGradient(
                0f to MaterialTheme.colorScheme.surface,
                1f to MaterialTheme.colorScheme.primary.copy(alpha = 0.06f),
            ),
        ),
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
                if (selectionActive) {
                    IconButton(onClick = onCancelSelection) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = strings.cancel,
                        )
                    }
                    Text(
                        text = selectedCount.toString(),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    if (canDeleteSelection) {
                        IconButton(
                            enabled = !bulkInProgress,
                            onClick = onDeleteSelection,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = strings.delete,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (canArchiveSelection) {
                        IconButton(
                            enabled = !bulkInProgress,
                            onClick = onArchiveSelection,
                        ) {
                            Icon(
                                imageVector = if (selectionArchived) {
                                    Icons.Filled.Unarchive
                                } else {
                                    Icons.Filled.Archive
                                },
                                contentDescription = if (selectionArchived) {
                                    strings.chatSwipeActionUnarchive
                                } else {
                                    strings.archiveAction
                                },
                            )
                        }
                    }
                } else if (searchActive) {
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
                    Box(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onOpenMenu) {
                                Icon(
                                    imageVector = Icons.Filled.Menu,
                                    contentDescription = strings.openMenu,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (centerTitle) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                ChatListTitle(
                                    archived = archived,
                                    center = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 8.dp),
                                )
                            }
                            if (searchInTopBar) {
                                IconButton(onClick = onOpenSearch) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = strings.searchChats,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = strings.moreOptions,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                ) {
                                    if (!searchInTopBar) {
                                        DropdownMenuItem(
                                            text = { Text(strings.searchChats) },
                                            onClick = {
                                                menuOpen = false
                                                onOpenSearch()
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Filled.Search,
                                                    contentDescription = null,
                                                )
                                            },
                                        )
                                    }
                                    if (newChatInMenu) {
                                        // The FAB is hidden, so the menu keeps the
                                        // compose action reachable.
                                        DropdownMenuItem(
                                            text = { Text(strings.newMessage) },
                                            onClick = {
                                                menuOpen = false
                                                onNewChat()
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Filled.Add,
                                                    contentDescription = null,
                                                )
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(strings.selectChats) },
                                        onClick = {
                                            menuOpen = false
                                            onEnterSelection()
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = null,
                                            )
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (archived) {
                                                    strings.leaveArchive
                                                } else {
                                                    strings.archiveAction
                                                },
                                            )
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
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                    )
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
                                }
                            }
                        }
                        if (centerTitle) {
                            val maxTitleWidth = (LocalConfiguration.current.screenWidthDp.dp - 176.dp)
                                .coerceAtLeast(96.dp)
                            ChatListTitle(
                                archived = archived,
                                center = true,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .widthIn(max = maxTitleWidth),
                            )
                        }
                    }
                }
            }
            FolderTabs(
                folders = folders,
                onAllClick = onAllFoldersClick,
                showCounters = folderCountersVisible,
                underlineSelected = underlineActiveFolder,
                tabMode = folderTabMode,
                counterMode = folderCounterMode,
                showAllChatsTab = showAllChatsTab,
            )
            if (folders.isEmpty()) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                )
            }
        }
    }
}

@Composable
private fun ChatListTitle(
    archived: Boolean,
    center: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(
            text = if (archived) strings.chats else "AyuRust",
            modifier = Modifier,
            style = MaterialTheme.typography.titleLarge,
            textAlign = if (center) TextAlign.Center else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (archived) {
            Text(
                text = strings.archived,
                modifier = Modifier,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = if (center) TextAlign.Center else TextAlign.Start,
                maxLines = 1,
            )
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

private val ChatRowHeight = 72.dp
private val CompactChatRowMinHeight = 62.dp
private val ChatAvatarSize = 54.dp
private val CompactChatAvatarSize = 46.dp

@Composable
private fun ChatListItem(
    chat: Chat,
    avatarPath: String?,
    avatarShape: Shape,
    compactRows: Boolean,
    chatPreviewsVisible: Boolean,
    draft: String?,
    onNeedAvatar: (Long) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    selectionActive: Boolean = false,
    selected: Boolean = false,
    onSwipePin: () -> Unit = {},
    onSwipeMute: () -> Unit = {},
    onSwipeArchive: () -> Unit = {},
    onSwipeDelete: () -> Unit = {},
    swipeEnabled: Boolean = true,
    blockArchiveUnarchiveSwipe: Boolean = false,
    swipeRightAction: ChatSwipeAction = ChatRowSwipePolicy.defaultRight,
    swipeLeftAction: ChatSwipeAction = ChatRowSwipePolicy.defaultLeft,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(chat.id, avatarPath) {
        if (avatarPath == null) onNeedAvatar(chat.id)
    }
    Column(modifier) {
        ChatRow(
            chat = chat,
            avatarPath = avatarPath,
            avatarShape = avatarShape,
            compactRows = compactRows,
            chatPreviewsVisible = chatPreviewsVisible,
            draft = draft,
            onClick = onClick,
            onLongClick = onLongClick,
            selectionActive = selectionActive,
            selected = selected,
            onSwipePin = onSwipePin,
            onSwipeMute = onSwipeMute,
            onSwipeArchive = onSwipeArchive,
            onSwipeDelete = onSwipeDelete,
            swipeEnabled = swipeEnabled,
            blockArchiveUnarchiveSwipe = blockArchiveUnarchiveSwipe,
            swipeRightAction = swipeRightAction,
            swipeLeftAction = swipeLeftAction,
        )
    }
}

/** Fraction of the row width a swipe must travel before its action fires. */
private const val SwipeActionThreshold = 0.30f

/**
 * Telegram-style quick actions. The action of each direction is configured in
 * Settings ([ChatRowSwipePolicy]); the shipped default still pins on a right
 * swipe and mutes on a left swipe. `confirmValueChange` runs the action and
 * then vetoes the dismissal, so the row springs back into place instead of
 * leaving the list. [ChatSwipeAction.NONE] disables its side; with both sides
 * disabled the row is not wrapped in a swipe container at all.
 */
@Composable
private fun ChatRow(
    chat: Chat,
    avatarPath: String?,
    avatarShape: Shape,
    compactRows: Boolean,
    chatPreviewsVisible: Boolean = true,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    selectionActive: Boolean = false,
    selected: Boolean = false,
    onSwipePin: () -> Unit = {},
    onSwipeMute: () -> Unit = {},
    onSwipeArchive: () -> Unit = {},
    onSwipeDelete: () -> Unit = {},
    swipeEnabled: Boolean = true,
    blockArchiveUnarchiveSwipe: Boolean = false,
    swipeRightAction: ChatSwipeAction = ChatRowSwipePolicy.defaultRight,
    swipeLeftAction: ChatSwipeAction = ChatRowSwipePolicy.defaultLeft,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val startAction = ChatRowSwipePolicy.allowed(
        ChatRowSwipePolicy.actionForSlot(
            ChatSwipeSlot.START_TO_END,
            rtl,
            right = swipeRightAction,
            left = swipeLeftAction,
        ),
        chat = chat,
        blockArchiveUnarchiveSwipe = blockArchiveUnarchiveSwipe,
    )
    val endAction = ChatRowSwipePolicy.allowed(
        ChatRowSwipePolicy.actionForSlot(
            ChatSwipeSlot.END_TO_START,
            rtl,
            right = swipeRightAction,
            left = swipeLeftAction,
        ),
        chat = chat,
        blockArchiveUnarchiveSwipe = blockArchiveUnarchiveSwipe,
    )
    if (!swipeEnabled || selectionActive ||
        !ChatRowSwipePolicy.hasAnyAction(startAction, endAction)
    ) {
        ChatRowContent(
            chat = chat,
            avatarPath = avatarPath,
            avatarShape = avatarShape,
            compactRows = compactRows,
            chatPreviewsVisible = chatPreviewsVisible,
            draft = draft,
            onClick = onClick,
            onLongClick = onLongClick,
            selectionActive = selectionActive,
            selected = selected,
        )
        return
    }
    key(chat.id, chat.muted, chat.pinned, chat.archived, startAction, endAction) {
        val dismissState = rememberSwipeToDismissBoxState(
            positionalThreshold = { totalDistance -> totalDistance * SwipeActionThreshold },
            confirmValueChange = { target ->
                when (target) {
                    SwipeToDismissBoxValue.StartToEnd -> {
                        runSwipeAction(
                            startAction,
                            onSwipePin,
                            onSwipeMute,
                            onSwipeArchive,
                            onSwipeDelete,
                        )
                        false
                    }
                    SwipeToDismissBoxValue.EndToStart -> {
                        runSwipeAction(
                            endAction,
                            onSwipePin,
                            onSwipeMute,
                            onSwipeArchive,
                            onSwipeDelete,
                        )
                        false
                    }
                    SwipeToDismissBoxValue.Settled -> true
                }
            },
        )
        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = {
                when (dismissState.dismissDirection) {
                    SwipeToDismissBoxValue.StartToEnd ->
                        ChatSwipeBackground(chat, startAction, alignToStart = true)
                    SwipeToDismissBoxValue.EndToStart ->
                        ChatSwipeBackground(chat, endAction, alignToStart = false)
                    SwipeToDismissBoxValue.Settled -> Unit
                }
            },
            enableDismissFromStartToEnd = startAction != ChatSwipeAction.NONE,
            enableDismissFromEndToStart = endAction != ChatSwipeAction.NONE,
            gesturesEnabled = true,
        ) {
            ChatRowContent(
                chat = chat,
                avatarPath = avatarPath,
                avatarShape = avatarShape,
                compactRows = compactRows,
                chatPreviewsVisible = chatPreviewsVisible,
                draft = draft,
                onClick = onClick,
                onLongClick = onLongClick,
            )
        }
    }
}

private fun runSwipeAction(
    action: ChatSwipeAction,
    onPin: () -> Unit,
    onMute: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    when (action) {
        ChatSwipeAction.NONE -> Unit
        ChatSwipeAction.PIN -> onPin()
        ChatSwipeAction.MUTE -> onMute()
        ChatSwipeAction.ARCHIVE -> onArchive()
        ChatSwipeAction.DELETE -> onDelete()
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatRowContent(
    chat: Chat,
    avatarPath: String?,
    avatarShape: Shape,
    compactRows: Boolean,
    chatPreviewsVisible: Boolean,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    selectionActive: Boolean = false,
    selected: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val unread = chat.unreadCount > 0
    val draftText = draft?.takeIf { it.isNotBlank() }
    val hasPreviewText = draftText != null || chat.lastMessagePreview.isNotBlank()
    val previewText = when {
        !chatPreviewsVisible && hasPreviewText -> strings.previewHidden
        draftText != null -> strings.draftPrefix + draftText
        else -> chatRowPreview(
            preview = chat.lastMessagePreview,
            mediaKind = chat.lastMessageMediaKind,
            mediaLabel = { kind -> mediaPreviewLabel(kind, strings) },
            emptyLabel = strings.noMessagesYet,
        )
    }
    // Formatting a date allocates a formatter lookup and date objects; cache it
    // per timestamp so scrolling composes rows without that work.
    val timestampText = remember(chat.lastMessageTs) {
        formatListTimestamp(chat.lastMessageTs)
    }
    val avatarSize = if (compactRows) CompactChatAvatarSize else ChatAvatarSize
    val rowSize = if (compactRows) {
        Modifier.heightIn(min = CompactChatRowMinHeight)
    } else {
        Modifier.height(ChatRowHeight)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowSize)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionActive) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        if (avatarPath != null) {
            coil.compose.AsyncImage(
                model = File(avatarPath),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(avatarSize)
                    .clip(avatarShape),
            )
        } else {
            InitialsAvatar(
                title = chat.title,
                color = chat.avatarColor,
                size = avatarSize,
                shape = avatarShape,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (chat.kind == ChatKind.SAVED_MESSAGES) {
                        strings.savedMessages
                    } else {
                        chat.displayTitle
                    },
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
                    text = previewText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        !chatPreviewsVisible -> MaterialTheme.colorScheme.onSurfaceVariant
                        draftText != null -> MaterialTheme.colorScheme.error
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
                text = timestampText,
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
 * Coloured strip revealed under the row while it is dragged, showing the icon
 * and label of the action that a completed swipe performs. The colour follows
 * the action, not the side, so a mirrored RTL layout keeps the same meaning.
 */
@Composable
private fun ChatSwipeBackground(
    chat: Chat,
    action: ChatSwipeAction,
    alignToStart: Boolean,
) {
    val strings = LocalUiStrings.current
    when (action) {
        ChatSwipeAction.NONE -> Unit
        ChatSwipeAction.PIN -> SwipeActionBackground(
            container = MaterialTheme.colorScheme.primary,
            content = MaterialTheme.colorScheme.onPrimary,
            icon = Icons.Filled.PushPin,
            label = if (chat.pinned) strings.unpin else strings.pin,
            alignToStart = alignToStart,
        )
        ChatSwipeAction.MUTE -> SwipeActionBackground(
            container = MaterialTheme.colorScheme.secondaryContainer,
            content = MaterialTheme.colorScheme.onSecondaryContainer,
            icon = if (chat.muted) {
                Icons.AutoMirrored.Filled.VolumeUp
            } else {
                Icons.AutoMirrored.Filled.VolumeOff
            },
            label = if (chat.muted) strings.unmute else strings.mute,
            alignToStart = alignToStart,
        )
        ChatSwipeAction.ARCHIVE -> SwipeActionBackground(
            container = MaterialTheme.colorScheme.tertiaryContainer,
            content = MaterialTheme.colorScheme.onTertiaryContainer,
            icon = if (chat.archived) Icons.Filled.Unarchive else Icons.Filled.Archive,
            label = if (chat.archived) {
                strings.chatSwipeActionUnarchive
            } else {
                strings.chatSwipeActionArchive
            },
            alignToStart = alignToStart,
        )
        ChatSwipeAction.DELETE -> SwipeActionBackground(
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
            icon = Icons.Filled.Delete,
            label = strings.chatSwipeActionDelete,
            alignToStart = alignToStart,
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
