package com.ayurust.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayurust.app.account.AccountRegistry
import com.ayurust.app.account.AccountSwitch
import com.ayurust.app.ui.ChannelCreateScreen
import com.ayurust.app.ui.ContactsScreen
import com.ayurust.app.ui.DeletedMessagesScreen
import com.ayurust.app.ui.DownloadsScreen
import com.ayurust.app.ui.FoldersScreen
import com.ayurust.app.ui.GroupCreateScreen
import com.ayurust.app.ui.ChatInfoScreen
import com.ayurust.app.ui.ChatStatsScreen
import com.ayurust.app.ui.LoginScreen
import com.ayurust.app.ui.LoginAccountChoice
import com.ayurust.app.ui.LoginViewModel
import com.ayurust.app.ui.PluginsScreen
import com.ayurust.app.ui.ProfileScreen
import com.ayurust.app.ui.SearchMessagesScreen
import com.ayurust.app.ui.SettingsScreen
import com.ayurust.app.ui.OfflineTranslationScreen
import com.ayurust.app.ui.StorageSettingsScreen
import com.ayurust.app.ui.UserProfileScreen
import com.ayurust.app.ui.settings.SettingsNavigation
import com.ayurust.app.ui.settings.SettingsPage
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.feature.chats.ChatListScreen
import com.ayurust.feature.chats.ChatListViewModel
import com.ayurust.feature.chats.ChatScreen
import com.ayurust.feature.chats.ChatViewModel
import com.ayurust.feature.chats.DrawerAccount
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.animation.rememberAyuMotionEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Screen {
    data object Chats : Screen
    data class Conversation(val chatId: Long, val title: String) : Screen
    data object Settings : Screen
    data object Storage : Screen
    data object Translation : Screen
    data object Downloads : Screen
    data object Plugins : Screen
    data object Folders : Screen
    data object Search : Screen
    data object Profile : Screen
    data object Music : Screen
    data object Deleted : Screen
    data object Stories : Screen
    data class ChatInfo(val chatId: Long, val title: String) : Screen
    data class ChatStats(val chatId: Long, val title: String) : Screen
    data class UserProfile(val chatId: Long) : Screen
    data object Contacts : Screen
    data object GroupCreate : Screen
    data object ChannelCreate : Screen
}

/** Pure visibility rule; routes and the back handler stay untouched. */
internal fun shouldShowBottomNavigation(
    enabled: Boolean,
    routeSupportsBottomBar: Boolean,
): Boolean = enabled && routeSupportsBottomBar

/** A visible bottom bar is still inert while the chat drawer is opening or open. */
internal fun shouldEnableBottomTabs(
    bottomBarVisible: Boolean,
    drawerOpen: Boolean,
): Boolean = bottomBarVisible && !drawerOpen

/**
 * Sync warnings are non-fatal (a folder or pin request the account rejects), so
 * they are logged for diagnostics instead of interrupting the chat list.
 */
private suspend fun logSyncWarnings(container: AppContainer) {
    container.telegramRepository.syncWarnings().forEach { warning ->
        android.util.Log.w("AyuSync", warning)
    }
    val state = container.chatRepository.state.value
    android.util.Log.i(
        "AyuSync",
        "chats=${state.chats.size} folders=${state.folders.size} archived=${state.archived}",
    )
}

