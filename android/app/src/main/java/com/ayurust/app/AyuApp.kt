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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayurust.app.ui.ChannelCreateScreen
import com.ayurust.app.ui.ContactsScreen
import com.ayurust.app.ui.DeletedMessagesScreen
import com.ayurust.app.ui.GroupCreateScreen
import com.ayurust.app.ui.ChatInfoScreen
import com.ayurust.app.ui.LoginScreen
import com.ayurust.app.ui.LoginViewModel
import com.ayurust.app.ui.PluginsScreen
import com.ayurust.app.ui.ProfileScreen
import com.ayurust.app.ui.SearchMessagesScreen
import com.ayurust.app.ui.SettingsScreen
import com.ayurust.app.ui.UserProfileScreen
import com.ayurust.feature.chats.ChatListScreen
import com.ayurust.feature.chats.ChatListViewModel
import com.ayurust.feature.chats.ChatScreen
import com.ayurust.feature.chats.ChatViewModel
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
import com.ayurust.ui.animation.rememberAyuMotionEnabled
import kotlinx.coroutines.launch

private sealed interface Screen {
    data object Chats : Screen
    data class Conversation(val chatId: Long, val title: String) : Screen
    data object Settings : Screen
    data object Plugins : Screen
    data object Search : Screen
    data object Profile : Screen
    data object Deleted : Screen
    data object Stories : Screen
    data class ChatInfo(val chatId: Long, val title: String) : Screen
    data class UserProfile(val chatId: Long) : Screen
    data object Contacts : Screen
    data object GroupCreate : Screen
    data object ChannelCreate : Screen
}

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
        LoginViewModel.Factory(container.telegramRepository, container.secrets)
    }
    val loginViewModel: LoginViewModel = viewModel(factory = loginFactory)
    val loginState by loginViewModel.state.collectAsState()

    LaunchedEffect(telegram.authorized) {
        val context = container.appContext
        if (telegram.authorized) {
            runCatching { UpdateService.start(context) }
            container.telegramRepository.syncDialogs()
            logSyncWarnings(container)
            container.chatRepository.refresh()
        } else {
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

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(telegram.authorized, lifecycleOwner) {
        if (!telegram.authorized) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            container.telegramRepository.setOnline(true)
            var ticks = 0
            try {
                while (true) {
                    val applied = container.telegramRepository.pollUpdates().getOrDefault(0)
                    ticks += 1
                    if (applied > 0 || ticks % 30 == 0) {
                        if (ticks % 30 == 0) {
                            container.telegramRepository.syncDialogs()
                            logSyncWarnings(container)
                        }
                        container.chatRepository.refresh()
                    }
                    kotlinx.coroutines.delay(2_000)
                }
            } finally {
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
        )
        return
    }

    var chatId by rememberSaveable { mutableLongStateOf(0L) }
    var chatTitle by rememberSaveable { mutableStateOf("") }
    var jumpMessageId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showPlugins by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showProfile by rememberSaveable { mutableStateOf(false) }
    var showDeleted by rememberSaveable { mutableStateOf(false) }
    var searchSeed by rememberSaveable { mutableStateOf("") }
    var storiesPeerId by rememberSaveable { mutableLongStateOf(0L) }
    var infoChatId by rememberSaveable { mutableLongStateOf(0L) }
    var infoChatTitle by rememberSaveable { mutableStateOf("") }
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
            )
        },
    )
    val avatars by chatListViewModel.avatars.collectAsState()
    val startedChat by chatListViewModel.startedChat.collectAsState()
    val groupCreation by chatListViewModel.groupCreation.collectAsState()
    val channelCreation by chatListViewModel.channelCreation.collectAsState()
    val joinError by chatListViewModel.joinError.collectAsState()

    LaunchedEffect(chatId) {
        if (chatId == 0L) chatListViewModel.refreshDrafts()
    }

    LaunchedEffect(startedChat?.id) {
        startedChat?.let { chat ->
            chatTitle = chat.displayTitle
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
        storiesPeerId != 0L -> Screen.Stories
        showSearch -> Screen.Search
        showPlugins -> Screen.Plugins
        showDeleted -> Screen.Deleted
        showSettings -> Screen.Settings
        showProfile -> Screen.Profile
        chatId != 0L -> Screen.Conversation(chatId, chatTitle)
        else -> Screen.Chats
    }

    BackHandler(enabled = screen != Screen.Chats) {
        when (screen) {
            is Screen.Conversation -> chatId = 0L
            Screen.Settings -> showSettings = false
            Screen.Plugins -> showPlugins = false
            Screen.Search -> showSearch = false
            Screen.Profile -> showProfile = false
            Screen.Deleted -> showDeleted = false
            Screen.Stories -> {
                storiesViewModel.close()
                storiesPeerId = 0L
            }
            is Screen.ChatInfo -> infoChatId = 0L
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
            showPlugins = false
            showSearch = false
            storiesViewModel.close()
            storiesPeerId = 0L
            showProfile = false
            profileChatId = 0L
            showGroupCreate = false
            showChannelCreate = false
            chatTitle = initialChatTitle.ifBlank { "Chat" }
            chatId = initialChatId
        }
    }

    val logoutScope = rememberCoroutineScope()
    val showBottomBar = screen is Screen.Chats ||
        screen is Screen.Settings ||
        screen is Screen.Profile

    val motionEnabled = rememberAyuMotionEnabled()
    val screenContent: @Composable (Screen) -> Unit = { current ->
        when (current) {
            Screen.Chats -> {
                val state by chatListViewModel.state.collectAsState()
                LaunchedEffect(Unit) { storiesViewModel.refreshIfStale() }
                ChatListScreen(
                    state = state,
                    bridgeStatus = bridgeStatus,
                    startupPhase = startup.phase,
                    onChatClick = { chat ->
                        chatListViewModel.onChatOpened(chat)
                        chatTitle = chat.displayTitle
                        chatId = chat.id
                    },
                    onOpenSettings = { showSettings = true },
                    onSearchMessages = { query ->
                        searchSeed = query
                        showSearch = true
                    },
                    onToggleArchived = { chatListViewModel.showArchived(!state.archived) },
                    onMarkAllRead = chatListViewModel::markAllRead,
                    onLoadMore = chatListViewModel::loadMore,
                    folders = if (state.archived) emptyList() else state.folders,
                    selectedFolderId = state.folderId,
                    onSelectFolder = chatListViewModel::selectFolder,
                    avatars = avatars,
                    onNeedAvatar = chatListViewModel::requestAvatar,
                    stories = storiesState.peers,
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
                    onDeleteChat = chatListViewModel::deleteChat,
                    swipeActionsEnabled = container.appearance.chatSwipeActions,
                    onStartChat = chatListViewModel::startChat,
                    onOpenGroupCreate = { showGroupCreate = true },
                    onOpenChannelCreate = { showChannelCreate = true },
                    onOpenContacts = { showContacts = true },
                    newChatError = joinError,
                    onClearNewChatError = chatListViewModel::clearJoinError,
                )
            }

            Screen.Stories -> com.ayurust.feature.chats.stories.StoryViewerScreen(
                state = storiesState,
                avatars = avatars,
                onClose = {
                    storiesViewModel.close()
                    storiesPeerId = 0L
                },
                onNext = storiesViewModel::next,
                onPrevious = storiesViewModel::previous,
                onRetry = storiesViewModel::retryCurrentStory,
                onReact = storiesViewModel::reactToStory,
                onOpenViewers = storiesViewModel::openViewers,
                onCloseViewers = storiesViewModel::closeViewers,
            )

            Screen.Contacts -> ContactsScreen(
                container = container,
                onBack = { showContacts = false },
                onOpenChat = { chat ->
                    chatTitle = chat.displayTitle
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
                onOpenUser = { userId -> profileChatId = userId },
            )

            is Screen.UserProfile -> UserProfileScreen(
                container = container,
                chatId = current.chatId,
                onBack = { profileChatId = 0L },
                onSendMessage = { profileChatId = 0L },
                onOpenChat = { id, title ->
                    profileChatId = 0L
                    chatTitle = title
                    jumpMessageId = null
                    chatId = id
                },
                onOpenMessage = { id, messageId, title ->
                    profileChatId = 0L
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

            Screen.Profile -> {
                val profile by androidx.compose.runtime.produceState<com.ayurust.data.model.SelfProfile?>(
                    initialValue = null,
                    telegram.authorized,
                ) {
                    value = container.telegramRepository.selfProfile().getOrNull()
                }
                ProfileScreen(
                    container = container,
                    me = telegram.me,
                    profile = profile,
                    onOpenSettings = { showSettings = true },
                    onOpenPlugins = { showPlugins = true },
                    onLogout = {
                        logoutScope.launch {
                            container.telegramRepository.logout()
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
                NavigationBar {
                    NavigationBarItem(
                        selected = screen is Screen.Chats,
                        onClick = {
                            showSettings = false
                            showProfile = false
                            showSearch = false
                            showPlugins = false
                            chatId = 0L
                        },
                        enabled = showBottomBar,
                        icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                        label = { Text("Чаты") },
                    )
                    NavigationBarItem(
                        selected = screen is Screen.Settings,
                        onClick = {
                            showProfile = false
                            chatId = 0L
                            showSettings = true
                        },
                        enabled = showBottomBar,
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text("Настройки") },
                    )
                    NavigationBarItem(
                        selected = screen is Screen.Profile,
                        onClick = {
                            showSettings = false
                            chatId = 0L
                            showProfile = true
                        },
                        enabled = showBottomBar,
                        icon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        label = { Text("Профиль") },
                    )
                }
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
    val factory = remember(container, route.chatId, initialMessageId) {
        ChatViewModel.Factory(
            container.messageRepository,
            container.telegramRepository,
            route.chatId,
            java.io.File(container.appContext.cacheDir, "media"),
            container.appContext,
            initialMessageId,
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
            onSend = viewModel::send,
            onDraftChange = viewModel::updateDraft,
            onReply = viewModel::startReply,
            onDelete = viewModel::delete,
            onDownload = viewModel::download,
            onDownloadHandled = viewModel::clearDownload,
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
            onReaction = viewModel::react,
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
            onSelectAll = viewModel::selectAll,
            wallpaper = container.appearance.wallpaper,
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
            showSenders = chatState.chats
                .firstOrNull { it.id == route.chatId }
                ?.kind == com.ayurust.data.model.ChatKind.GROUP,
            onToggleStickers = viewModel::toggleStickerPanel,
            onSendSticker = viewModel::sendSticker,
            onOpenScheduled = viewModel::openScheduled,
            onCloseScheduled = viewModel::closeScheduled,
            onCancelScheduled = viewModel::cancelScheduled,
            onVotePoll = viewModel::votePoll,
            onInlineButton = viewModel::pressInlineButton,
            onSendPoll = { question, options, quiz, correct ->
                viewModel.sendPoll(question, options, quiz, correct)
            },
            onSendLocation = viewModel::sendLocation,
            onOpenSearch = viewModel::openSearch,
            onCloseSearch = viewModel::closeSearch,
            onSearchQuery = viewModel::updateSearch,
            onSearchFilter = viewModel::setSearchFilter,
            onJumpToMessage = viewModel::jumpToMessage,
            onPinMessage = viewModel::setPinnedMessage,
            onOpenInfo = onOpenInfo,
            active = active,
        )
    }
}
