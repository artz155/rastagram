package com.ayurust.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.GhostSettingsPatch
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatMessageTime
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
    var textSizeOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        mediaBytes = runCatching { container.cacheRepository.mediaBytes() }.getOrDefault(0L)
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
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "account") {                Card {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            telegram.me ?: strings.telegramAccount,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (telegram.authorized) strings.settingsConnected
                            else strings.notSignedIn,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            enabled = telegram.authorized && !busy,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    container.telegramRepository.logout()
                                    busy = false
                                }
                            },
                        ) {
                            Text(strings.signOut)
                        }
                    }
                }
            }

            item(key = "plugins") {
                Card {
                    Column(Modifier.padding(14.dp)) {
                        Text(strings.plugins, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            strings.settingsPluginsDescription,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onOpenPlugins) {
                            Text(strings.managePlugins)
                        }
                    }
                }
            }

            item(key = "intro") {
                Card {
                    Column(Modifier.padding(14.dp)) {
                        Text(strings.noBackgroundService, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            strings.noBackgroundServiceDescription,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            item(key = "settings") {
                SettingSwitch(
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
                )
            }

            item(key = "notifications-header") {
                Spacer(Modifier.height(8.dp))
                Text("Notifications", style = MaterialTheme.typography.titleMedium)
            }
            item(key = "notifications-enabled") {
                SettingSwitch(
                    title = "Allow notifications",
                    description = "Post a notification for each new message. Sync keeps " +
                        "running while alerts are off.",
                    checked = container.notifications.enabled,
                    onCheckedChange = { container.notifications.updateEnabled(it) },
                )
            }
            item(key = "notifications-preview") {
                SettingSwitch(
                    title = "Message preview",
                    description = "Show the message text in notifications. When off they " +
                        "only say \"New message\".",
                    checked = container.notifications.previewText,
                    onCheckedChange = { container.notifications.updatePreviewText(it) },
                )
            }
            item(key = "notifications-screen-off") {
                SettingSwitch(
                    title = "Only when screen is off",
                    description = "Alert only while the device screen is off.",
                    checked = container.notifications.alertsOnlyWhenScreenOff,
                    onCheckedChange = {
                        container.notifications.updateAlertsOnlyWhenScreenOff(it)
                    },
                )
            }

            item(key = "ayugram-header") {
                Spacer(Modifier.height(8.dp))
                Text(strings.ayugram, style = MaterialTheme.typography.titleMedium)
            }
            item(key = "anti-recall") {
                SettingSwitch(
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
                    title = strings.deletedMessages,
                    description = strings.deletedMessagesDescription,
                    onClick = onOpenDeleted,
                )
            }
            item(key = "app-lock") {
                SettingAction(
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
            item(key = "appearance") {
                SettingAction(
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
                    title = "Text size · " +
                        textScaleLabel(container.appearance.textScale),
                    description = "Message and interface text size",
                    onClick = { textSizeOpen = true },
                )
            }
            item(key = "chat-swipe") {
                SettingSwitch(
                    title = "Swipe actions on chats",
                    description = "Swipe right to pin and left to mute. Turn off to swipe " +
                        "between folders again.",
                    checked = container.appearance.chatSwipeActions,
                    onCheckedChange = { container.appearance.updateChatSwipeActions(it) },
                )
            }
            item(key = "media-cache") {
                SettingAction(
                    title = "${strings.mediaCache} · ${formatByteSize(mediaBytes)}",
                    description = cacheNotice ?: strings.mediaCacheDescription,
                    onClick = {
                        scope.launch {
                            val freed = runCatching { container.cacheRepository.clearMedia() }
                                .getOrDefault(0L)
                            mediaBytes = runCatching { container.cacheRepository.mediaBytes() }
                                .getOrDefault(0L)
                            cacheNotice = strings.cacheCleared.format(formatByteSize(freed))
                        }
                    },
                )
            }

            item(key = "diag-header") {
                Spacer(Modifier.height(8.dp))
                Text(strings.diagnostics, style = MaterialTheme.typography.titleMedium)
            }

            item(key = "diag") {
                Card {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
            }

            item(key = "diag-actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.ghostActivityLog, style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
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
                    )
                }
            } else {
                itemsIndexed(
                    items = audit.asReversed(),
                    key = { index, entry -> "$index-${entry.atUnixMs}-${entry.method}" },
                ) { _, entry ->
                    Column {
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
}

private val TextScaleOptions = listOf(
    0.85f to "Small",
    1f to "Normal",
    1.15f to "Large",
    1.3f to "Extra large",
)

private fun textScaleLabel(value: Float): String =
    TextScaleOptions.minByOrNull { abs(it.first - value) }?.second ?: "Normal"

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingAction(
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(
            value,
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
