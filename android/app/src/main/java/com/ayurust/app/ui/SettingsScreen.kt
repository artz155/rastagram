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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Swipe
import androidx.compose.material.icons.filled.TextFields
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.BuildConfig
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.GhostSettingsPatch
import com.ayurust.data.model.PrivacyValue
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatMessageTime
import com.ayurust.ui.strings.LocalUiStrings
import kotlin.math.abs
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenDeleted: () -> Unit = {},
) {
    val ghost by container.ghostRepository.settings.collectAsState()
    val audit by container.ghostRepository.audit.collectAsState()
    val antiRecall by container.ghostRepository.antiRecall.collectAsState()
    val bridgeStatus by container.bridgeProvider.status.collectAsState()
    val startup by container.startup.state.collectAsState()
    val telegram by container.telegramRepository.state.collectAsState()
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    var stats by remember { mutableStateOf<CoreStats?>(null) }
    var lifecycle by remember { mutableStateOf<CoreLifecycleState?>(null) }
    var checkResult by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }
    var lockOpen by remember { mutableStateOf(false) }
    var lockPin by remember { mutableStateOf("") }
    var lockConfirm by remember { mutableStateOf("") }
    var lockError by remember { mutableStateOf<String?>(null) }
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
    var restoreNotice by remember { mutableStateOf<String?>(null) }
    var textSizeOpen by remember { mutableStateOf(false) }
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
    var showUpdate by remember { mutableStateOf(false) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Int?>(null) }
    var updateInfo by remember { mutableStateOf<com.ayurust.app.update.UpdateInfo?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateCurrent by remember { mutableStateOf(false) }
    var updateUrlDraft by remember { mutableStateOf(container.updates.manifestUrl) }
    var updateEditingUrl by remember { mutableStateOf(false) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            val raw = runCatching {
                container.appContext.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { reader -> reader.readText() }
            }.getOrNull()
            if (raw == null) {
                restoreNotice = strings.restoreFailed
            } else {
                runCatching { com.ayurust.app.SettingsBackup.restore(container.appContext, raw) }
                    .onSuccess { count ->
                        restoreNotice = String.format(strings.restoreDone, count)
                    }
                    .onFailure { restoreNotice = strings.restoreFailed }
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(strings.settingsTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "account-header") { TelegramSectionHeader(strings.telegramAccount) }
            item(key = "account") {
                TelegramSettingsRow(
                    title = telegram.me ?: strings.telegramAccount,
                    subtitle = if (telegram.authorized) strings.settingsConnected else strings.notSignedIn,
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
                    subtitle = when (container.language.language.collectAsState().value) {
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

            item(key = "intro") {
                TelegramSectionGap()
                TelegramSettingsRow(
                    title = strings.noBackgroundService,
                    subtitle = strings.noBackgroundServiceDescription,
                    icon = Icons.Filled.Info,
                    tone = TelegramTileTone.Green,
                )
            }

            item(key = "settings") {
                SettingSwitch(
                    icon = Icons.Filled.VisibilityOff,
                    title = strings.hideOnlineStatus,
                    description = strings.hideOnlineStatusDescription,
                    checked = ghost.hideOnlineStatus,
                    onCheckedChange = { value ->
                        scope.launch {
                            container.ghostRepository.update(GhostSettingsPatch(hideOnlineStatus = value))
                        }
                    },
                )
            }
            item(key = "typing") {
                SettingSwitch(
                    icon = Icons.Filled.Edit,
                    title = strings.hideTyping,
                    description = strings.hideTypingDescription,
                    checked = ghost.hideTyping,
                    onCheckedChange = { value ->
                        scope.launch {
                            container.ghostRepository.update(GhostSettingsPatch(hideTyping = value))
                        }
                    },
                )
            }
            item(key = "reads") {
                SettingSwitch(
                    icon = Icons.Filled.Check,
                    title = strings.hideReadReceipts,
                    description = strings.hideReadReceiptsDescription,
                    checked = ghost.hideReadReceipts,
                    onCheckedChange = { value ->
                        scope.launch {
                            container.ghostRepository.update(GhostSettingsPatch(hideReadReceipts = value))
                        }
                    },
                )
            }
            item(key = "stories") {
                SettingSwitch(
                    icon = Icons.Filled.VisibilityOff,
                    title = strings.hideStoryViews,
                    description = strings.hideStoryViewsDescription,
                    checked = ghost.hideStoryViews,
                    onCheckedChange = { value ->
                        scope.launch {
                            container.ghostRepository.update(GhostSettingsPatch(hideStoryViews = value))
                        }
                    },
                )
            }

            item(key = "protocol-note") {
                Text(
                    strings.protocolLimits,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                )
            }

            item(key = "notifications-header") {
                TelegramSectionGap()
                TelegramSectionHeader("Notifications")
            }
            item(key = "notifications-enabled") {
                SettingSwitch(
                    icon = Icons.Filled.Notifications,
                    tone = TelegramTileTone.Coral,
                    title = "Allow notifications",
                    description = "Post a notification for each new message. Sync keeps " +
                        "running while alerts are off.",
                    checked = container.notifications.enabled,
                    onCheckedChange = { container.notifications.updateEnabled(it) },
                )
            }
            item(key = "notifications-preview") {
                SettingSwitch(
                    icon = Icons.Filled.Info,
                    tone = TelegramTileTone.Coral,
                    title = "Message preview",
                    description = "Show the message text in notifications. When off they " +
                        "only say \"New message\".",
                    checked = container.notifications.previewText,
                    onCheckedChange = { container.notifications.updatePreviewText(it) },
                )
            }
            item(key = "notifications-screen-off") {
                SettingSwitch(
                    icon = Icons.Filled.NotificationsOff,
                    tone = TelegramTileTone.Coral,
                    title = "Only when screen is off",
                    description = "Alert only while the device screen is off.",
                    checked = container.notifications.alertsOnlyWhenScreenOff,
                    onCheckedChange = {
                        container.notifications.updateAlertsOnlyWhenScreenOff(it)
                    },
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

            item(key = "updates") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.updates)
                TelegramSettingsRow(
                    title = strings.checkForUpdates,
                    subtitle = String.format(strings.currentVersion, BuildConfig.VERSION_NAME),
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

            item(key = "ayugram-header") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.ayugram)
            }
            item(key = "plugins") {
                SettingAction(
                    icon = Icons.Filled.Extension,
                    tone = TelegramTileTone.Green,
                    title = strings.managePlugins,
                    description = strings.settingsPluginsDescription,
                    onClick = onOpenPlugins,
                )
            }
            item(key = "anti-recall") {
                SettingSwitch(
                    icon = Icons.Filled.Delete,
                    title = strings.keepDeletedMessages,
                    description = strings.keepDeletedMessagesDescription,
                    checked = antiRecall,
                    onCheckedChange = { value ->
                        scope.launch { container.ghostRepository.setAntiRecall(value) }
                    },
                )
            }
            item(key = "deleted-viewer") {
                SettingAction(
                    icon = Icons.Filled.Delete,
                    title = strings.deletedMessages,
                    description = strings.deletedMessagesDescription,
                    onClick = onOpenDeleted,
                )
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
                        lockError = null
                        lockOpen = true
                    },
                )
            }
            item(key = "filters") {
                SettingAction(
                    icon = Icons.Filled.FilterList,
                    title = strings.messageFilters,
                    description = strings.messageFiltersDescription,
                    onClick = {
                        scope.launch {
                            filtersText = container.messageRepository.filters().orEmpty()
                            filtersOpen = true
                        }
                    },
                )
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
                                com.ayurust.app.SettingsBackup.export(container.appContext),
                            )
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                container.appContext,
                                "${container.appContext.packageName}.files",
                                file,
                            )
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                                .apply {
                                    type = "application/json"
                                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                    addFlags(
                                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                    )
                                }
                            container.appContext.startActivity(
                                android.content.Intent.createChooser(send, strings.backupSettings)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                )
            }
            item(key = "restore-settings") {
                SettingAction(
                    icon = Icons.Filled.Restore,
                    tone = TelegramTileTone.Green,
                    title = strings.restoreSettings,
                    description = restoreNotice ?: strings.restoreSettingsDescription,
                    onClick = { restoreLauncher.launch("application/json") },
                )
            }
            item(key = "appearance") {
                SettingAction(
                    icon = Icons.Filled.Settings,
                    tone = TelegramTileTone.Green,
                    title = strings.appearance + " · " + when (container.appearance.mode) {
                        com.ayurust.app.security.Appearance.Mode.SYSTEM -> strings.themeSystem
                        com.ayurust.app.security.Appearance.Mode.LIGHT -> strings.themeLight
                        com.ayurust.app.security.Appearance.Mode.DARK -> strings.themeDark
                    },
                    description = strings.appearanceDescription,
                    onClick = { container.appearance.cycle() },
                )
            }
            item(key = "text-size") {
                SettingAction(
                    icon = Icons.Filled.TextFields,
                    tone = TelegramTileTone.Green,
                    title = "Text size · " +
                        textScaleLabel(container.appearance.textScale),
                    description = "Message and interface text size",
                    onClick = { textSizeOpen = true },
                )
            }
            item(key = "chat-swipe") {
                SettingSwitch(
                    icon = Icons.Filled.Swipe,
                    tone = TelegramTileTone.Green,
                    title = "Swipe actions on chats",
                    description = "Swipe right to pin and left to mute. Turn off to swipe " +
                        "between folders again.",
                    checked = container.appearance.chatSwipeActions,
                    onCheckedChange = { container.appearance.updateChatSwipeActions(it) },
                )
            }
            item(key = "accent") {
                SettingAction(
                    icon = Icons.Filled.Palette,
                    tone = TelegramTileTone.Green,
                    title = "${strings.accentColor} · " + accentLabel(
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
                    title = "${strings.chatWallpaper} · " + wallpaperLabel(
                        strings,
                        container.appearance.wallpaper,
                    ),
                    description = strings.chatWallpaperDescription,
                    onClick = { wallpaperDialogOpen = true },
                )
            }
            item(key = "media-cache") {
                val quotaBytes = com.ayurust.data.cache.MediaCache.quotaBytes(cacheQuotaMb)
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
                )
            }

            item(key = "diag-header") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.diagnostics)
            }

            item(key = "diag") {
                Column(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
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
                    checkResult?.let { DiagRow(strings.quickCheck, it) }
                }
            }

            item(key = "diag-actions") {
                Row(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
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
                                            if (ok) strings.ok else strings.integrityCheckFailed
                                        },
                                        onFailure = { error ->
                                            strings.errorWithMessage.format(error.message)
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
                                runCatching { container.bridgeProvider.bridge?.maintenance() }
                                checkResult = strings.pragmaOptimizeDone
                                busy = false
                            }
                        },
                    ) { Text(strings.maintenance) }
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
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            } else {
                itemsIndexed(
                    items = audit.asReversed(),
                    key = { index, entry -> "$index-${entry.atUnixMs}-${entry.method}" },
                ) { _, entry ->
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    ) {
                        Text(
                            "${formatMessageTime(entry.atUnixMs / 1000)}  ${entry.method}  " +
                                if (entry.suppressed) strings.suppressed else strings.allowed,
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
                        HorizontalDivider(Modifier.padding(top = 4.dp), thickness = 0.5.dp)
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
                        if (enabled) {
                            if (container.appLock.verify(lockPin)) {
                                container.appLock.disable()
                                lockOpen = false
                            } else {
                                lockError = strings.wrongPin
                            }
                        } else if (lockPin.length < 4) {
                            lockError = strings.pinTooShort
                        } else if (lockPin != lockConfirm) {
                            lockError = strings.pinsDoNotMatch
                        } else {
                            container.appLock.setPin(lockPin)
                            lockOpen = false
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
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { textSizeOpen = false },
            title = { Text("Text size") },
            text = {
                Column {
                    Text(
                        "Message and interface text size",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    TextScaleOptions.forEach { (value, label) ->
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
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { textSizeOpen = false }) {
                    Text("Close")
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
    if (accentDialogOpen) {
        val stringsValue = strings
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { accentDialogOpen = false },
            title = { Text(stringsValue.accentColor) },
            text = {
                Column {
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
                Column {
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
                            Text(
                                wallpaperLabel(stringsValue, option),
                                style = MaterialTheme.typography.bodyLarge,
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
}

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

private val TextScaleOptions = listOf(
    0.85f to "Small",
    1f to "Normal",
    1.15f to "Large",
    1.3f to "Extra large",
)

private fun textScaleLabel(value: Float): String =
    TextScaleOptions.minByOrNull { abs(it.first - value) }?.second ?: "Normal"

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
private fun SettingSwitch(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tone: TelegramTileTone = TelegramTileTone.Blue,
) {
    TelegramSettingsRow(title = title, subtitle = description, icon = icon, tone = tone) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.scale(0.84f).semantics { contentDescription = title },
        )
    }
}

@Composable
private fun SettingAction(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
    tone: TelegramTileTone = TelegramTileTone.Blue,
) {
    TelegramSettingsRow(title = title, subtitle = description, icon = icon, tone = tone, onClick = onClick)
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

private fun BridgeStatus.display(strings: UiStrings): String = when (this) {
    BridgeStatus.Idle -> strings.bridgeIdle
    BridgeStatus.Loading -> strings.bridgeLoading
    is BridgeStatus.Ready -> strings.bridgeReady.format(coreVersion)
    is BridgeStatus.Unavailable -> strings.bridgeUnavailable
}