@Composable
fun AyuApp(
    container: AppContainer,
    initialChatId: Long = 0L,
    initialChatTitle: String = "",
    openNonce: Int = 0,
) {
    val startup by container.startup.state.collectAsState()
    val bridgeStatus by container.bridgeProvider.status.collectAsState()
    val telegram by container.telegramRepository.state.collectAsState()
    val loginFactory = remember(container) {
        LoginViewModel.Factory(
            container.telegramRepository,
            container.secrets,
            container.accountSlot,
        )
    }
    val loginViewModel: LoginViewModel = viewModel(factory = loginFactory)
    val loginState by loginViewModel.state.collectAsState()
    val strings = LocalUiStrings.current
    val localContext = LocalContext.current
    var accountState by remember(container) {
        mutableStateOf(container.accounts.state())
    }

    LaunchedEffect(telegram.authorized, container.accountSlot) {
        val context = container.appContext
        if (telegram.authorized) {
            // Mark the slot immediately so the drawer never shows a signed-in
            // account as empty while the network round-trip below runs.
            container.accounts.recordAuthorized(
                slot = container.accountSlot,
                name = telegram.me,
                phone = telegram.phone,
            )
            accountState = container.accounts.state()
            runCatching { UpdateService.start(context) }
            // Cache-first: show SQLite rows immediately, then page the server
            // in the background so a 1000-dialog account never blocks the UI.
            container.chatRepository.refresh()
            container.chatRepository.startSync()
            logSyncWarnings(container)
            // Enrich with the numeric id and username when Telegram answers;
            // the auth state alone is enough for the authorized flag.
            val profile = runCatching {
                container.telegramRepository.selfProfile().getOrNull()
            }.getOrNull()
            if (profile != null) {
                container.accounts.recordAuthorized(
                    slot = container.accountSlot,
                    userId = profile.id,
                    name = profile.name,
                    username = profile.username,
                    phone = profile.phone,
                )
                accountState = container.accounts.state()
            }
        } else {
            container.accounts.setAuthorized(container.accountSlot, false)
            accountState = container.accounts.state()
            runCatching { UpdateService.stop(context) }
        }
    }

    LaunchedEffect(bridgeStatus) {
        val status = bridgeStatus
        when (status) {
            is com.ayurust.data.model.BridgeStatus.Ready -> loginViewModel.onBridgeReady()
            is com.ayurust.data.model.BridgeStatus.Unavailable ->
                loginViewModel.onBridgeUnavailable(status.reason)
            else -> Unit
        }
    }

    // One housekeeping pass per launch: honour the media quota even if this run
    // only reads cached files and drop temp files left by a killed process.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { CacheMaintenance.run(container.appContext) }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(telegram.authorized, lifecycleOwner) {
        if (!telegram.authorized) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            container.telegramRepository.setOnline(true)
            var ticks = 0
            var lastReconcileAtMs = 0L
            // Targeted callbacks are the primary list update path. Timestamping
            // them lets the periodic reconcile skip a pass that would only
            // repeat what the list already received.
            var lastEventAtMs = 0L
            val eventJob = launch {
                kotlinx.coroutines.flow.merge(
                    container.telegramRepository.readUpdates,
                    container.telegramRepository.messageUpdates,
                ).collect { lastEventAtMs = android.os.SystemClock.elapsedRealtime() }
            }
            try {
                while (true) {
                    container.telegramRepository.pollUpdates()
                    ticks += 1
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (SyncReconcilePolicy.shouldReconcile(
                            nowMs = now,
                            lastEventAtMs = lastEventAtMs,
                            lastReconcileAtMs = lastReconcileAtMs,
                            ticksSinceReconcile = ticks,
                        )
                    ) {
                        // Full reconciliation is a safety net for new dialogs and
                        // missed events; after a completed sync it checks only
                        // the newest page instead of refetching every dialog.
                        ticks = 0
                        lastReconcileAtMs = now
                        container.chatRepository.reconcile()
                        logSyncWarnings(container)
                    }
                    kotlinx.coroutines.delay(SyncReconcilePolicy.POLL_INTERVAL_MS)
                }
            } finally {
                eventJob.cancel()
                container.telegramRepository.setOnline(false)
            }
        }
    }

    if (!telegram.authorized) {
        LoginScreen(
            state = loginState,
            onSaveCredentials = loginViewModel::saveCredentials,
            onSendCode = loginViewModel::sendCode,
            onSubmitCode = loginViewModel::submitCode,
            onSubmitPassword = loginViewModel::submitPassword,
            onResendCode = loginViewModel::resendCode,
            onRetry = loginViewModel::retry,
            onResetCredentials = loginViewModel::resetCredentials,
            onStartQr = loginViewModel::startQrLogin,
            onStopQr = loginViewModel::stopQrLogin,
            accountLabel = if (container.accountSlot > 0) {
                strings.accountSlotLabel.format(container.accountSlot + 1)
            } else {
                null
            },
            accountChoices = accountState.slots
                .filter { slot -> slot.id != container.accountSlot }
                .map { slot ->
                    val slotName = slot.name?.trim()?.takeIf { it.isNotEmpty() }
                        ?: strings.accountSlotLabel.format(slot.id + 1)
                    LoginAccountChoice(
                        slot = slot.id,
                        label = if (slot.authorized) {
                            slotName
                        } else {
                            "$slotName · ${strings.notSignedIn}"
                        },
                    )
                },
            onSwitchAccount = { slot ->
                if (container.accounts.switchTo(slot)) {
                    AccountSwitch.restart(localContext)
                }
            },
        )
        return
    }

    var chatId by rememberSaveable { mutableLongStateOf(0L) }
    var chatTitle by rememberSaveable { mutableStateOf("") }
    var jumpMessageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showStorage by rememberSaveable { mutableStateOf(false) }
    var showTranslation by rememberSaveable { mutableStateOf(false) }
    var showDownloads by rememberSaveable { mutableStateOf(false) }
    var showFolders by rememberSaveable { mutableStateOf(false) }
    var settingsPageName by rememberSaveable { mutableStateOf(SettingsPage.CATALOG.name) }
    var chatDrawerOpen by remember { mutableStateOf(false) }
    var showPlugins by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showProfile by rememberSaveable { mutableStateOf(false) }
    var showMusic by rememberSaveable { mutableStateOf(false) }
    var selfProfileRefresh by remember { mutableIntStateOf(0) }
    // Avatar cache invalidations: one counter forces a recompose, the id points
    // at the chat whose cached file must be re-downloaded.
    var avatarRefresh by remember { mutableIntStateOf(0) }
    var avatarRefreshChatId by remember { mutableStateOf<Long?>(null) }
    var showDeleted by rememberSaveable { mutableStateOf(false) }
    var searchSeed by rememberSaveable { mutableStateOf("") }
    var storiesPeerId by rememberSaveable { mutableLongStateOf(0L) }
    var infoChatId by rememberSaveable { mutableLongStateOf(0L) }
    var infoChatTitle by rememberSaveable { mutableStateOf("") }
    var statsChatId by rememberSaveable { mutableLongStateOf(0L) }
    var statsChatTitle by rememberSaveable { mutableStateOf("") }
    var profileChatId by rememberSaveable { mutableLongStateOf(0L) }
    var showContacts by rememberSaveable { mutableStateOf(false) }
    var showGroupCreate by rememberSaveable { mutableStateOf(false) }
    var showChannelCreate by rememberSaveable { mutableStateOf(false) }

    // Shared between the chat-list strip and the full-screen viewer so both see
    // the same downloaded media and read state.
    val storiesViewModel: com.ayurust.feature.chats.stories.StoriesViewModel = viewModel(
        factory = remember(container) {
            com.ayurust.feature.chats.stories.StoriesViewModel.Factory(
                container.telegramRepository,
                container.appContext.contentResolver,
                container.appContext.cacheDir,
            )
        },
    )
    val storiesState by storiesViewModel.state.collectAsState()
    val chatListViewModel: ChatListViewModel = viewModel(
        factory = remember(container) {
            ChatListViewModel.Factory(
                container.chatRepository,
                container.telegramRepository,
                container.appContext.cacheDir,
                archiveOnMute = { container.appearance.archiveOnMute },
                unarchiveOnUnmute = { container.appearance.unarchiveOnUnmute },
                keepArchivedOnOpen = { container.appearance.keepArchivedOnOpen },
            )
        },
    )
    val avatarsState = chatListViewModel.avatars.collectAsState()
    // Saved Messages carries the signed-in account's own peer, so its cached
    // avatar is the user's profile photo. Only the id is kept in state: reading
    // the whole chat list at the app root recomposed every route on each new
    // message, while the id changes rarely.
    @Suppress("ProduceStateDoesNotAssignValue")
    val selfChatId by produceState(0L, container.chatRepository) {
        container.chatRepository.state
            .map { chats ->
                chats.chats
                    .firstOrNull { it.kind == com.ayurust.data.model.ChatKind.SAVED_MESSAGES }
                    ?.id ?: 0L
            }
            .distinctUntilChanged()
            .collect { value = it }
    }
    // The producer assigns `value`; the checker misfires under K2 UAST
    // resolution (same false positive as the font loader below).
    @Suppress("ProduceStateDoesNotAssignValue")
    val selfAvatar by produceState<String?>(null, selfChatId, chatListViewModel) {
        val id = selfChatId
        if (id == 0L) {
            value = null
            return@produceState
        }
        chatListViewModel.avatars
            .map { it[id] }
            .distinctUntilChanged()
            .collect { value = it }
    }
    LaunchedEffect(selfChatId) {
        if (selfChatId != 0L && selfAvatar == null) {
            chatListViewModel.requestAvatar(selfChatId)
        }
    }
    LaunchedEffect(avatarRefreshChatId, avatarRefresh) {
        val target = avatarRefreshChatId ?: return@LaunchedEffect
        // Re-download straight into the cache file instead of only asking
        // AvatarStore: its per-chat cooldown could still block a chat whose
        // earlier download failed, and the user just changed the photo.
        val directory = java.io.File(container.appContext.cacheDir, "avatars")
        directory.mkdirs()
        val cached = java.io.File(directory, "$target.jpg")
        if (cached.exists()) cached.delete()
        val downloaded = container.telegramRepository
            .downloadAvatar(target, cached.absolutePath)
            .getOrDefault(false)
        if (downloaded && cached.isFile && cached.length() > 0L) {
            // Publish the path through the shared store so every screen sees it.
            chatListViewModel.requestAvatar(target)
        }
    }
    val startedChat by chatListViewModel.startedChat.collectAsState()
    val groupCreation by chatListViewModel.groupCreation.collectAsState()
    val channelCreation by chatListViewModel.channelCreation.collectAsState()
    val joinError by chatListViewModel.joinError.collectAsState()
    val chatListNotice by chatListViewModel.notice.collectAsState()
    val chatListBulkInProgress by chatListViewModel.bulkInProgress.collectAsState()

    LaunchedEffect(chatId) {
        if (chatId == 0L) chatListViewModel.refreshDrafts()
    }

    LaunchedEffect(startedChat?.id) {
        startedChat?.let { chat ->
            chatTitle = chat.uiTitle(strings.savedMessages)
            chatId = chat.id
            showGroupCreate = false
            showChannelCreate = false
            chatListViewModel.consumeStartedChat()
        }
    }

    // The viewer clears its own state when the last story is passed; leave the
    // route as well so the chat list becomes visible again.
    LaunchedEffect(storiesPeerId, storiesState.activePeerId) {
        if (storiesPeerId != 0L && storiesState.activePeerId == null) {
            storiesPeerId = 0L
        }
    }

    val screen: Screen = when {
        showGroupCreate -> Screen.GroupCreate
        showChannelCreate -> Screen.ChannelCreate
        showContacts -> Screen.Contacts
        profileChatId != 0L -> Screen.UserProfile(profileChatId)
        infoChatId != 0L -> Screen.ChatInfo(infoChatId, infoChatTitle)
        statsChatId != 0L -> Screen.ChatStats(statsChatId, statsChatTitle)
        storiesPeerId != 0L -> Screen.Stories
        showSearch -> Screen.Search
        showPlugins -> Screen.Plugins
        showDeleted -> Screen.Deleted
        showStorage -> Screen.Storage
        showTranslation -> Screen.Translation
        showDownloads -> Screen.Downloads
        showFolders -> Screen.Folders
        showMusic -> Screen.Music
        showSettings -> Screen.Settings
        showProfile -> Screen.Profile
        chatId != 0L -> Screen.Conversation(chatId, chatTitle)
        else -> Screen.Chats
    }

    BackHandler(enabled = screen != Screen.Chats) {
        when (screen) {
            is Screen.Conversation -> {
                chatId = 0L
                // The jump target is part of the ViewModel key; keeping it would
                // re-open the same chat at the old message.
                jumpMessageId = null
            }
            Screen.Settings -> {
                val settingsPage = runCatching { SettingsPage.valueOf(settingsPageName) }
                    .getOrDefault(SettingsPage.CATALOG)
                when (val target = SettingsNavigation.back(settingsPage)) {
                    null -> showSettings = false
                    else -> settingsPageName = target.name
                }
            }
            Screen.Storage -> showStorage = false
            Screen.Translation -> showTranslation = false
            Screen.Downloads -> showDownloads = false
            Screen.Plugins -> showPlugins = false
            Screen.Folders -> showFolders = false
            Screen.Music -> showMusic = false
            Screen.Search -> showSearch = false
            Screen.Profile -> showProfile = false
            Screen.Deleted -> showDeleted = false
            Screen.Stories -> {
                storiesViewModel.close()
                storiesPeerId = 0L
            }
            is Screen.ChatInfo -> infoChatId = 0L
            is Screen.ChatStats -> statsChatId = 0L
            is Screen.UserProfile -> profileChatId = 0L
            Screen.Contacts -> showContacts = false
            Screen.GroupCreate -> {
                showGroupCreate = false
                chatListViewModel.clearGroupCreationError()
            }
            Screen.ChannelCreate -> {
                showChannelCreate = false
                chatListViewModel.clearChannelCreationError()
            }
            Screen.Chats -> Unit
        }
    }

    LaunchedEffect(openNonce) {
        if (initialChatId != 0L) {
            showSettings = false
            showStorage = false
            showPlugins = false
            showFolders = false
            showSearch = false
            storiesViewModel.close()
            storiesPeerId = 0L
            showProfile = false
            profileChatId = 0L
            showGroupCreate = false
            showChannelCreate = false
            chatTitle = container.chatRepository.state.value.chats
                .firstOrNull { it.id == initialChatId }?.title
                ?: "Chat"
            chatId = initialChatId
            jumpMessageId = null
        }
    }

    val drawerAccounts = accountState.slots.map { slot ->
        val title = slot.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.accountSlotLabel.format(slot.id + 1)
        val username = slot.username?.trim()?.removePrefix("@")
            ?.takeIf { it.isNotEmpty() }
        val phone = slot.phone?.trim()?.takeIf { it.isNotEmpty() }
        DrawerAccount(
            slot = slot.id,
            title = title,
            subtitle = when {
                username != null -> "@$username"
                phone != null -> phone
                !slot.authorized -> strings.notSignedIn
                else -> null
            },
            active = slot.id == container.accountSlot,
        )
    }
    val onAddAccount: (() -> Unit)? =
        if (accountState.slots.size < AccountRegistry.MAX_SLOTS) {
            {
                if (container.accounts.addAccount() != null) {
                    AccountSwitch.restart(localContext)
                }
            }
        } else {
            null
        }

    val logoutScope = rememberCoroutineScope()
    val showBottomBar = shouldShowBottomNavigation(
        enabled = container.appearance.bottomNavigation,
        routeSupportsBottomBar = screen is Screen.Chats ||
            screen is Screen.Settings ||
            screen is Screen.Profile,
    )
    val bottomTabsEnabled = shouldEnableBottomTabs(showBottomBar, chatDrawerOpen)

    val motionEnabled = com.ayurust.feature.chats.ayuMotionEnabled(
        systemAnimationEnabled = rememberAyuMotionEnabled(),
        reduceAyuMotion = container.appearance.reduceAyuMotion,
        quickTransitions = container.appearance.quickTransitions,
    )
    val screenContent: @Composable (Screen) -> Unit = { current ->
        when (current) {
            Screen.Chats -> {
                val state by chatListViewModel.state.collectAsState()
                val searchResults by chatListViewModel.searchResults.collectAsState()
                LaunchedEffect(container.appearance.showStories) {
                    if (container.appearance.showStories) storiesViewModel.refreshIfStale()
                }
                ChatListScreen(
                    state = state,
                    bridgeStatus = bridgeStatus,
                    startupPhase = startup.phase,
                    onChatClick = { chat ->
                        chatListViewModel.onChatOpened(chat)
                        chatTitle = chat.uiTitle(strings.savedMessages)
                        chatId = chat.id
                    },
                    onOpenSettings = {
                        settingsPageName = SettingsNavigation.fromDrawer(ghost = false).name
                        showSettings = true
                    },
                    onOpenProfile = { showProfile = true },
                    onDrawerOpenChange = { chatDrawerOpen = it },
                    onOpenGhost = {
                        settingsPageName = SettingsNavigation.fromDrawer(ghost = true).name
                        showSettings = true
                    },
                    onSearchMessages = { query ->
                        searchSeed = query
                        showSearch = true
                    },
                    onToggleArchived = { chatListViewModel.showArchived(!state.archived) },
                    onMarkAllRead = chatListViewModel::markAllRead,
                    onLoadMore = chatListViewModel::loadMore,
                    searchResults = searchResults,
                    onSearchQueryChange = chatListViewModel::searchChats,
                    folders = if (state.archived) emptyList() else state.folders,
                    selectedFolderId = state.folderId,
                    onSelectFolder = chatListViewModel::selectFolder,
                    scrollPosition = chatListViewModel.scrollMemory::get,
                    onScrollPositionChange = chatListViewModel.scrollMemory::put,
                    folderCountersVisible = container.appearance.showFolderCounters,
                    folderIconsVisible = container.appearance.showFolderIcons,
                    folderTabMode = container.appearance.folderTabMode,
                    folderCounterMode = container.appearance.folderCounterMode,
                    hideAllChatsTab = container.appearance.hideAllChatsTab,
                    hideArchiveFromChatList = container.appearance.hideArchiveFromChatList,
                    blockArchiveUnarchiveSwipe =
                        container.appearance.blockArchiveUnarchiveSwipe,
                    hideNewMessageFab = container.appearance.hideNewMessageFab,
                    underlineActiveFolder = container.appearance.underlineActiveFolder,
                    centerTitle = container.appearance.centerChatTitle,
                    ghostShortcutVisible = container.appearance.showGhostShortcut,
                    archiveShortcutVisible = container.appearance.showArchiveShortcut,
                    roundedChatAvatars = container.appearance.roundedChatAvatars,
                    searchInTopBar = container.appearance.searchInTopBar,
                    compactChatRows = container.appearance.compactChatRows,
                    chatPreviewsVisible = container.appearance.showChatPreviews,
                    avatarState = avatarsState,
                    onNeedAvatar = chatListViewModel::requestAvatar,
                    stories = storiesState.peers,
                    storiesVisible = container.appearance.showStories,
                    storiesLoading = storiesState.loading && storiesState.peers.isEmpty(),
                    storiesAdding = storiesState.addingStory,
                    storiesError = storiesState.addError,
                    onOpenStories = { peerId ->
                        storiesViewModel.open(peerId)
                        storiesPeerId = peerId
                    },
                    onAddStory = storiesViewModel::addStory,
                    onDismissStoriesError = storiesViewModel::clearAddError,
                    onToggleMute = chatListViewModel::toggleMute,
                    onMuteFor = chatListViewModel::muteFor,
                    onTogglePin = chatListViewModel::togglePin,
                    onMarkRead = chatListViewModel::markRead,
                    onMarkUnread = chatListViewModel::markUnread,
                    notice = chatListNotice,
                    onNoticeShown = chatListViewModel::clearNotice,
                    bulkInProgress = chatListBulkInProgress,
                    onDeleteChats = chatListViewModel::deleteChats,
                    onArchiveChats = chatListViewModel::archiveChats,
                    onDeleteChat = chatListViewModel::deleteChat,
                    swipeActionsEnabled = container.appearance.chatSwipeActions,
                    chatSwipeRightAction = container.appearance.chatSwipeRightAction,
                    chatSwipeLeftAction = container.appearance.chatSwipeLeftAction,
                    onToggleArchive = chatListViewModel::toggleArchive,
                    onStartChat = chatListViewModel::startChat,
                    onOpenGroupCreate = { showGroupCreate = true },
                    onOpenChannelCreate = { showChannelCreate = true },
                    onOpenContacts = { showContacts = true },
                    onOpenPlugins = { showPlugins = true },
                    profileName = telegram.me,
                    profileAvatarPath = selfAvatar,
                    drawerAccounts = drawerAccounts,
                    onAddAccount = onAddAccount,
                    onSwitchAccount = { slot ->
                        if (container.accounts.switchTo(slot)) {
                            AccountSwitch.restart(localContext)
                        }
                    },
                    onDeleteAccount = { slot ->
                        if (container.accounts.removeAccount(slot)) {
                            container.secrets.clearSessionKey(slot)
                            accountState = container.accounts.state()
                        }
                    },
                    newChatError = joinError,
                    onClearNewChatError = chatListViewModel::clearJoinError,
                )
            }

            Screen.Stories -> com.ayurust.feature.chats.stories.StoryViewerScreen(
                state = storiesState,
                avatars = avatarsState.value,
                onClose = {
                    storiesViewModel.close()
                    storiesPeerId = 0L
                },
                onNext = storiesViewModel::next,
                onPrevious = storiesViewModel::previous,
                onRetry = storiesViewModel::retryCurrentStory,
                onReact = storiesViewModel::reactToStory,
                onReplyDraftChange = storiesViewModel::updateReplyDraft,
                onSendReply = storiesViewModel::sendReply,
                onOpenViewers = storiesViewModel::openViewers,
                onCloseViewers = storiesViewModel::closeViewers,
            )

            Screen.Contacts -> ContactsScreen(
                container = container,
                onBack = { showContacts = false },
                onOpenChat = { chat ->
                    chatTitle = chat.uiTitle(strings.savedMessages)
                    chatId = chat.id
                    showContacts = false
                },
            )

            Screen.GroupCreate -> GroupCreateScreen(
                container = container,
                creating = groupCreation.creating,
                createError = groupCreation.error,
                onBack = {
                    showGroupCreate = false
                    chatListViewModel.clearGroupCreationError()
                },
                onCreate = chatListViewModel::createGroup,
                onDismissError = chatListViewModel::clearGroupCreationError,
            )

            Screen.ChannelCreate -> ChannelCreateScreen(
                creating = channelCreation.creating,
                createError = channelCreation.error,
                onBack = {
                    showChannelCreate = false
                    chatListViewModel.clearChannelCreationError()
                },
                onCreate = chatListViewModel::createChannel,
                onDismissError = chatListViewModel::clearChannelCreationError,
            )

            is Screen.ChatInfo -> ChatInfoScreen(
                container = container,
                chatId = current.chatId,
                onBack = { infoChatId = 0L },
                onOpenChat = { infoChatId = 0L },
                onOpenSearch = { infoChatId = 0L },
                onChatUpdated = { title ->
                    // Keep the conversation's top bar in sync so going back
                    // after a rename does not show the old title.
                    infoChatTitle = title
                    if (chatId == current.chatId) chatTitle = title
                },
                onOpenUser = { userId -> profileChatId = userId },
                onOpenStats = { id, title ->
                    infoChatId = 0L
                    statsChatId = id
                    statsChatTitle = title
                },
                onOpenMessage = { messageId ->
                    infoChatId = 0L
                    chatTitle = current.title
                    chatId = current.chatId
                    jumpMessageId = messageId
                },
                avatarPath = avatarsState.value[current.chatId],
                avatarVersion = avatarRefresh,
                onAvatarUpdated = {
                    avatarRefreshChatId = current.chatId
                    avatarRefresh += 1
                },
                onNeedAvatar = chatListViewModel::requestAvatar,
            )

            is Screen.ChatStats -> ChatStatsScreen(
                chatTitle = current.title,
                onBack = { statsChatId = 0L },
                onOpenMessage = { messageId ->
                    statsChatId = 0L
                    val target = container.chatRepository.state.value.chats
                        .firstOrNull { it.id == current.chatId }
                    chatTitle = target?.uiTitle(strings.savedMessages) ?: current.title
                    chatId = current.chatId
                    jumpMessageId = messageId
                },
                loadStats = {
                    container.telegramRepository.chatStats(current.chatId)
                },
            )

            is Screen.UserProfile -> UserProfileScreen(
                container = container,
                chatId = current.chatId,
                onBack = { profileChatId = 0L },
                onSendMessage = {
                    // "Message" always lands in the conversation, even when the
                    // profile was opened from chat info where the conversation
                    // was not the previous route.
                    val target = container.chatRepository.state.value.chats
                        .firstOrNull { it.id == current.chatId }
                    profileChatId = 0L
                    infoChatId = 0L
                    jumpMessageId = null
                    if (target != null) chatTitle = target.uiTitle(strings.savedMessages)
                    chatId = current.chatId
                },
                onOpenChat = { id, title ->
                    // Chat info ranks above the conversation route, so leaving
                    // it open would swallow the navigation from the profile.
                    profileChatId = 0L
                    infoChatId = 0L
                    chatTitle = title
                    jumpMessageId = null
                    chatId = id
                },
                onOpenMessage = { id, messageId, title ->
                    profileChatId = 0L
                    infoChatId = 0L
                    chatTitle = title
                    jumpMessageId = messageId
                    chatId = id
                },
            )

            is Screen.Conversation -> ConversationRoute(
                container = container,
                route = current,
                active = current == screen,
                initialMessageId = jumpMessageId,
                onBack = {
                    chatId = 0L
                    jumpMessageId = null
                },
                onOpenInfo = {
                    // Only accounts have a rich profile; groups, channels and
                    // saved messages keep the generic chat-info screen. A
                    // positive dialog id is a user even when the chat list has
                    // not paged this row in yet (deep link, fresh @username).
                    val kind = container.chatRepository.state.value.chats
                        .firstOrNull { it.id == current.chatId }
                        ?.kind
                    val isPrivate = kind == com.ayurust.data.model.ChatKind.PRIVATE ||
                        (kind == null && current.chatId > 0L)
                    if (isPrivate) {
                        profileChatId = current.chatId
                    } else {
                        infoChatTitle = current.title
                        infoChatId = current.chatId
                    }
                },
            )

            Screen.Settings -> SettingsScreen(
                container = container,
                onBack = { showSettings = false },
                onOpenPlugins = { showPlugins = true },
                onOpenDeleted = { showDeleted = true },
                onOpenStorage = { showStorage = true },
                onOpenTranslation = { showTranslation = true },
                onOpenDownloads = { showDownloads = true },
                onOpenFolders = { showFolders = true },
                page = runCatching { SettingsPage.valueOf(settingsPageName) }
                    .getOrDefault(SettingsPage.CATALOG),
                onPageChange = { settingsPageName = it.name },
            )

            Screen.Storage -> StorageSettingsScreen(
                container = container,
                onBack = { showStorage = false },
            )

            Screen.Translation -> OfflineTranslationScreen(
                container = container,
                onBack = { showTranslation = false },
            )

            Screen.Downloads -> DownloadsScreen(
                onBack = { showDownloads = false },
                onOpenChat = { id, messageId ->
                    showDownloads = false
                    chatTitle = container.chatRepository.state.value.chats
                        .firstOrNull { it.id == id }?.title ?: "Chat"
                    chatId = id
                    jumpMessageId = messageId
                },
            )

            Screen.Deleted -> DeletedMessagesScreen(
                container = container,
                onBack = { showDeleted = false },
                onOpenChat = { id, title ->
                    showDeleted = false
                    chatTitle = title.ifBlank { "Chat" }
                    chatId = id
                },
            )

            Screen.Plugins -> PluginsScreen(
                container = container,
                onBack = { showPlugins = false },
            )

            Screen.Folders -> FoldersScreen(
                container = container,
                onBack = { showFolders = false },
            )

            Screen.Search -> SearchMessagesScreen(
                container = container,
                initialQuery = searchSeed,
                onBack = { showSearch = false },
                onOpenChat = { id, title ->
                    showSearch = false
                    chatTitle = title
                    chatId = id
                },
            )

            Screen.Music -> com.ayurust.app.music.MusicScreen(
                container = container,
                onBack = { showMusic = false },
            )

            Screen.Profile -> {
                // The producer assigns `value` below; the checker misfires under
                // K2 UAST resolution (b/349411310), so silence it for this state.
                @Suppress("ProduceStateDoesNotAssignValue")
                val profile by androidx.compose.runtime.produceState<com.ayurust.data.model.SelfProfile?>(
                    initialValue = null,
                    telegram.authorized,
                    selfProfileRefresh,
                ) {
                    value = container.telegramRepository.selfProfile().getOrNull()
                }
                ProfileScreen(
                    container = container,
                    me = telegram.me,
                    storiesViewModel = storiesViewModel,
                    profile = profile,
                    avatarPath = selfAvatar,
                    avatarVersion = avatarRefresh,
                    onBack = if (!container.appearance.bottomNavigation) {
                        { showProfile = false }
                    } else {
                        null
                    },
                    onOpenSettings = {
                        settingsPageName = SettingsNavigation.fromDrawer(ghost = false).name
                        showSettings = true
                    },
                    onOpenPlugins = { showPlugins = true },
                    onStoryPublished = { selfProfileRefresh++ },
                    onAvatarUpdated = {
                        avatarRefreshChatId = selfChatId
                        avatarRefresh += 1
                    },
                    onOpenMusic = { showMusic = true },
                    onLogout = {
                        logoutScope.launch {
                            container.telegramRepository.logout()
                            // Logout revokes the auth key but Telegram keeps the
                            // session file; only slot deletion removes it.
                            container.accounts.setAuthorized(container.accountSlot, false)
                            accountState = container.accounts.state()
                            showProfile = false
                            showSettings = false
                            showPlugins = false
                            chatId = 0L
                            container.chatRepository.refresh()
                        }
                    },
                )
            }
        }
    }
    CompositionLocalProvider(LocalAyuMotionEnabled provides motionEnabled) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            AnimatedContent(
                targetState = screen,
                modifier = Modifier.weight(1f).fillMaxSize().clipToBounds(),
                contentKey = { route -> (route as? Screen.Conversation)?.chatId ?: route },
                transitionSpec = {
                    val timing = AyuMotion.Navigation
                    val transform = when {
                        !motionEnabled -> EnterTransition.None togetherWith ExitTransition.None
                        targetState is Screen.Conversation ->
                            (slideInHorizontally(AyuMotion.tween(timing)) { it } +
                                fadeIn(AyuMotion.tween(timing))) togetherWith
                                (slideOutHorizontally(AyuMotion.tween(timing)) { -it / 5 } +
                                    fadeOut(AyuMotion.tween(timing)))
                        initialState is Screen.Conversation ->
                            (slideInHorizontally(AyuMotion.tween(timing)) { -it / 5 } +
                                fadeIn(AyuMotion.tween(timing))) togetherWith
                                (slideOutHorizontally(AyuMotion.tween(timing)) { it } +
                                    fadeOut(AyuMotion.tween(timing)))
                        else -> fadeIn(AyuMotion.tween(AyuMotion.Quick, delayMillis = 80)) togetherWith
                            fadeOut(AyuMotion.tween(AyuMotion.Quick))
                    }
                    // Keep the conversation above the list in both directions.
                    transform.targetContentZIndex = if (targetState is Screen.Conversation) 1f else 0f
                    transform.using(null)
                },
                label = "Ayu navigation",
            ) { route ->
                Box(
                    Modifier.fillMaxSize().then(
                        if (route == screen) Modifier else Modifier.inactiveRoute(),
                    ),
                ) {
                    screenContent(route)
                }
            }
            AnimatedVisibility(
                visible = showBottomBar,
                enter = if (motionEnabled) {
                    slideInVertically(AyuMotion.tween(AyuMotion.Layout)) { it / 2 } +
                        expandVertically(AyuMotion.tween(AyuMotion.Layout), expandFrom = Alignment.Bottom) +
                        fadeIn(AyuMotion.tween(AyuMotion.Layout))
                } else {
                    EnterTransition.None
                },
                exit = if (motionEnabled) {
                    slideOutVertically(AyuMotion.tween(AyuMotion.Layout)) { it / 2 } +
                        shrinkVertically(AyuMotion.tween(AyuMotion.Layout), shrinkTowards = Alignment.Bottom) +
                        fadeOut(AyuMotion.tween(AyuMotion.Layout))
                } else {
                    ExitTransition.None
                },
                label = "Bottom navigation",
            ) {
                com.ayurust.ui.components.AyuFloatingBottomBar(
                    items = listOf(
                        com.ayurust.ui.components.AyuBottomBarItem(
                            glyph = com.ayurust.ui.components.PixelGlyph.CHATS,
                            label = strings.chats,
                            selected = screen is Screen.Chats,
                            enabled = bottomTabsEnabled,
                            onClick = {
                                showSettings = false
                                showProfile = false
                                showSearch = false
                                showPlugins = false
                                chatId = 0L
                            },
                        ),
                        com.ayurust.ui.components.AyuBottomBarItem(
                            glyph = com.ayurust.ui.components.PixelGlyph.SETTINGS,
                            label = strings.settings,
                            selected = screen is Screen.Settings,
                            enabled = bottomTabsEnabled,
                            onClick = {
                                SettingsNavigation.fromTab(screen is Screen.Settings)?.let { page ->
                                    settingsPageName = page.name
                                }
                                showProfile = false
                                chatId = 0L
                                showSettings = true
                            },
                        ),
                        com.ayurust.ui.components.AyuBottomBarItem(
                            glyph = com.ayurust.ui.components.PixelGlyph.PROFILE,
                            label = strings.profile,
                            selected = screen is Screen.Profile,
                            enabled = bottomTabsEnabled,
                            onClick = {
                                showSettings = false
                                chatId = 0L
                                showProfile = true
                            },
                        ),
                    ),
                )
            }
        }
    }
}

