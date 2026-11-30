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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatLineSpacing
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MotionPhotosOff
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Swipe
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.BuildConfig
import com.ayurust.app.security.Appearance
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.ui.components.FolderCounterMode
import com.ayurust.ui.components.FolderTabMode
import com.ayurust.ui.components.WallpaperEffectsPolicy
import com.ayurust.ui.components.conversationWallpaper
import com.ayurust.app.ui.settings.SettingsCatalog
import com.ayurust.app.ui.settings.SettingsNavigation
import com.ayurust.app.ui.settings.SettingsPage
import com.ayurust.app.ui.settings.SettingsSearch
import com.ayurust.app.ui.settings.sectionTitle
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.GhostSettingsPatch
import com.ayurust.data.model.PrivacyValue
import com.ayurust.feature.chats.ChatSwipeAction
import com.ayurust.feature.chats.GestureAction
import com.ayurust.feature.chats.QuickReactionEditorDialog
import com.ayurust.feature.chats.translate.TranslationLanguages
import com.ayurust.feature.chats.translate.TranslationMode
import com.ayurust.feature.chats.translate.TranslationPolicy
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatMessageTime
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenDeleted: () -> Unit = {},
    onOpenStorage: () -> Unit = {},
    onOpenFolders: () -> Unit = {},
    page: SettingsPage = SettingsPage.CATALOG,
    onPageChange: (SettingsPage) -> Unit = {},
    onOpenTranslation: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
) {
    val ghost by container.ghostRepository.settings.collectAsState()
    val audit by container.ghostRepository.audit.collectAsState()
    val antiRecall by container.ghostRepository.antiRecall.collectAsState()
    val retentionDays by container.ghostRepository.retentionDays.collectAsState()
    var retentionDialogOpen by remember { mutableStateOf(false) }
    val bridgeStatus by container.bridgeProvider.status.collectAsState()
    val startup by container.startup.state.collectAsState()
    val telegram by container.telegramRepository.state.collectAsState()
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current

    var settingsQuery by remember { mutableStateOf("") }
    val settingsSearchIndex = remember(strings) { SettingsSearch.index(strings) }
    val settingsSearchResults = remember(settingsQuery, settingsSearchIndex) {
        SettingsSearch.filter(settingsSearchIndex, settingsQuery)
    }
    val settingsSearching = remember(settingsQuery) {
        SettingsSearch.normalize(settingsQuery).isNotEmpty()
    }
    LaunchedEffect(page) {
        if (page != SettingsPage.CATALOG) {
            settingsQuery = ""
            focusManager.clearFocus()
        }
    }

    var stats by remember { mutableStateOf<CoreStats?>(null) }
    var lifecycle by remember { mutableStateOf<CoreLifecycleState?>(null) }
    val dialogSync by container.chatRepository.diagnostics.collectAsState()
    val dialogSyncLast = remember(dialogSync.lastSuccessAt) {
        dialogSync.lastSuccessAt?.let { millis ->
            java.text.SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
                .format(java.util.Date(millis))
        } ?: "—"
    }
    var checkResult by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }
    var lockOpen by remember { mutableStateOf(false) }
    var lockPin by remember { mutableStateOf("") }
    var lockConfirm by remember { mutableStateOf("") }
    var lockError by remember { mutableStateOf<String?>(null) }
    var lockBusy by remember { mutableStateOf(false) }
    var filtersText by remember { mutableStateOf("") }
    var mediaBytes by remember { mutableStateOf(0L) }
    var cacheNotice by remember { mutableStateOf<String?>(null) }
    var cacheDialogOpen by remember { mutableStateOf(false) }
    val mediaCacheSettings = remember {
        com.ayurust.data.cache.MediaCacheSettings(container.appContext)
    }
    var cacheQuotaMb by remember { mutableStateOf(mediaCacheSettings.quotaMb) }
    var accentDialogOpen by remember { mutableStateOf(false) }
    var wallpaperDialogOpen by remember { mutableStateOf(false) }
    var themeDialogOpen by remember { mutableStateOf(false) }
    var customFontDialogOpen by remember { mutableStateOf(false) }
    var restoreNotice by remember { mutableStateOf<String?>(null) }
    var restoreBusy by remember { mutableStateOf(false) }
    var backupSaveBusy by remember { mutableStateOf(false) }
    var backupSaveNotice by remember { mutableStateOf<String?>(null) }
    var textSizeOpen by remember { mutableStateOf(false) }
    var folderTabModeOpen by remember { mutableStateOf(false) }
    var folderCounterModeOpen by remember { mutableStateOf(false) }
    var doubleTapActionOpen by remember { mutableStateOf(false) }
    var swipeRightActionOpen by remember { mutableStateOf(false) }
    var swipeLeftActionOpen by remember { mutableStateOf(false) }
    var chatSwipeRightActionOpen by remember { mutableStateOf(false) }
    var chatSwipeLeftActionOpen by remember { mutableStateOf(false) }
    var quickReactionsOpen by remember { mutableStateOf(false) }
    var filtersChatsOpen by remember { mutableStateOf(false) }
    var filtersChatsDraft by remember { mutableStateOf("") }
    var filterInChats by remember { mutableStateOf(true) }
    var filterChatIds by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        filterInChats = container.messageRepository
            .setting(com.ayurust.feature.chats.FILTER_IN_CHATS_KEY) != "false"
        filterChatIds = container.messageRepository
            .setting(com.ayurust.feature.chats.FILTER_CHATS_KEY)
            .orEmpty()
    }
    var resetThemeDisplayOpen by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<com.ayurust.data.model.Session>>(emptyList()) }
    var sessionsBusy by remember { mutableStateOf(false) }
    var sessionsError by remember { mutableStateOf(false) }
    var privacyDialog by remember { mutableStateOf<String?>(null) }
    var privacyValues by remember { mutableStateOf<Map<String, PrivacyValue>>(emptyMap()) }
    var showBlocked by remember { mutableStateOf(false) }
    var blockedUsers by remember { mutableStateOf<List<com.ayurust.data.model.BlockedUser>>(emptyList()) }
    var blockedBusy by remember { mutableStateOf(false) }
    var showLanguage by remember { mutableStateOf(false) }
    var quietStartHour by remember { mutableStateOf<Int?>(null) }
    var quietEndHour by remember { mutableStateOf<Int?>(null) }
    var quietHourTarget by remember { mutableStateOf<QuietHourTarget?>(null) }
    var showUpdate by remember { mutableStateOf(false) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Int?>(null) }
    var updateInfo by remember { mutableStateOf<com.ayurust.app.update.UpdateInfo?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateCurrent by remember { mutableStateOf(false) }
    var updateUrlDraft by remember { mutableStateOf(container.updates.manifestUrl) }
    var updateEditingUrl by remember { mutableStateOf(false) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val themeImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val result = com.ayurust.app.security.ThemeImportStore.import(
                        container.appContext,
                        uri,
                        com.ayurust.app.security.ThemeImportStore.displayName(
                            container.appContext,
                            uri,
                        ),
                    )
                    container.appearance.refreshImportedTheme()
                    android.widget.Toast.makeText(
                        container.appContext,
                        String.format(
                            strings.themeImportDone,
                            result.name,
                            result.applied,
                            result.unsupported,
                        ),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    android.widget.Toast.makeText(
                        container.appContext,
                        strings.themeImportFailed,
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }
    val customFontLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val result = com.ayurust.app.fonts.CustomFontStore.import(
                        container.appContext,
                        uri,
                        com.ayurust.app.fonts.CustomFontStore.displayName(
                            container.appContext,
                            uri,
                        ),
                    )
                    container.appearance.applyCustomFont(result.path, result.displayName)
                    android.widget.Toast.makeText(
                        container.appContext,
                        String.format(strings.customFontImportDone, result.displayName),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    android.widget.Toast.makeText(
                        container.appContext,
                        strings.customFontImportFailed,
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null && !restoreBusy) {
            restoreBusy = true
            restoreNotice = null
            scope.launch {
                val token = container.generation
                try {
                    val count = com.ayurust.app.SettingsBackup
                        .restoreFromUri(container.appContext, uri)
                    if (!container.isCurrent(token)) return@launch
                    restoreNotice = String.format(strings.restoreDone, count)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (tooLarge: com.ayurust.app.SettingsBackup.BackupTooLargeException) {
                    if (!container.isCurrent(token)) return@launch
                    restoreNotice = strings.restoreTooLarge
                } catch (_: Throwable) {
                    if (!container.isCurrent(token)) return@launch
                    restoreNotice = strings.restoreFailed
                } finally {
                    if (container.isCurrent(token)) restoreBusy = false
                }
            }
        }
    }
    val backupSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null && !backupSaveBusy) {
            backupSaveBusy = true
            backupSaveNotice = null
            scope.launch {
                val token = container.generation
                try {
                    com.ayurust.app.SettingsBackup
                        .exportToUri(container.appContext, uri)
                    if (!container.isCurrent(token)) return@launch
                    backupSaveNotice = strings.backupSaveDone
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    if (!container.isCurrent(token)) return@launch
                    backupSaveNotice = strings.backupSaveFailed
                } finally {
                    if (container.isCurrent(token)) backupSaveBusy = false
                }
            }
        }
    }

    val checkForUpdates: () -> Unit = {
        updateError = null
        updateCurrent = false
        updateInfo = null
        updateProgress = null
        if (!container.updates.configured) {
            updateEditingUrl = true
        } else {
            updateChecking = true
            scope.launch {
                container.updates.check()
                    .onSuccess { info ->
                        if (info == null) updateCurrent = true else updateInfo = info
                    }
                    .onFailure { error ->
                        updateError = error.message ?: "update check failed"
                    }
                updateChecking = false
            }
        }
    }

    LaunchedEffect(Unit) {
        mediaBytes = runCatching { container.cacheRepository.mediaBytes() }.getOrDefault(0L)
    }

    LaunchedEffect(telegram.authorized) {
        if (!telegram.authorized) return@LaunchedEffect
        val loaded = mutableMapOf<String, PrivacyValue>()
        listOf("status", "photo", "calls", "forwards").forEach { key ->
            container.telegramRepository.privacy(key).onSuccess { loaded[key] = it }
        }
        privacyValues = loaded
    }

    LaunchedEffect(bridgeStatus) {
        val bridge = container.bridgeProvider.bridge ?: return@LaunchedEffect
        stats = runCatching { bridge.stats() }.getOrNull()
        lifecycle = runCatching { bridge.lifecycleState() }.getOrNull()
    }
    LaunchedEffect(Unit) {
        container.ghostRepository.refreshAudit()
    }
    LaunchedEffect(bridgeStatus) {
        val quiet = container.chatNotifications.quietHours()
        quietStartHour = quiet.startHour
        quietEndHour = quiet.endHour
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (page == SettingsPage.CATALOG) {
                            strings.settingsTitle
                        } else {
                            page.sectionTitle(strings)
                        },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            val target = SettingsNavigation.back(page)
                            if (target == null) onBack() else onPageChange(target)
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (page == SettingsPage.CATALOG) {
                SettingsSearchField(
                    value = settingsQuery,
                    onValueChange = { settingsQuery = it },
                )
            }
            key(page) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    when (page) {
                        SettingsPage.CATALOG -> {
                            if (settingsSearching) {
                                if (settingsSearchResults.isEmpty()) {
                                    item(key = "search-empty") {
                                        Text(
                                            strings.noMatches,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.fillMaxWidth()
                                                .background(MaterialTheme.colorScheme.surface)
                                                .padding(horizontal = 16.dp, vertical = 16.dp),
                                        )
                                    }
                                } else {
                                    item(key = "search-top") { TelegramSectionGap() }
                                    itemsIndexed(
                                        items = settingsSearchResults,
                                        key = { _, entry -> "${entry.page.name}:${entry.key}" },
                                    ) { index, entry ->
                                        TelegramSettingsRow(
                                            title = entry.title,
                                            subtitle = listOf(entry.section, entry.description)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" · "),
                                            icon = entry.page.catalogIcon(),
                                            tone = entry.page.catalogTone(),
                                            divider = index != settingsSearchResults.lastIndex,
                                            onClick = {
                                                settingsQuery = ""
                                                focusManager.clearFocus()
                                                onPageChange(entry.page)
                                            },
                                        )
                                    }
                                    item(key = "search-bottom") { TelegramSectionGap() }
                                }
                            } else {
                                item(key = "catalog-top") { TelegramSectionGap() }
                                itemsIndexed(
                                    items = SettingsCatalog.pages,
                                    key = { _, section -> section.name },
                                ) { index, section ->
                                    TelegramSettingsRow(
                                        title = section.sectionTitle(strings),
                                        subtitle = section.summary(strings),
                                        icon = section.catalogIcon(),
                                        tone = section.catalogTone(),
                                        divider = index != SettingsCatalog.pages.lastIndex,
                                        onClick = { onPageChange(section) },
                                    )
                                }
                                item(key = "catalog-bottom") { TelegramSectionGap() }
                            }
                        }

                    SettingsPage.GENERAL -> {
                        item(key = "account-header") {
                            TelegramSectionHeader(strings.telegramAccount)
                        }
                        item(key = "account") {
                            TelegramSettingsRow(
                                title = telegram.me ?: strings.telegramAccount,
                                subtitle = if (telegram.authorized) {
                                    strings.settingsConnected
                                } else {
                                    strings.notSignedIn
                                },
                                icon = Icons.Filled.AccountCircle,
                            )
                            TelegramSettingsRow(
                                title = strings.blockedUsers,
                                icon = Icons.Filled.Block,
                                enabled = telegram.authorized,
                                onClick = {
                                    showBlocked = true
                                    blockedBusy = true
                                    scope.launch {
                                        container.telegramRepository.blockedUsers()
                                            .onSuccess { blockedUsers = it }
                                        blockedBusy = false
                                    }
                                },
                            )
                            TelegramSettingsRow(
                                title = strings.language,
                                subtitle = when (
                                    container.language.language.collectAsState().value
                                ) {
                                    "en" -> strings.languageEnglish
                                    "ru" -> strings.languageRussian
                                    else -> strings.languageSystem
                                },
                                icon = Icons.Filled.Language,
                                onClick = { showLanguage = true },
                            )
                            TelegramSettingsRow(
                                title = strings.sessions,
                                icon = Icons.Filled.Devices,
                                enabled = telegram.authorized,
                                onClick = {
                                    showSessions = true
                                    sessionsBusy = true
                                    sessionsError = false
                                    scope.launch {
                                        container.telegramRepository.sessions()
                                            .onSuccess { sessions = it }
                                            .onFailure { sessionsError = true }
                                        sessionsBusy = false
                                    }
                                },
                            )
                            TelegramSettingsRow(
                                title = strings.signOut,
                                icon = Icons.AutoMirrored.Filled.Logout,
                                tone = TelegramTileTone.Red,
                                enabled = telegram.authorized && !busy,
                                divider = false,
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        container.telegramRepository.logout()
                                        busy = false
                                    }
                                },
                            )
                        }

                        item(key = "notifications-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.notificationsHeader)
                        }
                        item(key = "notifications-enabled") {
                            SettingSwitch(
                                icon = Icons.Filled.Notifications,
                                tone = TelegramTileTone.Coral,
                                title = strings.notificationsAllow,
                                description = strings.notificationsAllowDescription,
                                checked = container.notifications.enabled,
                                onCheckedChange = { container.notifications.updateEnabled(it) },
                            )
                        }
                        item(key = "notifications-preview") {
                            SettingSwitch(
                                icon = Icons.Filled.Info,
                                tone = TelegramTileTone.Coral,
                                title = strings.notificationsPreview,
                                description = strings.notificationsPreviewDescription,
                                checked = container.notifications.previewText,
                                onCheckedChange = {
                                    container.notifications.updatePreviewText(it)
                                },
                            )
                        }
                        item(key = "notifications-screen-off") {
                            SettingSwitch(
                                icon = Icons.Filled.NotificationsOff,
                                tone = TelegramTileTone.Coral,
                                title = strings.notificationsScreenOff,
                                description = strings.notificationsScreenOffDescription,
                                checked = container.notifications.alertsOnlyWhenScreenOff,
                                onCheckedChange = {
                                    container.notifications.updateAlertsOnlyWhenScreenOff(it)
                                },
                            )
                        }

                        item(key = "notifications-quiet-info") {
                            TelegramSettingsRow(
                                icon = Icons.Filled.Schedule,
                                tone = TelegramTileTone.Coral,
                                title = strings.quietHours,
                                subtitle = strings.quietHoursDescription,
                                divider = true,
                            )
                        }
                        item(key = "notifications-quiet-start") {
                            TelegramSettingsRow(
                                title = strings.quietHoursStart,
                                subtitle = quietHourLabel(quietStartHour, strings),
                                onClick = { quietHourTarget = QuietHourTarget.START },
                            )
                        }
                        item(key = "notifications-quiet-end") {
                            TelegramSettingsRow(
                                title = strings.quietHoursEnd,
                                subtitle = quietHourLabel(quietEndHour, strings),
                                onClick = { quietHourTarget = QuietHourTarget.END },
                            )
                        }

                        item(key = "privacy-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.privacy)
                        }
                        item(key = "privacy-rows") {
                            val keys = listOf("status", "photo", "calls", "forwards")
                            val labels = mapOf(
                                "status" to strings.privacyLastSeen,
                                "photo" to strings.privacyPhoto,
                                "calls" to strings.privacyCalls,
                                "forwards" to strings.privacyForwards,
                            )
                            keys.forEachIndexed { index, key ->
                                TelegramSettingsRow(
                                    title = labels.getValue(key),
                                    subtitle = privacyLabel(privacyValues[key], strings),
                                    enabled = telegram.authorized,
                                    divider = index != keys.lastIndex,
                                    onClick = { privacyDialog = key },
                                )
                            }
                        }

                        item(key = "security-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.settingsSecurity)
                        }
                        item(key = "app-lock") {
                            SettingAction(
                                icon = Icons.Filled.Lock,
                                title = strings.appLock,
                                description = if (container.appLock.isEnabled) {
                                    strings.appLockEnabledDescription
                                } else {
                                    strings.appLockDisabledDescription
                                },
                                onClick = {
                                    lockPin = ""
                                    lockConfirm = ""
                                    val remaining = container.appLock.remainingLockoutMillis()
                                    lockError = if (remaining > 0L) {
                                        formatPinLockout(strings, remaining)
                                    } else {
                                        null
                                    }
                                    lockOpen = true
                                },
                            )
                        }

                        item(key = "updates") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.updates)
                            TelegramSettingsRow(
                                title = strings.checkForUpdates,
                                subtitle = String.format(
                                    strings.currentVersion,
                                    "${BuildConfig.VERSION_NAME} · ${BuildConfig.AYU_BUILD_ID}",
                                ),
                                icon = Icons.Filled.SystemUpdate,
                                divider = false,
                                onClick = {
                                    showUpdate = true
                                    checkForUpdates()
                                },
                                trailing = {
                                    if (container.updates.configured) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                        )
                                    }
                                },
                            )
                        }
                    }

                    SettingsPage.APPEARANCE -> {
                        item(key = "appearance-group-theme") {
                            TelegramSectionHeader(strings.appearanceGroupTheme)
                        }
                        item(key = "theme") {
                            SettingAction(
                                icon = Icons.Filled.Settings,
                                tone = TelegramTileTone.Green,
                                title = strings.theme + " · " + when (container.appearance.mode) {
                                    com.ayurust.app.security.Appearance.Mode.SYSTEM ->
                                        strings.themeSystem
                                    com.ayurust.app.security.Appearance.Mode.LIGHT ->
                                        strings.themeLight
                                    com.ayurust.app.security.Appearance.Mode.DARK ->
                                        strings.themeDark
                                },
                                description = strings.appearanceDescription,
                                onClick = { themeDialogOpen = true },
                            )
                        }
                        item(key = "text-size") {
                            SettingAction(
                                icon = Icons.Filled.TextFields,
                                tone = TelegramTileTone.Green,
                                title = strings.textSize + " · " +
                                    textScaleLabel(strings, container.appearance.textScale),
                                description = strings.textSizeDescription,
                                onClick = { textSizeOpen = true },
                            )
                        }
                        item(key = "custom-font") {
                            SettingAction(
                                icon = Icons.Filled.TextFields,
                                tone = TelegramTileTone.Green,
                                title = strings.customFont + " · " + fontLabel(
                                    strings,
                                    container.appearance,
                                ),
                                description = strings.customFontDescription,
                                onClick = { customFontDialogOpen = true },
                            )
                        }
                        item(key = "accent") {
                            SettingAction(
                                icon = Icons.Filled.Palette,
                                tone = TelegramTileTone.Green,
                                title = strings.accentColor + " · " + accentLabel(
                                    strings,
                                    container.appearance.accent,
                                ),
                                description = strings.accentColorDescription,
                                onClick = { accentDialogOpen = true },
                            )
                        }
                        item(key = "wallpaper") {
                            SettingAction(
                                icon = Icons.Filled.Wallpaper,
                                tone = TelegramTileTone.Green,
                                title = strings.chatWallpaper + " · " + wallpaperLabel(
                                    strings,
                                    container.appearance.wallpaper,
                                ),
                                description = strings.chatWallpaperDescription,
                                onClick = { wallpaperDialogOpen = true },
                            )
                        }
                        item(key = "wallpaper-blur") {
                            val stored = container.appearance.wallpaperBlur
                            // Drag locally so the whole settings list does not
                            // recompose on every pixel; persist once released.
                            var draft by remember(stored) {
                                androidx.compose.runtime.mutableFloatStateOf(stored.toFloat())
                            }
                            SettingSlider(
                                icon = Icons.Filled.BlurOn,
                                tone = TelegramTileTone.Green,
                                title = strings.wallpaperBlur,
                                valueLabel = wallpaperBlurLabel(strings, draft.roundToInt()),
                                description = strings.wallpaperBlurDescription,
                                value = draft,
                                valueRange = WallpaperEffectsPolicy.MIN_BLUR_DP..
                                    WallpaperEffectsPolicy.MAX_BLUR_DP,
                                steps = WallpaperEffectsPolicy.MAX_BLUR_DP.toInt() - 1,
                                onValueChange = { draft = it },
                                onValueChangeFinished = {
                                    container.appearance.updateWallpaperBlur(draft.roundToInt())
                                },
                            )
                        }
                        item(key = "wallpaper-dim") {
                            val stored = container.appearance.wallpaperDim
                            var draft by remember(stored) {
                                androidx.compose.runtime.mutableFloatStateOf(stored.toFloat())
                            }
                            SettingSlider(
                                icon = Icons.Filled.DarkMode,
                                tone = TelegramTileTone.Green,
                                title = strings.wallpaperDim,
                                valueLabel = wallpaperDimLabel(strings, draft.roundToInt()),
                                description = strings.wallpaperDimDescription,
                                value = draft,
                                valueRange = WallpaperEffectsPolicy.MIN_DIM_PERCENT.toFloat()..
                                    WallpaperEffectsPolicy.MAX_DIM_PERCENT.toFloat(),
                                steps = WallpaperDimSteps,
                                onValueChange = { draft = it },
                                onValueChangeFinished = {
                                    container.appearance.updateWallpaperDim(draft.roundToInt())
                                },
                            )
                        }
                        item(key = "reduce-ayu-motion") {
                            SettingSwitch(
                                icon = Icons.Filled.MotionPhotosOff,
                                tone = TelegramTileTone.Green,
                                title = strings.reduceAyuMotion,
                                description = strings.reduceAyuMotionDescription,
                                checked = container.appearance.reduceAyuMotion,
                                onCheckedChange = {
                                    container.appearance.updateReduceAyuMotion(it)
                                },
                            )
                        }
                        item(key = "quick-transitions") {
                            SettingSwitch(
                                icon = Icons.Filled.MotionPhotosOff,
                                tone = TelegramTileTone.Green,
                                title = strings.quickTransitions,
                                description = strings.quickTransitionsDescription,
                                checked = container.appearance.quickTransitions,
                                onCheckedChange = {
                                    container.appearance.updateQuickTransitions(it)
                                },
                            )
                        }
                        item(key = "import-telegram-theme") {
                            val imported = container.appearance.importedTheme
                            SettingAction(
                                icon = Icons.Filled.FileOpen,
                                tone = TelegramTileTone.Green,
                                title = strings.importTelegramTheme,
                                description = if (imported == null) {
                                    strings.importTelegramThemeDescription
                                } else {
                                    imported.name + " · " + String.format(
                                        strings.importedThemeSummary,
                                        imported.theme.appliedColorCount,
                                        imported.theme.unsupportedColorCount,
                                    )
                                },
                                onClick = { themeImportLauncher.launch(arrayOf("*/*")) },
                            )
                        }
                        val imported = container.appearance.importedTheme
                        if (imported != null) {
                            item(key = "disable-imported-theme") {
                                SettingAction(
                                    icon = Icons.Filled.Undo,
                                    tone = TelegramTileTone.Red,
                                    title = strings.disableImportedTheme,
                                    description = strings.importedThemeDescription,
                                    onClick = { container.appearance.disableImportedTheme() },
                                )
                            }
                        }
                        item(key = "reset-theme-display") {
                            SettingAction(
                                icon = Icons.Filled.Refresh,
                                tone = TelegramTileTone.Green,
                                title = strings.resetThemeDisplay,
                                description = strings.resetThemeDisplayDescription,
                                onClick = { resetThemeDisplayOpen = true },
                                divider = false,
                            )
                        }
                        item(key = "appearance-group-chat-list") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.appearanceGroupChatList)
                        }
                        item(key = "show-stories") {
                            SettingSwitch(
                                icon = Icons.Filled.Visibility,
                                tone = TelegramTileTone.Green,
                                title = strings.showStories,
                                description = strings.showStoriesDescription,
                                checked = container.appearance.showStories,
                                onCheckedChange = {
                                    container.appearance.updateShowStories(it)
                                },
                            )
                        }
                        item(key = "folder-counters") {
                            SettingSwitch(
                                icon = Icons.Filled.Numbers,
                                tone = TelegramTileTone.Green,
                                title = strings.folderCounters,
                                description = strings.folderCountersDescription,
                                checked = container.appearance.showFolderCounters,
                                onCheckedChange = {
                                    container.appearance.updateShowFolderCounters(it)
                                },
                            )
                        }
                        item(key = "folder-icons") {
                            SettingSwitch(
                                icon = Icons.Filled.Folder,
                                tone = TelegramTileTone.Green,
                                title = strings.folderIcons,
                                description = strings.folderIconsDescription,
                                checked = container.appearance.showFolderIcons,
                                onCheckedChange = {
                                    container.appearance.updateShowFolderIcons(it)
                                },
                            )
                        }
                        item(key = "folder-tab-mode") {
                            SettingAction(
                                icon = Icons.Filled.EmojiEmotions,
                                tone = TelegramTileTone.Green,
                                title = strings.folderTabMode + " · " + folderTabModeLabel(
                                    strings,
                                    container.appearance.folderTabMode,
                                ),
                                description = strings.folderTabModeDescription,
                                onClick = { folderTabModeOpen = true },
                            )
                        }
                        item(key = "folder-counter-mode") {
                            SettingAction(
                                icon = Icons.Filled.Numbers,
                                tone = TelegramTileTone.Green,
                                title = strings.folderCounterMode + " · " + folderCounterModeLabel(
                                    strings,
                                    container.appearance.folderCounterMode,
                                ),
                                description = strings.folderCounterModeDescription,
                                onClick = { folderCounterModeOpen = true },
                            )
                        }
                        item(key = "folders-editor") {
                            SettingAction(
                                icon = Icons.Filled.Folder,
                                tone = TelegramTileTone.Green,
                                title = strings.folders,
                                description = strings.foldersDescription,
                                onClick = onOpenFolders,
                            )
                        }
                        item(key = "hide-all-chats-tab") {
                            SettingSwitch(
                                icon = Icons.Filled.VisibilityOff,
                                tone = TelegramTileTone.Green,
                                title = strings.hideAllChatsTab,
                                description = strings.hideAllChatsTabDescription,
                                checked = container.appearance.hideAllChatsTab,
                                onCheckedChange = {
                                    container.appearance.updateHideAllChatsTab(it)
                                },
                            )
                        }
                        item(key = "hide-archive-chat-list") {
                            SettingSwitch(
                                icon = Icons.Filled.Archive,
                                tone = TelegramTileTone.Green,
                                title = strings.hideArchiveFromChatList,
                                description = strings.hideArchiveFromChatListDescription,
                                checked = container.appearance.hideArchiveFromChatList,
                                onCheckedChange = {
                                    container.appearance.updateHideArchiveFromChatList(it)
                                },
                            )
                        }
                        item(key = "block-archive-unarchive-swipe") {
                            SettingSwitch(
                                icon = Icons.Filled.Swipe,
                                tone = TelegramTileTone.Green,
                                title = strings.blockArchiveUnarchiveSwipe,
                                description = strings.blockArchiveUnarchiveSwipeDescription,
                                checked = container.appearance.blockArchiveUnarchiveSwipe,
                                onCheckedChange = {
                                    container.appearance.updateBlockArchiveUnarchiveSwipe(it)
                                },
                            )
                        }
                        item(key = "archive-on-mute") {
                            SettingSwitch(
                                icon = Icons.Filled.NotificationsOff,
                                tone = TelegramTileTone.Green,
                                title = strings.archiveOnMute,
                                description = strings.archiveOnMuteDescription,
                                checked = container.appearance.archiveOnMute,
                                onCheckedChange = {
                                    container.appearance.updateArchiveOnMute(it)
                                },
                            )
                        }
                        item(key = "unarchive-on-unmute") {
                            SettingSwitch(
                                icon = Icons.Filled.Unarchive,
                                tone = TelegramTileTone.Green,
                                title = strings.unarchiveOnUnmute,
                                description = strings.unarchiveOnUnmuteDescription,
                                checked = container.appearance.unarchiveOnUnmute,
                                onCheckedChange = {
                                    container.appearance.updateUnarchiveOnUnmute(it)
                                },
                            )
                        }
                        item(key = "keep-archived-on-open") {
                            SettingSwitch(
                                icon = Icons.Filled.Archive,
                                tone = TelegramTileTone.Green,
                                title = strings.keepArchivedOnOpen,
                                description = strings.keepArchivedOnOpenDescription,
                                checked = container.appearance.keepArchivedOnOpen,
                                onCheckedChange = {
                                    container.appearance.updateKeepArchivedOnOpen(it)
                                },
                            )
                        }
                        item(key = "hide-new-message-fab") {
                            SettingSwitch(
                                icon = Icons.Filled.Edit,
                                tone = TelegramTileTone.Green,
                                title = strings.hideNewMessageFab,
                                description = strings.hideNewMessageFabDescription,
                                checked = container.appearance.hideNewMessageFab,
                                onCheckedChange = {
                                    container.appearance.updateHideNewMessageFab(it)
                                },
                            )
                        }
                        item(key = "underline-active-folder") {
                            SettingSwitch(
                                icon = Icons.Filled.TextFields,
                                tone = TelegramTileTone.Green,
                                title = strings.underlineActiveFolder,
                                description = strings.underlineActiveFolderDescription,
                                checked = container.appearance.underlineActiveFolder,
                                onCheckedChange = {
                                    container.appearance.updateUnderlineActiveFolder(it)
                                },
                            )
                        }
                        item(key = "rounded-chat-avatars") {
                            SettingSwitch(
                                icon = Icons.Filled.AccountBox,
                                tone = TelegramTileTone.Green,
                                title = strings.roundedChatAvatars,
                                description = strings.roundedChatAvatarsDescription,
                                checked = container.appearance.roundedChatAvatars,
                                onCheckedChange = {
                                    container.appearance.updateRoundedChatAvatars(it)
                                },
                            )
                        }
                        item(key = "compact-chat-rows") {
                            SettingSwitch(
                                icon = Icons.Filled.FormatLineSpacing,
                                tone = TelegramTileTone.Green,
                                title = strings.compactChatRows,
                                description = strings.compactChatRowsDescription,
                                checked = container.appearance.compactChatRows,
                                onCheckedChange = {
                                    container.appearance.updateCompactChatRows(it)
                                },
                            )
                        }
                        item(key = "show-chat-previews") {
                            SettingSwitch(
                                icon = Icons.Filled.Visibility,
                                tone = TelegramTileTone.Green,
                                title = strings.showChatPreviews,
                                description = strings.showChatPreviewsDescription,
                                checked = container.appearance.showChatPreviews,
                                onCheckedChange = {
                                    container.appearance.updateShowChatPreviews(it)
                                },
                                divider = false,
                            )
                        }
                        item(key = "appearance-group-messages") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.appearanceGroupMessages)
                        }
                        item(key = "less-rounded-text-bubbles") {
                            SettingSwitch(
                                icon = Icons.Filled.TextFields,
                                tone = TelegramTileTone.Green,
                                title = strings.lessRoundedTextBubbles,
                                description = strings.lessRoundedTextBubblesDescription,
                                checked = container.appearance.lessRoundedTextBubbles,
                                onCheckedChange = {
                                    container.appearance.updateLessRoundedTextBubbles(it)
                                },
                            )
                        }
                        item(key = "quick-reactions") {
                            SettingAction(
                                icon = Icons.Filled.EmojiEmotions,
                                tone = TelegramTileTone.Green,
                                title = strings.quickReactions,
                                description = strings.quickReactionsDescription,
                                onClick = { quickReactionsOpen = true },
                            )
                        }
                        item(key = "markdown-compose") {
                            SettingSwitch(
                                icon = Icons.Filled.TextFields,
                                tone = TelegramTileTone.Green,
                                title = strings.markdownCompose,
                                description = strings.markdownComposeDescription,
                                checked = container.appearance.markdownCompose,
                                onCheckedChange = {
                                    container.appearance.updateMarkdownCompose(it)
                                },
                            )
                        }
                        item(key = "hide-keyboard-on-scroll") {
                            SettingSwitch(
                                icon = Icons.Filled.Swipe,
                                tone = TelegramTileTone.Green,
                                title = strings.hideKeyboardOnScroll,
                                description = strings.hideKeyboardOnScrollDescription,
                                checked = container.appearance.hideKeyboardOnScroll,
                                onCheckedChange = {
                                    container.appearance.updateHideKeyboardOnScroll(it)
                                },
                                divider = false,
                            )
                        }
                        item(key = "appearance-group-navigation") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.appearanceGroupNavigation)
                        }
                        item(key = "center-chat-title") {
                            SettingSwitch(
                                icon = Icons.Filled.FormatAlignCenter,
                                tone = TelegramTileTone.Green,
                                title = strings.centerChatTitle,
                                description = strings.centerChatTitleDescription,
                                checked = container.appearance.centerChatTitle,
                                onCheckedChange = {
                                    container.appearance.updateCenterChatTitle(it)
                                },
                            )
                        }
                        item(key = "search-in-top-bar") {
                            SettingSwitch(
                                icon = Icons.Filled.Search,
                                tone = TelegramTileTone.Green,
                                title = strings.searchInTopBar,
                                description = strings.searchInTopBarDescription,
                                checked = container.appearance.searchInTopBar,
                                onCheckedChange = {
                                    container.appearance.updateSearchInTopBar(it)
                                },
                            )
                        }
                        item(key = "bottom-navigation") {
                            SettingSwitch(
                                icon = Icons.Filled.Menu,
                                tone = TelegramTileTone.Green,
                                title = strings.bottomNavigation,
                                description = strings.bottomNavigationDescription,
                                checked = container.appearance.bottomNavigation,
                                onCheckedChange = {
                                    container.appearance.updateBottomNavigation(it)
                                },
                            )
                        }
                        item(key = "ghost-shortcut") {
                            SettingSwitch(
                                icon = Icons.Filled.NotificationsOff,
                                tone = TelegramTileTone.Green,
                                title = strings.ghostShortcut,
                                description = strings.ghostShortcutDescription,
                                checked = container.appearance.showGhostShortcut,
                                onCheckedChange = {
                                    container.appearance.updateShowGhostShortcut(it)
                                },
                            )
                        }
                        item(key = "archive-shortcut") {
                            SettingSwitch(
                                icon = Icons.Filled.Archive,
                                tone = TelegramTileTone.Green,
                                title = strings.archiveShortcut,
                                description = strings.archiveShortcutDescription,
                                checked = container.appearance.showArchiveShortcut,
                                onCheckedChange = {
                                    container.appearance.updateShowArchiveShortcut(it)
                                },
                                divider = false,
                            )
                        }
                    }
                    SettingsPage.CHATS -> {
                        item(key = "chat-swipe-header") {
                            TelegramSectionHeader(strings.chatsSection)
                        }
                        item(key = "chat-swipe") {
                            SettingSwitch(
                                icon = Icons.Filled.Swipe,
                                tone = TelegramTileTone.Green,
                                title = strings.swipeActionsTitle,
                                description = strings.swipeActionsDescription,
                                checked = container.appearance.chatSwipeActions,
                                onCheckedChange = {
                                    container.appearance.updateChatSwipeActions(it)
                                },
                            )
                        }
                        item(key = "chat-swipe-right-action") {
                            SettingAction(
                                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                tone = TelegramTileTone.Green,
                                title = strings.chatSwipeRightAction + " · " +
                                    chatSwipeActionLabel(
                                        strings,
                                        container.appearance.chatSwipeRightAction,
                                    ),
                                description = strings.chatSwipeRightActionDescription,
                                onClick = { chatSwipeRightActionOpen = true },
                            )
                        }
                        item(key = "chat-swipe-left-action") {
                            SettingAction(
                                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                tone = TelegramTileTone.Green,
                                title = strings.chatSwipeLeftAction + " · " +
                                    chatSwipeActionLabel(
                                        strings,
                                        container.appearance.chatSwipeLeftAction,
                                    ),
                                description = strings.chatSwipeLeftActionDescription,
                                onClick = { chatSwipeLeftActionOpen = true },
                            )
                        }
                        item(key = "swipe-to-reply") {
                            SettingSwitch(
                                icon = Icons.AutoMirrored.Filled.Reply,
                                tone = TelegramTileTone.Green,
                                title = strings.swipeToReply,
                                description = strings.swipeToReplyDescription,
                                checked = container.appearance.swipeToReply,
                                onCheckedChange = {
                                    container.appearance.updateSwipeToReply(it)
                                },
                            )
                        }
                        item(key = "swipe-right-action") {
                            SettingAction(
                                icon = Icons.Filled.Swipe,
                                tone = TelegramTileTone.Green,
                                title = strings.swipeRightAction + " · " + gestureActionLabel(
                                    strings,
                                    container.appearance.swipeRightAction,
                                ),
                                description = strings.swipeRightActionDescription,
                                onClick = { swipeRightActionOpen = true },
                            )
                        }
                        item(key = "swipe-left-action") {
                            SettingAction(
                                icon = Icons.Filled.Swipe,
                                tone = TelegramTileTone.Green,
                                title = strings.swipeLeftAction + " · " + gestureActionLabel(
                                    strings,
                                    container.appearance.swipeLeftAction,
                                ),
                                description = strings.swipeLeftActionDescription,
                                onClick = { swipeLeftActionOpen = true },
                            )
                        }
                        item(key = "double-tap-to-reply") {
                            SettingSwitch(
                                icon = Icons.Filled.TouchApp,
                                tone = TelegramTileTone.Green,
                                title = strings.doubleTapToReply,
                                description = strings.doubleTapToReplyDescription,
                                checked = container.appearance.doubleTapToReply,
                                onCheckedChange = {
                                    container.appearance.updateDoubleTapToReply(it)
                                },
                            )
                        }
                        item(key = "double-tap-action") {
                            SettingAction(
                                icon = Icons.Filled.TouchApp,
                                tone = TelegramTileTone.Green,
                                title = strings.doubleTapAction + " · " + gestureActionLabel(
                                    strings,
                                    container.appearance.doubleTapAction,
                                ),
                                description = strings.doubleTapActionDescription,
                                onClick = { doubleTapActionOpen = true },
                            )
                        }
                        item(key = "show-message-reactions") {
                            SettingSwitch(
                                icon = Icons.Filled.EmojiEmotions,
                                tone = TelegramTileTone.Green,
                                title = strings.showMessageReactions,
                                description = strings.showMessageReactionsDescription,
                                checked = container.appearance.showMessageReactions,
                                onCheckedChange = {
                                    container.appearance.updateShowMessageReactions(it)
                                },
                            )
                        }
                        item(key = "reduced-stickers") {
                            SettingSwitch(
                                icon = Icons.Filled.StickyNote2,
                                tone = TelegramTileTone.Green,
                                title = strings.reducedStickers,
                                description = strings.reducedStickersDescription,
                                checked = container.appearance.reducedStickers,
                                onCheckedChange = {
                                    container.appearance.updateReducedStickers(it)
                                },
                            )
                        }
                        item(key = "translation") {
                            val translation = container.translationSettings
                            val modeLabel = when (translation.mode) {
                                TranslationMode.SERVER -> strings.translationModeServer
                                TranslationMode.OFFLINE -> strings.translationModeOffline
                                TranslationMode.AUTO -> strings.translationModeAuto
                            }
                            val targetLabel = TranslationLanguages.displayName(
                                TranslationPolicy.effectiveTarget(
                                    translation.targetTag,
                                    Locale.getDefault().toLanguageTag(),
                                ),
                            )
                            SettingAction(
                                icon = Icons.Filled.Language,
                                tone = TelegramTileTone.Green,
                                title = strings.translationSettings,
                                description = "$modeLabel · $targetLabel",
                                divider = false,
                                onClick = onOpenTranslation,
                            )
                        }
                    }

                    SettingsPage.GHOST -> {
                        item(key = "ghost-intro") {
                            TelegramSettingsRow(
                                title = strings.noBackgroundService,
                                subtitle = strings.noBackgroundServiceDescription,
                                icon = Icons.Filled.Info,
                                tone = TelegramTileTone.Green,
                            )
                        }

                        item(key = "ghost-flags-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.ghostFlags)
                        }
                        item(key = "ghost-online") {
                            SettingSwitch(
                                icon = Icons.Filled.VisibilityOff,
                                title = strings.hideOnlineStatus,
                                description = strings.hideOnlineStatusDescription,
                                checked = ghost.hideOnlineStatus,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        container.ghostRepository.update(
                                            GhostSettingsPatch(hideOnlineStatus = value),
                                        )
                                    }
                                },
                            )
                        }
                        item(key = "ghost-typing") {
                            SettingSwitch(
                                icon = Icons.Filled.Edit,
                                title = strings.hideTyping,
                                description = strings.hideTypingDescription,
                                checked = ghost.hideTyping,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        container.ghostRepository.update(
                                            GhostSettingsPatch(hideTyping = value),
                                        )
                                    }
                                },
                            )
                        }
                        item(key = "ghost-reads") {
                            SettingSwitch(
                                icon = Icons.Filled.Check,
                                title = strings.hideReadReceipts,
                                description = strings.hideReadReceiptsDescription,
                                checked = ghost.hideReadReceipts,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        container.ghostRepository.update(
                                            GhostSettingsPatch(hideReadReceipts = value),
                                        )
                                    }
                                },
                            )
                        }
                        item(key = "ghost-mark-read-after-send") {
                            SettingSwitch(
                                icon = Icons.Filled.Check,
                                title = strings.markReadAfterSend,
                                description = strings.markReadAfterSendDescription,
                                checked = ghost.markReadAfterSend,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        container.ghostRepository.update(
                                            GhostSettingsPatch(markReadAfterSend = value),
                                        )
                                    }
                                },
                            )
                        }
                        item(key = "ghost-stories") {
                            SettingSwitch(
                                icon = Icons.Filled.VisibilityOff,
                                title = strings.hideStoryViews,
                                description = strings.hideStoryViewsDescription,
                                checked = ghost.hideStoryViews,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        container.ghostRepository.update(
                                            GhostSettingsPatch(hideStoryViews = value),
                                        )
                                    }
                                },
                            )
                        }

                        item(key = "protocol-note") {
                            Text(
                                strings.protocolLimits,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 8.dp,
                                        bottom = 12.dp,
                                    ),
                            )
                        }

                        item(key = "ghost-history-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.ghostHistory)
                        }
                        item(key = "anti-recall") {
                            SettingSwitch(
                                icon = Icons.Filled.Delete,
                                title = strings.keepDeletedMessages,
                                description = strings.keepDeletedMessagesDescription,
                                checked = antiRecall,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        container.ghostRepository.setAntiRecall(value)
                                    }
                                },
                            )
                        }
                        if (antiRecall) {
                            item(key = "anti-recall-retention") {
                                SettingAction(
                                    icon = Icons.Filled.History,
                                    title = strings.antiRecallRetention,
                                    description = if (retentionDays == 0) {
                                        strings.antiRecallRetentionUnlimited
                                    } else {
                                        String.format(
                                            strings.antiRecallRetentionDays,
                                            retentionDays,
                                        )
                                    },
                                    onClick = { retentionDialogOpen = true },
                                )
                                if (retentionDialogOpen) {
                                    androidx.compose.material3.AlertDialog(
                                        onDismissRequest = { retentionDialogOpen = false },
                                        title = { Text(strings.antiRecallRetention) },
                                        text = {
                                            Column {
                                                listOf(
                                                    strings.antiRecallRetentionUnlimited to 0,
                                                    String.format(
                                                        strings.antiRecallRetentionDays,
                                                        7,
                                                    ) to 7,
                                                    String.format(
                                                        strings.antiRecallRetentionDays,
                                                        30,
                                                    ) to 30,
                                                    String.format(
                                                        strings.antiRecallRetentionDays,
                                                        90,
                                                    ) to 90,
                                                ).forEach { (label, days) ->
                                                    androidx.compose.material3.TextButton(
                                                        onClick = {
                                                            retentionDialogOpen = false
                                                            scope.launch {
                                                                container.ghostRepository
                                                                    .setRetention(days)
                                                            }
                                                        },
                                                    ) { Text(label) }
                                                }
                                            }
                                        },
                                        confirmButton = {
                                            androidx.compose.material3.TextButton(
                                                onClick = { retentionDialogOpen = false },
                                            ) { Text(strings.cancel) }
                                        },
                                    )
                                }
                            }
                        }
                        item(key = "deleted-viewer") {
                            SettingAction(
                                icon = Icons.Filled.Delete,
                                title = strings.deletedMessages,
                                description = strings.deletedMessagesDescription,
                                onClick = onOpenDeleted,
                            )
                        }
                        item(key = "filters") {
                            SettingAction(
                                icon = Icons.Filled.FilterList,
                                title = strings.messageFilters,
                                description = strings.messageFiltersDescription,
                                onClick = {
                                    scope.launch {
                                        filtersText =
                                            container.messageRepository.filters().orEmpty()
                                        filtersOpen = true
                                    }
                                },
                            )
                        }
                        item(key = "filters-in-chats") {
                            SettingSwitch(
                                icon = Icons.Filled.FilterList,
                                title = strings.filtersInChats,
                                description = strings.filtersInChatsDescription,
                                checked = filterInChats,
                                onCheckedChange = { value ->
                                    filterInChats = value
                                    scope.launch {
                                        container.messageRepository.saveSetting(
                                            com.ayurust.feature.chats.FILTER_IN_CHATS_KEY,
                                            if (value) "true" else "false",
                                        )
                                    }
                                },
                            )
                        }
                        item(key = "filters-chats") {
                            SettingAction(
                                icon = Icons.Filled.FilterList,
                                title = strings.filtersChats,
                                description = if (filterChatIds.isBlank()) {
                                    strings.filtersChatsAll
                                } else {
                                    filterChatIds
                                },
                                onClick = {
                                    filtersChatsDraft = filterChatIds
                                    filtersChatsOpen = true
                                },
                            )
                            if (filtersChatsOpen) {
                                androidx.compose.material3.AlertDialog(
                                    onDismissRequest = { filtersChatsOpen = false },
                                    title = { Text(strings.filtersChats) },
                                    text = {
                                        Column {
                                            Text(
                                                strings.filtersChatsHint,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            androidx.compose.material3.OutlinedTextField(
                                                value = filtersChatsDraft,
                                                onValueChange = { filtersChatsDraft = it },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    },
                                    confirmButton = {
                                        androidx.compose.material3.TextButton(
                                            onClick = {
                                                val cleaned = filtersChatsDraft.trim()
                                                filterChatIds = cleaned
                                                filtersChatsOpen = false
                                                scope.launch {
                                                    container.messageRepository.saveSetting(
                                                        com.ayurust.feature.chats
                                                            .FILTER_CHATS_KEY,
                                                        cleaned,
                                                    )
                                                }
                                            },
                                        ) { Text(strings.save) }
                                    },
                                    dismissButton = {
                                        androidx.compose.material3.TextButton(
                                            onClick = { filtersChatsOpen = false },
                                        ) { Text(strings.cancel) }
                                    },
                                )
                            }
                        }

                        item(key = "audit-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.ghostActivityLog) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            container.ghostRepository.clearAudit()
                                        }
                                    },
                                ) { Text(strings.clear) }
                            }
                        }

                        if (audit.isEmpty()) {
                            item(key = "audit-empty") {
                                Text(
                                    strings.auditEmpty,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surface)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = audit.asReversed(),
                                key = { index, entry ->
                                    "$index-${entry.atUnixMs}-${entry.method}"
                                },
                            ) { _, entry ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surface)
                                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                                ) {
                                    Text(
                                        "${formatMessageTime(entry.atUnixMs / 1000)}  " +
                                            "${entry.method}  " +
                                            if (entry.suppressed) {
                                                strings.suppressed
                                            } else {
                                                strings.allowed
                                            },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (entry.suppressed) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    entry.reason?.let { reason ->
                                        Text(
                                            reason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    HorizontalDivider(
                                        Modifier.padding(top = 4.dp),
                                        thickness = 0.5.dp,
                                    )
                                }
                            }
                        }
                    }

                    SettingsPage.PLUGINS -> {
                        item(key = "plugins-header") {
                            TelegramSectionHeader(strings.plugins)
                        }
                        item(key = "plugins") {
                            SettingAction(
                                icon = Icons.Filled.Extension,
                                tone = TelegramTileTone.Green,
                                title = strings.managePlugins,
                                description = strings.settingsPluginsDescription,
                                onClick = onOpenPlugins,
                                divider = false,
                            )
                        }
                    }

                    SettingsPage.DATA -> {
                        item(key = "backup-header") {
                            TelegramSectionHeader(strings.settingsBackupRestore)
                        }
                        item(key = "backup-settings") {
                            SettingAction(
                                icon = Icons.Filled.Backup,
                                tone = TelegramTileTone.Green,
                                title = strings.backupSettings,
                                description = strings.backupSettingsDescription,
                                onClick = {
                                    runCatching {
                                        val file = java.io.File(
                                            java.io.File(container.appContext.cacheDir, "media"),
                                            "ayu-settings.json",
                                        )
                                        file.parentFile?.mkdirs()
                                        file.writeText(
                                            com.ayurust.app.SettingsBackup.export(
                                                container.appContext,
                                            ),
                                        )
                                        val uri = androidx.core.content.FileProvider.getUriForFile(
                                            container.appContext,
                                            "${container.appContext.packageName}.files",
                                            file,
                                        )
                                        val send = android.content.Intent(
                                            android.content.Intent.ACTION_SEND,
                                        ).apply {
                                            type = "application/json"
                                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                            addFlags(
                                                android.content.Intent
                                                    .FLAG_GRANT_READ_URI_PERMISSION,
                                            )
                                        }
                                        container.appContext.startActivity(
                                            android.content.Intent.createChooser(
                                                send,
                                                strings.backupSettings,
                                            ).addFlags(
                                                android.content.Intent.FLAG_ACTIVITY_NEW_TASK,
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                        item(key = "backup-save") {
                            SettingAction(
                                icon = Icons.Filled.Save,
                                tone = TelegramTileTone.Green,
                                title = strings.backupSave,
                                description = when {
                                    backupSaveBusy -> strings.backupSaveInProgress
                                    else -> backupSaveNotice
                                        ?: strings.backupSaveDescription
                                },
                                enabled = !backupSaveBusy,
                                onClick = {
                                    backupSaveLauncher.launch("ayurust-settings.json")
                                },
                            )
                        }
                        item(key = "restore-settings") {
                            SettingAction(
                                icon = Icons.Filled.Restore,
                                tone = TelegramTileTone.Green,
                                title = strings.restoreSettings,
                                description = if (restoreBusy) {
                                    strings.restoreInProgress
                                } else {
                                    restoreNotice ?: strings.restoreSettingsDescription
                                },
                                enabled = !restoreBusy,
                                onClick = { restoreLauncher.launch("application/json") },
                                divider = false,
                            )
                        }

                        item(key = "cache-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.mediaCache)
                        }
                        item(key = "media-cache") {
                            val quotaBytes =
                                com.ayurust.data.cache.MediaCache.quotaBytes(cacheQuotaMb)
                            val quotaLabel = if (quotaBytes <= 0L) {
                                strings.mediaCacheUnlimited
                            } else {
                                "${strings.mediaCacheLimit}: ${formatByteSize(quotaBytes)}"
                            }
                            SettingAction(
                                icon = Icons.Filled.Storage,
                                tone = TelegramTileTone.Green,
                                title = "${strings.mediaCache} · ${formatByteSize(mediaBytes)}",
                                description = cacheNotice ?: quotaLabel,
                                onClick = { cacheDialogOpen = true },
                                divider = true,
                            )
                        }
                        item(key = "storage-and-cache") {
                            TelegramSettingsRow(
                                title = strings.storageTitle,
                                subtitle = strings.storageSummary,
                                icon = Icons.Filled.Storage,
                                onClick = onOpenStorage,
                                divider = true,
                            )
                        }
                        item(key = "downloads") {
                            TelegramSettingsRow(
                                title = strings.downloads,
                                subtitle = strings.downloadsDescription,
                                icon = Icons.Filled.Download,
                                onClick = onOpenDownloads,
                                divider = false,
                            )
                        }

                        item(key = "diag-header") {
                            TelegramSectionGap()
                            TelegramSectionHeader(strings.diagnostics)
                        }
                        item(key = "diag") {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                DiagRow(strings.core, bridgeStatus.display(strings))
                                DiagRow(strings.startupPhase, startup.phase.name)
                                DiagRow(strings.lifecycle, lifecycle?.name ?: "—")
                                DiagRow(strings.schemaVersion, stats?.schemaVersion?.toString() ?: "—")
                                DiagRow(strings.chats, stats?.chats?.toString() ?: "—")
                                DiagRow(strings.messages, stats?.messages?.toString() ?: "—")
                                DiagRow(strings.databaseSize, stats?.databaseBytes?.let(::formatByteSize) ?: "—")
                                DiagRow(
                                    strings.dialogSyncServer,
                                    dialogSync.serverCount?.toString() ?: "—",
                                )
                                DiagRow(
                                    strings.dialogSyncLocal,
                                    dialogSync.sqliteCount?.toString() ?: "—",
                                )
                                DiagRow(
                                    strings.dialogSyncFolders,
                                    dialogSync.folderCount?.toString() ?: "—",
                                )
                                DiagRow(strings.dialogSyncPages, dialogSync.pages.toString())
                                DiagRow(strings.dialogSyncState, dialogSync.state.name)
                                DiagRow(strings.dialogSyncLast, dialogSyncLast)
                                dialogSync.lastError?.let { error ->
                                    DiagRow(strings.dialogSyncError, error)
                                }
                                checkResult?.let { DiagRow(strings.quickCheck, it) }
                            }
                        }
                        item(key = "diag-actions") {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    modifier = Modifier.weight(1f),
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            val bridge = container.bridgeProvider.bridge
                                            checkResult = if (bridge == null) {
                                                strings.rustCoreUnavailable
                                            } else {
                                                runCatching { bridge.quickCheck() }.fold(
                                                    onSuccess = { ok ->
                                                        if (ok) {
                                                            strings.ok
                                                        } else {
                                                            strings.integrityCheckFailed
                                                        }
                                                    },
                                                    onFailure = { error ->
                                                        strings.errorWithMessage.format(
                                                            error.message,
                                                        )
                                                    },
                                                )
                                            }
                                            busy = false
                                        }
                                    },
                                ) { Text(strings.sqliteCheck) }
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                container.bridgeProvider.bridge?.maintenance()
                                            }
                                            checkResult = strings.pragmaOptimizeDone
                                            busy = false
                                        }
                                    },
                                ) { Text(strings.maintenance) }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (showUpdate) {
        AlertDialog(
            onDismissRequest = { showUpdate = false },
            title = { Text(strings.updates) },
            text = {
                Column {
                    when {
                        updateEditingUrl -> {
                            androidx.compose.material3.OutlinedTextField(
                                value = updateUrlDraft,
                                onValueChange = { updateUrlDraft = it },
                                label = { Text(strings.updateUrl) },
                                placeholder = { Text(strings.updateUrlHint) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row {
                                TextButton(onClick = { updateEditingUrl = false }) {
                                    Text(strings.cancel)
                                }
                                TextButton(
                                    enabled = updateUrlDraft.isNotBlank(),
                                    onClick = {
                                        container.updates.manifestUrl = updateUrlDraft
                                        updateEditingUrl = false
                                        checkForUpdates()
                                    },
                                ) { Text(strings.save) }
                            }
                        }
                        updateChecking -> {
                            CircularProgressIndicator(Modifier.size(24.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(strings.updateChecking)
                        }
                        updateProgress != null -> {
                            val progress = updateProgress ?: 0
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("$progress%")
                        }
                        updateCurrent -> Text(strings.upToDateLabel)
                        updateInfo != null -> {
                            val info = updateInfo
                            Text(String.format(strings.updateAvailable, info?.versionName ?: ""))
                            if (!info?.notes.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(info?.notes ?: "", style = MaterialTheme.typography.bodySmall)
                            }
                            updateError?.let { message ->
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    message,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row {
                                TextButton(onClick = { updateEditingUrl = true }) {
                                    Text(strings.updateServer)
                                }
                                TextButton(
                                    onClick = {
                                        val target = updateInfo ?: return@TextButton
                                        updateProgress = 0
                                        scope.launch {
                                            container.updates.download(target) { percent ->
                                                mainHandler.post { updateProgress = percent }
                                            }
                                                .onSuccess { file ->
                                                    updateProgress = null
                                                    if (!container.updates.install(file)) {
                                                        updateError = strings.installPermission
                                                    }
                                                }
                                                .onFailure { failure ->
                                                    updateProgress = null
                                                    updateError = failure.message
                                                }
                                        }
                                    },
                                ) { Text(strings.downloadAndInstall) }
                            }
                        }
                        updateError != null -> {
                            Text(
                                updateError ?: "",
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { checkForUpdates() }) {
                                Text(strings.checkForUpdates)
                            }
                        }
                        else -> Text(strings.updateIdle)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showUpdate = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showLanguage) {
        val current = container.language.language.collectAsState().value
        val options = listOf(
            null to strings.languageSystem,
            "en" to strings.languageEnglish,
            "ru" to strings.languageRussian,
        )
        AlertDialog(
            onDismissRequest = { showLanguage = false },
            title = { Text(strings.language) },
            text = {
                Column {
                    options.forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    container.language.set(value)
                                    showLanguage = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = current == value, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguage = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showBlocked) {
        AlertDialog(
            onDismissRequest = { showBlocked = false },
            title = { Text(strings.blockedUsers) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        blockedBusy -> CircularProgressIndicator(Modifier.size(24.dp))
                        blockedUsers.isEmpty() -> Text(strings.blockedEmpty)
                        else -> blockedUsers.forEach { user ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(user.name, Modifier.weight(1f))
                                TextButton(
                                    enabled = !blockedBusy,
                                    onClick = {
                                        scope.launch {
                                            blockedBusy = true
                                            container.telegramRepository
                                                .setBlocked(user.userId, false)
                                                .onSuccess {
                                                    blockedUsers = blockedUsers.filterNot {
                                                        it.userId == user.userId
                                                    }
                                                }
                                            blockedBusy = false
                                        }
                                    },
                                ) { Text(strings.unblockUser) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBlocked = false }) { Text(strings.cancel) }
            },
        )
    }

    privacyDialog?.let { key ->
        val labels = listOf(
            PrivacyValue.EVERYBODY to strings.privacyEverybody,
            PrivacyValue.CONTACTS to strings.privacyContacts,
            PrivacyValue.NOBODY to strings.privacyNobody,
        )
        AlertDialog(
            onDismissRequest = { privacyDialog = null },
            title = { Text(strings.privacy) },
            text = {
                Column {
                    labels.forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    privacyDialog = null
                                    scope.launch {
                                        container.telegramRepository
                                            .setPrivacy(key, value)
                                            .onSuccess {
                                                privacyValues = privacyValues + (key to value)
                                            }
                                    }
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = privacyValues[key] == value,
                                onClick = null,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { privacyDialog = null }) { Text(strings.cancel) }
            },
        )
    }

    if (showSessions) {
        AlertDialog(
            onDismissRequest = { showSessions = false },
            title = { Text(strings.sessions) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        sessionsBusy -> CircularProgressIndicator(Modifier.size(24.dp))
                        sessionsError -> Text(strings.actionFailed)
                        sessions.isEmpty() -> Text(strings.sessionsEmpty)
                        else -> sessions.forEach { session ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = session.device.ifBlank { strings.session } +
                                            if (session.current) " · ${strings.sessionCurrent}" else "",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = listOf(session.platform, session.ip)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!session.current) {
                                    TextButton(
                                        enabled = !sessionsBusy,
                                        onClick = {
                                            scope.launch {
                                                sessionsBusy = true
                                                container.telegramRepository
                                                    .terminateSession(session.hash)
                                                    .onSuccess {
                                                        sessions = sessions.filterNot {
                                                            it.hash == session.hash
                                                        }
                                                    }
                                                    .onFailure { sessionsError = true }
                                                sessionsBusy = false
                                            }
                                        },
                                    ) { Text(strings.sessionTerminate) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSessions = false }) { Text(strings.cancel) }
            },
        )
    }

    quietHourTarget?.let { target ->
        val current = if (target == QuietHourTarget.START) quietStartHour else quietEndHour
        AlertDialog(
            onDismissRequest = { quietHourTarget = null },
            title = {
                Text(
                    if (target == QuietHourTarget.START) {
                        strings.quietHoursStart
                    } else {
                        strings.quietHoursEnd
                    },
                )
            },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    (listOf<Int?>(null) + (0..23).toList()).forEach { hour ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = current == hour,
                                    role = Role.RadioButton,
                                    onClick = {
                                        scope.launch {
                                            if (target == QuietHourTarget.START) {
                                                container.chatNotifications.setQuietStart(hour)
                                                quietStartHour = hour
                                            } else {
                                                container.chatNotifications.setQuietEnd(hour)
                                                quietEndHour = hour
                                            }
                                            quietHourTarget = null
                                        }
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = current == hour, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                hour?.let { String.format(Locale.ROOT, "%02d:00", it) }
                                    ?: strings.quietHoursOff,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { quietHourTarget = null }) { Text(strings.cancel) }
            },
        )
    }

    if (lockOpen) {
        val enabled = container.appLock.isEnabled
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { lockOpen = false },
            title = { Text(if (enabled) strings.turnOffAppLock else strings.setAppLockPin) },
            text = {
                Column {
                    Text(
                        if (enabled) {
                            strings.enterCurrentPin
                        } else {
                            strings.choosePinDescription
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = lockPin,
                        onValueChange = { lockPin = it.filter(Char::isDigit).take(8) },
                        label = { Text(strings.pinCode) },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                        ),
                        visualTransformation =
                            androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    )
                    if (!enabled) {
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.material3.OutlinedTextField(
                            value = lockConfirm,
                            onValueChange = { lockConfirm = it.filter(Char::isDigit).take(8) },
                            label = { Text(strings.repeatPin) },
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                            ),
                            visualTransformation =
                                androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        )
                    }
                    lockError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        if (lockBusy) return@TextButton
                        if (enabled) {
                            lockBusy = true
                            val token = container.generation
                            scope.launch {
                                try {
                                    val result = container.appLock.verify(lockPin)
                                    if (!container.isCurrent(token)) return@launch
                                    when (result) {
                                        is com.ayurust.app.security.AppLock.PinResult.Success -> {
                                            container.appLock.disable()
                                            lockOpen = false
                                        }

                                        is com.ayurust.app.security.AppLock.PinResult.Wrong -> {
                                            lockError = if (result.remainingMillis > 0L) {
                                                formatPinLockout(strings, result.remainingMillis)
                                            } else {
                                                strings.wrongPin
                                            }
                                        }

                                        is com.ayurust.app.security.AppLock.PinResult.Locked -> {
                                            lockError =
                                                formatPinLockout(strings, result.remainingMillis)
                                        }
                                    }
                                } finally {
                                    if (container.isCurrent(token)) lockBusy = false
                                }
                            }
                        } else if (lockPin.length < 4) {
                            lockError = strings.pinTooShort
                        } else if (lockPin != lockConfirm) {
                            lockError = strings.pinsDoNotMatch
                        } else {
                            val token = container.generation
                            val pin = lockPin
                            lockBusy = true
                            scope.launch {
                                try {
                                    container.appLock.setPin(pin)
                                    if (container.isCurrent(token)) lockOpen = false
                                } finally {
                                    if (container.isCurrent(token)) lockBusy = false
                                }
                            }
                        }
                    },
                ) { Text(if (enabled) strings.turnOff else strings.save) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { lockOpen = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }
    if (filtersOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { filtersOpen = false },
            title = { Text(strings.messageFilters) },
            text = {
                Column {
                    Text(
                        strings.filtersDialogDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = filtersText,
                        onValueChange = { filtersText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 5,
                        maxLines = 10,
                        placeholder = { Text(strings.filtersPlaceholder) },
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        scope.launch {
                            container.messageRepository.saveFilters(filtersText)
                            filtersOpen = false
                        }
                    },
                ) { Text(strings.save) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { filtersOpen = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }
    if (textSizeOpen) {
        val current = container.appearance.textScale
        val percentLocale = if (strings === com.ayurust.ui.strings.RussianStrings) {
            Locale.forLanguageTag("ru")
        } else {
            Locale.ENGLISH
        }
        val percentFormat = remember(percentLocale) {
            java.text.NumberFormat.getPercentInstance(percentLocale)
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { textSizeOpen = false },
            title = { Text(strings.textSize) },
            text = {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    Text(
                        strings.textSizeDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    TextScaleValues.forEach { value ->
                        val selected = abs(current - value) < 0.01f
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        container.appearance.updateTextScale(value)
                                        textSizeOpen = false
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                textScaleLabel(strings, value) + " · " +
                                    percentFormat.format(value),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { textSizeOpen = false }) {
                    Text(strings.close)
                }
            },
        )
    }
    if (resetThemeDisplayOpen) {
        val stringsValue = strings
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { resetThemeDisplayOpen = false },
            title = { Text(stringsValue.resetThemeDisplay) },
            text = { Text(stringsValue.resetThemeDisplayDialog) },
            confirmButton = {
                TextButton(
                    onClick = {
                        container.appearance.resetThemeAndDisplay()
                        resetThemeDisplayOpen = false
                    },
                ) {
                    Text(stringsValue.reset)
                }
            },
            dismissButton = {
                TextButton(onClick = { resetThemeDisplayOpen = false }) {
                    Text(stringsValue.cancel)
                }
            },
        )
    }
    if (cacheDialogOpen) {
        val stringsValue = strings
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { cacheDialogOpen = false },
            title = { Text(stringsValue.mediaCache) },
            text = {
                Column {
                    Text(
                        stringsValue.mediaCacheUsage.format(
                            formatByteSize(mediaBytes),
                            if (cacheQuotaMb <= 0L) {
                                stringsValue.mediaCacheUnlimited
                            } else {
                                formatByteSize(
                                    com.ayurust.data.cache.MediaCache.quotaBytes(cacheQuotaMb),
                                )
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    com.ayurust.data.cache.MediaCache.QUOTA_OPTIONS_MB.forEach { option ->
                        val selected = cacheQuotaMb == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        cacheQuotaMb = option
                                        mediaCacheSettings.quotaMb = option
                                        scope.launch {
                                            val quota = com.ayurust.data.cache.MediaCache
                                                .quotaBytes(option)
                                            if (quota > 0L) {
                                                kotlinx.coroutines.withContext(
                                                    kotlinx.coroutines.Dispatchers.IO,
                                                ) {
                                                    runCatching {
                                                        com.ayurust.data.cache.MediaCache.evict(
                                                            java.io.File(
                                                                container.appContext.cacheDir,
                                                                "media",
                                                            ),
                                                            quota,
                                                        )
                                                    }
                                                }
                                            }
                                            mediaBytes = runCatching {
                                                container.cacheRepository.mediaBytes()
                                            }.getOrDefault(0L)
                                        }
                                        cacheDialogOpen = false
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (option <= 0L) {
                                    stringsValue.mediaCacheUnlimited
                                } else {
                                    formatByteSize(
                                        com.ayurust.data.cache.MediaCache.quotaBytes(option),
                                    )
                                },
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = {
                            scope.launch {
                                val freed = runCatching { container.cacheRepository.clearMedia() }
                                    .getOrDefault(0L)
                                mediaBytes = runCatching { container.cacheRepository.mediaBytes() }
                                    .getOrDefault(0L)
                                cacheNotice = stringsValue.cacheCleared.format(
                                    formatByteSize(freed),
                                )
                            }
                        },
                    ) { Text(stringsValue.clear) }
                }
            },
            confirmButton = {
                TextButton(onClick = { cacheDialogOpen = false }) {
                    Text(stringsValue.cancel)
                }
            },
        )
    }
    if (customFontDialogOpen) {
        val activeName = container.appearance.activeCustomFontName
        AlertDialog(
            onDismissRequest = { customFontDialogOpen = false },
            title = { Text(strings.customFont) },
            text = {
                Column {
                    Text(
                        String.format(
                            strings.customFontCurrent,
                            activeName ?: strings.customFontSystem,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        strings.customFontDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        customFontDialogOpen = false
                        customFontLauncher.launch(
                            arrayOf("font/*", "application/octet-stream", "*/*"),
                        )
                    },
                ) {
                    Text(strings.customFontPick)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        customFontDialogOpen = false
                        if (activeName != null) container.appearance.clearCustomFont()
                    },
                ) {
                    Text(if (activeName != null) strings.reset else strings.close)
                }
            },
        )
    }
    if (themeDialogOpen) {
        val options = listOf(
            Appearance.Mode.SYSTEM to strings.themeSystem,
            Appearance.Mode.LIGHT to strings.themeLight,
            Appearance.Mode.DARK to strings.themeDark,
        )
        AlertDialog(
            onDismissRequest = { themeDialogOpen = false },
            title = { Text(strings.theme) },
            text = {
                Column {
                    options.forEach { (mode, label) ->
                        val selected = container.appearance.mode == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        container.appearance.updateMode(mode)
                                        themeDialogOpen = false
                                    },
                                )
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { themeDialogOpen = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }
    if (accentDialogOpen) {
        val stringsValue = strings
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { accentDialogOpen = false },
            title = { Text(stringsValue.accentColor) },
            text = {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    com.ayurust.ui.theme.AyuAccent.entries.forEach { option ->
                        val selected = container.appearance.accent == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        container.appearance.updateAccent(option)
                                        accentDialogOpen = false
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .background(
                                        if (container.appearance.isDark(
                                                androidx.compose.foundation.isSystemInDarkTheme(),
                                            )
                                        ) {
                                            option.dark
                                        } else {
                                            option.light
                                        },
                                        androidx.compose.foundation.shape.CircleShape,
                                    ),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                accentLabel(stringsValue, option),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { accentDialogOpen = false }) {
                    Text(stringsValue.cancel)
                }
            },
        )
    }
    if (wallpaperDialogOpen) {
        val stringsValue = strings
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { wallpaperDialogOpen = false },
            title = { Text(stringsValue.chatWallpaper) },
            text = {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    com.ayurust.ui.components.WallpaperStyle.entries.forEach { option ->
                        val selected = container.appearance.wallpaper == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        container.appearance.updateWallpaper(option)
                                        wallpaperDialogOpen = false
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Box(
                                Modifier
                                    .width(36.dp)
                                    .height(28.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .conversationWallpaper(option),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                wallpaperLabel(stringsValue, option),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { wallpaperDialogOpen = false }) {
                    Text(stringsValue.cancel)
                }
            },
        )
    }
    if (folderTabModeOpen) {
        val stringsValue = strings
        AlertDialog(
            onDismissRequest = { folderTabModeOpen = false },
            title = { Text(stringsValue.folderTabMode) },
            text = {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    FolderTabMode.entries.forEach { option ->
                        val selected = container.appearance.folderTabMode == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        container.appearance.updateFolderTabMode(option)
                                        folderTabModeOpen = false
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                folderTabModeLabel(stringsValue, option),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { folderTabModeOpen = false }) {
                    Text(stringsValue.cancel)
                }
            },
        )
    }
    if (doubleTapActionOpen) {
        GestureActionDialog(
            title = strings.doubleTapAction,
            options = listOf(
                GestureAction.NONE,
                GestureAction.REPLY,
                GestureAction.REACTION,
            ),
            selected = container.appearance.doubleTapAction,
            onSelect = {
                container.appearance.updateDoubleTapAction(it)
                doubleTapActionOpen = false
            },
            onDismiss = { doubleTapActionOpen = false },
        )
    }
    if (swipeRightActionOpen) {
        GestureActionDialog(
            title = strings.swipeRightAction,
            options = listOf(
                GestureAction.NONE,
                GestureAction.REPLY,
                GestureAction.PIN,
            ),
            selected = container.appearance.swipeRightAction,
            onSelect = {
                container.appearance.updateSwipeRightAction(it)
                swipeRightActionOpen = false
            },
            onDismiss = { swipeRightActionOpen = false },
        )
    }
    if (swipeLeftActionOpen) {
        GestureActionDialog(
            title = strings.swipeLeftAction,
            options = listOf(
                GestureAction.NONE,
                GestureAction.REPLY,
                GestureAction.PIN,
            ),
            selected = container.appearance.swipeLeftAction,
            onSelect = {
                container.appearance.updateSwipeLeftAction(it)
                swipeLeftActionOpen = false
            },
            onDismiss = { swipeLeftActionOpen = false },
        )
    }
    if (chatSwipeRightActionOpen) {
        ChatSwipeActionDialog(
            title = strings.chatSwipeRightAction,
            selected = container.appearance.chatSwipeRightAction,
            onSelect = {
                container.appearance.updateChatSwipeRightAction(it)
                chatSwipeRightActionOpen = false
            },
            onDismiss = { chatSwipeRightActionOpen = false },
        )
    }
    if (chatSwipeLeftActionOpen) {
        ChatSwipeActionDialog(
            title = strings.chatSwipeLeftAction,
            selected = container.appearance.chatSwipeLeftAction,
            onSelect = {
                container.appearance.updateChatSwipeLeftAction(it)
                chatSwipeLeftActionOpen = false
            },
            onDismiss = { chatSwipeLeftActionOpen = false },
        )
    }
    if (quickReactionsOpen) {
        QuickReactionEditorDialog(
            initial = container.appearance.quickReactions,
            onSave = {
                container.appearance.updateQuickReactions(it)
                quickReactionsOpen = false
            },
            onDismiss = { quickReactionsOpen = false },
        )
    }
    if (folderCounterModeOpen) {
        val stringsValue = strings
        AlertDialog(
            onDismissRequest = { folderCounterModeOpen = false },
            title = { Text(stringsValue.folderCounterMode) },
            text = {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    FolderCounterMode.entries.forEach { option ->
                        val selected = container.appearance.folderCounterMode == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        container.appearance.updateFolderCounterMode(option)
                                        folderCounterModeOpen = false
                                    },
                                )
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                folderCounterModeLabel(stringsValue, option),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { folderCounterModeOpen = false }) {
                    Text(stringsValue.cancel)
                }
            },
        )
    }
}

private fun SettingsPage.summary(strings: UiStrings): String = when (this) {
    SettingsPage.CATALOG -> ""
    SettingsPage.GENERAL -> strings.settingsGeneralDescription
    SettingsPage.APPEARANCE -> strings.settingsAppearanceSummary
    SettingsPage.CHATS -> strings.settingsChatsSummary
    SettingsPage.GHOST -> strings.settingsGhostSummary
    SettingsPage.PLUGINS -> strings.settingsPluginsSummary
    SettingsPage.DATA -> strings.settingsDataSummary
}

private fun SettingsPage.catalogIcon(): ImageVector = when (this) {
    SettingsPage.CATALOG,
    SettingsPage.GENERAL -> Icons.Filled.Settings
    SettingsPage.APPEARANCE -> Icons.Filled.Palette
    SettingsPage.CHATS -> Icons.Filled.Swipe
    SettingsPage.GHOST -> Icons.Filled.VisibilityOff
    SettingsPage.PLUGINS -> Icons.Filled.Extension
    SettingsPage.DATA -> Icons.Filled.Storage
}

private fun SettingsPage.catalogTone(): TelegramTileTone = when (this) {
    SettingsPage.CATALOG,
    SettingsPage.GENERAL,
    SettingsPage.DATA -> TelegramTileTone.Blue
    SettingsPage.APPEARANCE,
    SettingsPage.PLUGINS -> TelegramTileTone.Green
    SettingsPage.CHATS -> TelegramTileTone.Blue
    SettingsPage.GHOST -> TelegramTileTone.Coral
}

private fun fontLabel(strings: UiStrings, appearance: Appearance): String =
    appearance.activeCustomFontName ?: strings.customFontSystem

private fun accentLabel(strings: UiStrings, accent: com.ayurust.ui.theme.AyuAccent): String =
    when (accent) {
        com.ayurust.ui.theme.AyuAccent.BLUE -> strings.accentBlue
        com.ayurust.ui.theme.AyuAccent.GREEN -> strings.accentGreen
        com.ayurust.ui.theme.AyuAccent.PURPLE -> strings.accentPurple
        com.ayurust.ui.theme.AyuAccent.ORANGE -> strings.accentOrange
        com.ayurust.ui.theme.AyuAccent.PINK -> strings.accentPink
        com.ayurust.ui.theme.AyuAccent.RED -> strings.accentRed
        com.ayurust.ui.theme.AyuAccent.TEAL -> strings.accentTeal
    }

private fun wallpaperLabel(
    strings: UiStrings,
    style: com.ayurust.ui.components.WallpaperStyle,
): String = when (style) {
    com.ayurust.ui.components.WallpaperStyle.PATTERN -> strings.wallpaperPattern
    com.ayurust.ui.components.WallpaperStyle.PLAIN -> strings.wallpaperPlain
    com.ayurust.ui.components.WallpaperStyle.SUNSET -> strings.wallpaperSunset
    com.ayurust.ui.components.WallpaperStyle.FOREST -> strings.wallpaperForest
    com.ayurust.ui.components.WallpaperStyle.OCEAN -> strings.wallpaperOcean
    com.ayurust.ui.components.WallpaperStyle.MONO -> strings.wallpaperMono
}

private fun folderTabModeLabel(strings: UiStrings, mode: FolderTabMode): String = when (mode) {
    FolderTabMode.ICONS -> strings.folderTabIcons
    FolderTabMode.TITLES -> strings.folderTabTitles
    FolderTabMode.ICONS_AND_TITLES -> strings.folderTabIconsAndTitles
}

private fun folderCounterModeLabel(strings: UiStrings, mode: FolderCounterMode): String = when (mode) {
    FolderCounterMode.ALL_UNREAD -> strings.folderCounterAll
    FolderCounterMode.UNMUTED_ONLY -> strings.folderCounterUnmuted
    FolderCounterMode.HIDDEN -> strings.folderCounterHidden
}

private fun gestureActionLabel(strings: UiStrings, action: GestureAction): String = when (action) {
    GestureAction.NONE -> strings.gestureActionNone
    GestureAction.REPLY -> strings.reply
    GestureAction.REACTION -> strings.gestureActionReact
    GestureAction.PIN -> strings.pin
}

private fun chatSwipeActionLabel(strings: UiStrings, action: ChatSwipeAction): String =
    when (action) {
        ChatSwipeAction.NONE -> strings.chatSwipeActionNone
        ChatSwipeAction.ARCHIVE -> strings.chatSwipeActionArchive
        ChatSwipeAction.MUTE -> strings.chatSwipeActionMute
        ChatSwipeAction.PIN -> strings.pin
        ChatSwipeAction.DELETE -> strings.chatSwipeActionDelete
    }

@Composable
private fun ChatSwipeActionDialog(
    title: String,
    selected: ChatSwipeAction,
    onSelect: (ChatSwipeAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .selectableGroup(),
            ) {
                ChatSwipeAction.entries.forEach { option ->
                    val isSelected = selected == option
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(option) },
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            chatSwipeActionLabel(strings, option),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        },
    )
}

@Composable
private fun GestureActionDialog(
    title: String,
    options: List<GestureAction>,
    selected: GestureAction,
    onSelect: (GestureAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .selectableGroup(),
            ) {
                options.forEach { option ->
                    val isSelected = selected == option
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(option) },
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            gestureActionLabel(strings, option),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        },
    )
}

private val TextScaleValues = listOf(0.85f, 1f, 1.15f, 1.3f)

private const val WallpaperDimStepPercent = 5
private val WallpaperDimSteps =
    (WallpaperEffectsPolicy.MAX_DIM_PERCENT / WallpaperDimStepPercent) - 1

private fun wallpaperBlurLabel(strings: UiStrings, dp: Int): String =
    if (dp <= 0) strings.wallpaperEffectOff else "$dp dp"

private fun wallpaperDimLabel(strings: UiStrings, percent: Int): String =
    if (percent <= 0) strings.wallpaperEffectOff else "$percent%"

private fun textScaleLabel(strings: UiStrings, value: Float): String {
    val nearest = TextScaleValues.minByOrNull { abs(it - value) } ?: 1f
    return when (nearest) {
        0.85f -> strings.textSizeSmall
        1.15f -> strings.textSizeLarge
        1.3f -> strings.textSizeExtraLarge
        else -> strings.textSizeNormal
    }
}

private fun privacyLabel(
    value: PrivacyValue?,
    strings: com.ayurust.ui.strings.UiStrings,
): String = when (value) {
    PrivacyValue.EVERYBODY -> strings.privacyEverybody
    PrivacyValue.CONTACTS -> strings.privacyContacts
    PrivacyValue.NOBODY -> strings.privacyNobody
    PrivacyValue.CUSTOM -> strings.privacyCustom
    null -> ""
}

@Composable
private fun SettingsSearchField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val clearButton: (@Composable () -> Unit)? = if (value.isEmpty()) {
        null
    } else {
        {
            IconButton(onClick = { onValueChange("") }) {
                Icon(Icons.Filled.Close, contentDescription = strings.clearSearch)
            }
        }
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        placeholder = { Text(strings.settingsSearch) },
        leadingIcon = {
            Icon(Icons.Filled.Search, contentDescription = null)
        },
        trailingIcon = clearButton,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun SettingSwitch(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tone: TelegramTileTone = TelegramTileTone.Blue,
    divider: Boolean = true,
) {
    TelegramSettingsRow(
        title = title,
        subtitle = description,
        icon = icon,
        tone = tone,
        divider = divider,
        toggleState = checked,
        onToggle = onCheckedChange,
    ) {
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier
                .scale(0.84f)
                .clearAndSetSemantics { },
        )
    }
}

@Composable
private fun SettingSlider(
    icon: ImageVector,
    title: String,
    valueLabel: String,
    description: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: () -> Unit = {},
    tone: TelegramTileTone = TelegramTileTone.Blue,
    divider: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        TelegramSettingsRow(
            title = title,
            subtitle = description,
            icon = icon,
            tone = tone,
            divider = false,
            trailing = {
                Text(
                    valueLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )
        if (divider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 72.dp),
                thickness = 0.5.dp,
            )
        }
    }
}

@Composable
private fun SettingAction(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
    tone: TelegramTileTone = TelegramTileTone.Blue,
    enabled: Boolean = true,
    divider: Boolean = true,
) {
    TelegramSettingsRow(
        title = title,
        subtitle = description,
        icon = icon,
        tone = tone,
        enabled = enabled,
        divider = divider,
        onClick = onClick,
    )
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text(
            value,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun quietHourLabel(hour: Int?, strings: UiStrings): String =
    hour?.let { String.format(Locale.ROOT, "%02d:00", it) } ?: strings.quietHoursOff

private enum class QuietHourTarget { START, END }

private fun BridgeStatus.display(strings: UiStrings): String = when (this) {
    BridgeStatus.Idle -> strings.bridgeIdle
    BridgeStatus.Loading -> strings.bridgeLoading
    is BridgeStatus.Ready -> strings.bridgeReady.format(coreVersion)
    is BridgeStatus.Unavailable -> strings.bridgeUnavailable
}
