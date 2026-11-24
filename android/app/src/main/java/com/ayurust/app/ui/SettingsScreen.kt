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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
                title = { Text("Ghost Mode & diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
                            telegram.me ?: "Telegram account",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (telegram.authorized) "Connected through the Rust MTProto core"
                            else "Not signed in",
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
                            Text("Sign out")
                        }
                    }
                }
            }

            item(key = "plugins") {
                Card {
                    Column(Modifier.padding(14.dp)) {
                        Text("Plugins", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Install .ayup or legacy .py plugins, review permissions and " +
                                "control grants. Code is not executed until enabled.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onOpenPlugins) {
                            Text("Manage plugins")
                        }
                    }
                }
            }

            item(key = "intro") {
                Card {
                    Column(Modifier.padding(14.dp)) {
                        Text("No background service", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Every option below is a policy checked at the exact call site that would " +
                                "report your state. There is no polling loop, timer or foreground service " +
                                "for Ghost Mode; a disabled option costs nothing at runtime.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            item(key = "settings") {
                SettingSwitch(
                    title = "Hide online status",
                    description = "Skips account.updateStatus(online) while the app is hidden. " +
                        "While you are actively using the app, Telegram still considers you online.",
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
                    title = "Hide typing",
                    description = "Never sends messages.setTyping. A typing notification already delivered cannot be retracted.",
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
                    title = "Hide read receipts",
                    description = "Skips messages.readHistory. The dialog also stays unread on the server, " +
                        "including on your other devices; local unread state is cleared independently.",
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
                    title = "Hide story views",
                    description = "Skips stories.readStories, so viewing a story is not reported by this client.",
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
                    "Protocol limits: secret chats generate read receipts inside the protocol, and other " +
                        "sessions of the same account are not affected by these switches.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item(key = "ayugram-header") {
                Spacer(Modifier.height(8.dp))
                Text("AyuGram", style = MaterialTheme.typography.titleMedium)
            }
            item(key = "anti-recall") {
                SettingSwitch(
                    title = "Keep deleted messages",
                    description = "Anti-recall: when someone deletes a message, the text stays in this " +
                        "device's cache with a trash marker instead of disappearing. Media metadata is cleared.",
                    checked = antiRecall,
                    onCheckedChange = { value ->
                        scope.launch { container.ghostRepository.setAntiRecall(value) }
                    },
                )
            }
            item(key = "deleted-viewer") {
                SettingAction(
                    title = "Deleted messages",
                    description = "Browse everything kept by anti-recall, newest first.",
                    onClick = onOpenDeleted,
                )
            }
            item(key = "app-lock") {
                SettingAction(
                    title = "App lock",
                    description = if (container.appLock.isEnabled) {
                        "A PIN is required to open the app after it leaves the foreground."
                    } else {
                        "Protect the app with a 4-8 digit PIN. Stored as a PBKDF2 hash."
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
                    title = "Message filters",
                    description = "One regular expression per line. Matching messages are collapsed " +
                        "in the chat and can be revealed with a tap.",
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
                    title = "Appearance · " + when (container.appearance.mode) {
                        com.ayurust.app.security.Appearance.Mode.SYSTEM -> "System"
                        com.ayurust.app.security.Appearance.Mode.LIGHT -> "Light"
                        com.ayurust.app.security.Appearance.Mode.DARK -> "Dark"
                    },
                    description = "Tap to cycle between system, light and dark themes.",
                    onClick = { container.appearance.cycle() },
                )
            }
            item(key = "media-cache") {
                SettingAction(
                    title = "Media cache · ${formatByteSize(mediaBytes)}",
                    description = cacheNotice ?: "Thumbnails, playback files and the outbox live in " +
                        "the app cache. Clearing is safe; media re-downloads on demand.",
                    onClick = {
                        scope.launch {
                            val freed = runCatching { container.cacheRepository.clearMedia() }
                                .getOrDefault(0L)
                            mediaBytes = runCatching { container.cacheRepository.mediaBytes() }
                                .getOrDefault(0L)
                            cacheNotice = "Cleared ${formatByteSize(freed)}"
                        }
                    },
                )
            }

            item(key = "diag-header") {
                Spacer(Modifier.height(8.dp))
                Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
            }

            item(key = "diag") {
                Card {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DiagRow("Core", bridgeStatus.display())
                        DiagRow("Startup phase", startup.phase.name)
                        DiagRow("Lifecycle", lifecycle?.name ?: "—")
                        DiagRow("Schema version", stats?.schemaVersion?.toString() ?: "—")
                        DiagRow("Chats", stats?.chats?.toString() ?: "—")
                        DiagRow("Messages", stats?.messages?.toString() ?: "—")
                        DiagRow("Database size", stats?.databaseBytes?.let(::formatByteSize) ?: "—")
                        checkResult?.let { DiagRow("Quick check", it) }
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
                                    "Rust core unavailable"
                                } else {
                                    runCatching { bridge.quickCheck() }.fold(
                                        onSuccess = { ok -> if (ok) "OK" else "Integrity check failed" },
                                        onFailure = { error -> "Error: ${error.message}" },
                                    )
                                }
                                busy = false
                            }
                        },
                    ) { Text("SQLite check") }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                runCatching { container.bridgeProvider.bridge?.maintenance() }
                                checkResult = "PRAGMA optimize done"
                                busy = false
                            }
                        },
                    ) { Text("Maintenance") }
                }
            }

            item(key = "audit-header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ghost activity log", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                container.ghostRepository.clearAudit()
                            }
                        },
                    ) { Text("Clear") }
                }
            }

            if (audit.isEmpty()) {
                item(key = "audit-empty") {
                    Text(
                        "No decisions recorded yet. The log fills when the network layer asks the policy " +
                            "before a status-bearing request.",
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
                                if (entry.suppressed) "SUPPRESSED" else "allowed",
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
            title = { Text(if (enabled) "Turn off app lock" else "Set app lock PIN") },
            text = {
                Column {
                    Text(
                        if (enabled) {
                            "Enter the current PIN to remove the lock."
                        } else {
                            "Choose a 4-8 digit PIN. It is stored as a PBKDF2 hash, not as plain text."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = lockPin,
                        onValueChange = { lockPin = it.filter(Char::isDigit).take(8) },
                        label = { Text("PIN") },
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
                            label = { Text("Repeat PIN") },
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
                                lockError = "Wrong PIN"
                            }
                        } else if (lockPin.length < 4) {
                            lockError = "PIN must have at least 4 digits"
                        } else if (lockPin != lockConfirm) {
                            lockError = "PINs do not match"
                        } else {
                            container.appLock.setPin(lockPin)
                            lockOpen = false
                        }
                    },
                ) { Text(if (enabled) "Turn off" else "Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { lockOpen = false }) { Text("Cancel") }
            },
        )
    }
    if (filtersOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { filtersOpen = false },
            title = { Text("Message filters") },
            text = {
                Column {
                    Text(
                        "One regular expression per line. Lines starting with # are ignored.",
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
                        placeholder = { Text("(?i)giveaway\n# comments are ignored") },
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
                ) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { filtersOpen = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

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

private fun BridgeStatus.display(): String = when (this) {
    BridgeStatus.Idle -> "idle"
    BridgeStatus.Loading -> "loading"
    is BridgeStatus.Ready -> "ready ($coreVersion)"
    is BridgeStatus.Unavailable -> "unavailable"
}