/** The outgoing route may still be visible, but it must not accept taps. */
private fun Modifier.inactiveRoute(): Modifier = clearAndSetSemantics { }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

@Composable
private fun ConversationRoute(
    container: AppContainer,
    route: Screen.Conversation,
    active: Boolean,
    initialMessageId: Long? = null,
    onBack: () -> Unit,
    onOpenInfo: () -> Unit,
) {
    // Keep the ViewModel through the exit transition, but not in the Activity's store.
    val storeOwner = remember(route.chatId) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(storeOwner) {
        onDispose { storeOwner.viewModelStore.clear() }
    }
    // One ML Kit client per open chat; its identifier model is cheap to create
    // but holds native resources, so it is closed with the conversation route.
    val offlineTranslator = remember(container) {
        com.ayurust.feature.chats.translate.MlKitOfflineTranslator(container.appContext)
    }
    DisposableEffect(offlineTranslator) {
        onDispose { offlineTranslator.close() }
    }
    val factory = remember(container, route.chatId, initialMessageId) {
        ChatViewModel.Factory(
            container.messageRepository,
            container.telegramRepository,
            route.chatId,
            java.io.File(container.appContext.cacheDir, "media"),
            container.appContext,
            initialMessageId,
            ghost = container.ghostRepository,
            applySendHooks = { text ->
                container.pluginRepository.applySendHooks(0L, text)
            },
            autoDownloadSettings = { container.autoDownloadSettings.read() },
            currentNetwork = { container.autoDownloadSettings.currentNetwork() },
            offlineTranslator = offlineTranslator,
            translationConfig = { container.translationSettings.read() },
        )
    }
    val viewModel: ChatViewModel = viewModel(
        key = "chat-${route.chatId}-${initialMessageId ?: 0}",
        factory = factory,
        viewModelStoreOwner = storeOwner,
    )
    val state by viewModel.state.collectAsState()
    val chatState by container.chatRepository.state.collectAsState()
    var showRecorder by rememberSaveable(route.chatId) { mutableStateOf(false) }
    if (showRecorder) {
        com.ayurust.feature.recorder.VideoNoteRecorderScreen(
            title = route.title,
            onCancel = { showRecorder = false },
            onRecorded = { path, width, height, durationSecs ->
                showRecorder = false
                viewModel.sendVideoNote(path, width, height, durationSecs)
            },
        )
    } else {
        ChatScreen(
            title = route.title,
            state = state,
            onBack = onBack,
            onLoadOlder = viewModel::loadOlder,
            onRetry = viewModel::retry,
            onSend = { viewModel.send(it, container.appearance.markdownCompose) },
            onDraftChange = viewModel::updateDraft,
            onReply = viewModel::startReply,
            onDelete = viewModel::delete,
            onDownload = viewModel::download,
            onDownloadHandled = viewModel::clearDownload,
            onCancelDownload = viewModel::cancelDownload,
            onCancelReply = viewModel::cancelReply,
            onRefresh = viewModel::refreshLocal,
            onRecordVideoNote = { showRecorder = true },
            onSendPhoto = { uri ->
                viewModel.sendPhoto(uri, container.appContext.contentResolver)
            },
            onSendAlbum = { uris, caption ->
                viewModel.sendAlbum(uris, container.appContext.contentResolver, caption)
            },
            onVideoPicked = { uri ->
                viewModel.sendFile(uri, container.appContext.contentResolver, isVideo = true)
            },
            onFilePicked = { uri ->
                viewModel.sendFile(uri, container.appContext.contentResolver, isVideo = false)
            },
            onStartVoice = viewModel::startVoiceRecording,
            onCancelVoice = viewModel::cancelVoiceRecording,
            onSendVoice = viewModel::sendVoiceRecording,
            forwardTargets = chatState.chats,
            onEdit = viewModel::startEdit,
            onSaveEdit = viewModel::saveEdit,
            onCancelEdit = viewModel::cancelEdit,
            onForward = viewModel::forward,
            onForwardAnonymous = viewModel::forwardAnonymously,
            onReaction = viewModel::react,
            showMessageReactions = container.appearance.showMessageReactions,
            quickReactions = container.appearance.quickReactions,
            onQuickReactionsChange = container.appearance::updateQuickReactions,
            lessRoundedTextBubbles = container.appearance.lessRoundedTextBubbles,
            reducedStickers = container.appearance.reducedStickers,
            hideKeyboardOnScroll = container.appearance.hideKeyboardOnScroll,
            markdownCompose = container.appearance.markdownCompose,
            onEmojiUsed = viewModel::rememberEmoji,
            doubleTapAction = container.appearance.doubleTapAction,
            swipeRightAction = container.appearance.swipeRightAction,
            swipeLeftAction = container.appearance.swipeLeftAction,
            onShowReactions = viewModel::showReactions,
            onCloseReactions = viewModel::closeReactions,
            onJumpToDate = viewModel::jumpToDate,
            onToggleVoice = viewModel::toggleVoice,
            onCloseVideo = viewModel::closeVideoPlayback,
            onRepeat = viewModel::repeatMessage,
            onSaveToGallery = viewModel::saveToGallery,
            onDeleteLocally = viewModel::deleteLocally,
            onShowEdits = viewModel::showEditHistory,
            onCloseEdits = viewModel::closeEditHistory,
            onClearSelection = viewModel::clearSelection,
            onStartSelection = viewModel::startSelection,
            onToggleSelected = viewModel::toggleSelected,
            onDeleteSelected = viewModel::deleteSelected,
            onForwardSelected = viewModel::forwardSelected,
            onForwardSelectedAnonymously = viewModel::forwardSelectedAnonymously,
            onSelectAll = viewModel::selectAll,
            wallpaper = container.appearance.wallpaper,
            wallpaperImagePath = container.appearance.importedWallpaperPath,
            wallpaperBlur = container.appearance.wallpaperBlur,
            wallpaperDim = container.appearance.wallpaperDim,
            selectedText = viewModel::selectedText,
            onRevealFiltered = viewModel::revealFiltered,
            pinned = state.pinned,
            muted = chatState.chats.firstOrNull { it.id == route.chatId }?.muted == true,
            onToggleMuted = {
                val currentlyMuted =
                    chatState.chats.firstOrNull { it.id == route.chatId }?.muted == true
                viewModel.setMuted(!currentlyMuted)
            },
            onSchedule = viewModel::scheduleSend,
            onScheduleWhenOnline = viewModel::sendWhenOnline,
            onToggleSilentSend = viewModel::toggleSilentSend,
            onTranslate = viewModel::translate,
            onTranscribe = viewModel::transcribe,
            onVoiceSpeed = { viewModel.cycleVoiceSpeed() },
            onVoiceSeek = viewModel::seekVoiceTo,
            showSenders = com.ayurust.app.ui.shouldShowSenderNames(
                chatState.chats.firstOrNull { it.id == route.chatId }?.kind,
            ),
            onToggleStickers = viewModel::toggleStickerPanel,
            onSendSticker = viewModel::sendSticker,
            onSelectStickerSet = viewModel::selectStickerSet,
            onRemoveStickerRecent = viewModel::removeStickerRecent,
            onLoadStickerSets = viewModel::loadStickerSets,
            onUninstallStickerSet = viewModel::uninstallStickerSet,
            onMoveStickerSet = viewModel::moveStickerSet,
            onStickerPreview = viewModel::stickerPreview,
            onStickerPreviewByLink = viewModel::stickerPreviewByLink,
            onStickerInstall = viewModel::installSticker,
            onOpenScheduled = viewModel::openScheduled,
            onCloseScheduled = viewModel::closeScheduled,
            onCancelScheduled = viewModel::cancelScheduled,
            onVotePoll = viewModel::votePoll,
            onInlineButton = viewModel::pressInlineButton,
            onSendPoll = { question, options, quiz, correct ->
                viewModel.sendPoll(question, options, quiz, correct)
            },
            onSendLocation = viewModel::sendLocation,
            onLoadContacts = { viewModel.loadContacts() },
            onSendContact = viewModel::sendContact,
            onAddContact = viewModel::addContact,
            onDismissCallbackAlert = viewModel::dismissCallbackAlert,
            onExternalUrlHandled = viewModel::onExternalUrlHandled,
            onOpenSearch = viewModel::openSearch,
            onCloseSearch = viewModel::closeSearch,
            onSearchQuery = viewModel::updateSearch,
            onSearchFilter = viewModel::setSearchFilter,
            onJumpToMessage = viewModel::jumpToMessage,
            onPinMessage = viewModel::setPinnedMessage,
            onReadUntil = viewModel::readUntil,
            onClearHistoryUntil = viewModel::clearHistoryUntil,
            onOpenInfo = onOpenInfo,
            active = active,
        )
    }
}

/** Chat header title; Saved Messages always uses the localised name, not the own user's name. */
private fun Chat.uiTitle(savedMessages: String): String =
    if (kind == ChatKind.SAVED_MESSAGES) savedMessages else displayTitle
