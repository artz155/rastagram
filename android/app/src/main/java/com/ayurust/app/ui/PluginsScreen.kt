package com.ayurust.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.security.SafPluginFiles
import com.ayurust.app.security.SafStreams
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.model.PluginRunOutput
import com.ayurust.data.model.PluginSettingRow
import com.ayurust.ui.components.formatByteSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(container: AppContainer, onBack: () -> Unit) {
    val factory = remember(container) { PluginsViewModel.Factory(container.pluginRepository) }
    val viewModel: PluginsViewModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = factory)
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val path = withContext(Dispatchers.IO) { copyPlugin(context, uri) }
                    viewModel.clearError()
                    viewModel.inspect(path)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: SafStreams.LimitExceededException) {
                    viewModel.showError(strings.pluginTooLarge)
                } catch (_: Throwable) {
                    viewModel.showError(strings.pluginImportFailed)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.plugins) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            scope.launch {
                                val names = listOf("ping", "server_status", "settings_demo")
                                for (name in names) {
                                    val path = withContext(Dispatchers.IO) {
                                        copyBundledPlugin(context, name)
                                    } ?: continue
                                    viewModel.installBundled(path)
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Default.Download, contentDescription = strings.installExamples)
                    }
                    IconButton(
                        onClick = {
                            picker.launch(arrayOf("application/zip", "application/octet-stream", "text/x-python", "*/*"))
                        },
                    ) {
                        Icon(Icons.Default.Add, contentDescription = strings.installPlugin)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "intro") {
                Text(
                    strings.pluginsIntro,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "safe-mode") {
                SafeModeCard(
                    checked = state.safeMode,
                    busy = state.busy,
                    onCheckedChange = viewModel::setSafeMode,
                )
            }
            state.error?.let { error ->
                item(key = "error") {
                    Card {
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        )
                    }
                }
            }
            state.testOutput?.let { output ->
                item(key = "test-output") {
                    Card {
                        Text(
                            output,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        )
                    }
                }
            }
            if (state.plugins.isEmpty()) {
                item(key = "empty") {
                    Text(
                        strings.noPluginsInstalled,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(state.plugins, key = { it.id }) { plugin ->
                PluginCard(
                    plugin = plugin,
                    run = state.runs[plugin.id],
                    busy = state.busy,
                    onToggle = { enabled -> viewModel.setEnabled(plugin.id, enabled) },
                    onGrant = { permission, granted ->
                        viewModel.setGrant(plugin.id, permission, granted)
                    },
                    onUninstall = { viewModel.uninstall(plugin.id) },
                    onTest = { viewModel.test(plugin.id) },
                    onMenuClick = { itemId -> viewModel.runMenuItem(plugin.id, itemId) },
                    onSetting = { key, value -> viewModel.updateSetting(plugin.id, key, value) },
                )
            }
        }
    }

    state.inspection?.let { inspection ->
        InstallDialog(
            inspection = inspection,
            busy = state.busy,
            onDismiss = viewModel::dismissInspection,
            onInstall = viewModel::install,
            onTrustSigner = viewModel::trustSigner,
        )
    }
}

@Composable
private fun SafeModeCard(
    checked: Boolean,
    busy: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val strings = LocalUiStrings.current
    Card {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    strings.safeMode,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    enabled = !busy,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                strings.safeModeDescription,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun PluginCard(
    plugin: PluginInfo,
    run: PluginRunOutput?,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onGrant: (String, Boolean) -> Unit,
    onUninstall: () -> Unit,
    onTest: () -> Unit,
    onMenuClick: (String) -> Unit,
    onSetting: (String, Any?) -> Unit,
) {
    val strings = LocalUiStrings.current
    var editingRow by remember(plugin.id) { mutableStateOf<PluginSettingRow?>(null) }
    var inputValue by remember(plugin.id) { mutableStateOf("") }
    Card {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(plugin.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        "v${plugin.version} · ${plugin.runtime} · ${plugin.trust}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = plugin.enabled,
                    onCheckedChange = onToggle,
                    enabled = !busy,
                )
            }
            if (plugin.description.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(plugin.description, style = MaterialTheme.typography.bodySmall)
            }
            if (plugin.lastFailure != null) {
                Text(
                    strings.lastFailure.format(plugin.lastFailure),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (plugin.crashCount > 0) {
                Text(
                    strings.pluginCrashCount.format(plugin.crashCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (run != null && (run.settings.isNotEmpty() || run.menu.isNotEmpty())) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                run.settings.forEach { row ->
                    PluginSettingRowView(
                        row = row,
                        busy = busy,
                        onToggle = { checked ->
                            row.key?.let { onSetting(it, checked) }
                        },
                        onEdit = {
                            editingRow = row
                            inputValue = row.displayValue.orEmpty()
                        },
                    )
                }
                if (run.menu.isNotEmpty()) {
                    Text(
                        strings.pluginsMenu,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    run.menu.forEach { item ->
                        TextButton(
                            onClick = { onMenuClick(item.id) },
                            enabled = !busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("plugin-menu-${item.id}"),
                        ) {
                            Column(horizontalAlignment = Alignment.Start) {
                                Text(item.text)
                                item.subtext?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (plugin.permissions.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                plugin.permissions.forEach { permission ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = permission.name in plugin.granted,
                            onCheckedChange = { checked ->
                                onGrant(permission.name, checked)
                            },
                            enabled = !busy,
                        )
                        Text(
                            permission.name,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            riskLabel(permission.risk, strings),
                            style = MaterialTheme.typography.labelSmall,
                            color = when (permission.risk) {
                                "high" -> MaterialTheme.colorScheme.error
                                "medium" -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
            Row(modifier = Modifier.align(Alignment.End)) {
                TextButton(
                    onClick = onTest,
                    enabled = !busy && plugin.enabled,
                    modifier = Modifier.testTag("plugin-test"),
                ) {
                    Text(strings.test)
                }
                TextButton(
                    onClick = onUninstall,
                    enabled = !busy,
                    modifier = Modifier.testTag("plugin-uninstall"),
                ) {
                    Text(strings.uninstall)
                }
            }
        }
    }
    editingRow?.let { row ->
        val key = row.key
        if (key != null && row.isSelector && row.options.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { editingRow = null },
                title = { Text(row.title ?: row.kind) },
                text = {
                    Column {
                        row.options.forEach { option ->
                            TextButton(
                                onClick = {
                                    editingRow = null
                                    onSetting(key, option.value)
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    option.text,
                                    fontWeight = if (option.value == row.value) {
                                        FontWeight.SemiBold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { editingRow = null }) {
                        Text(strings.cancel)
                    }
                },
            )
        } else if (key != null && row.isEditable) {
            AlertDialog(
                onDismissRequest = { editingRow = null },
                title = { Text(row.title ?: row.kind) },
                text = {
                    OutlinedTextField(
                        value = inputValue,
                        onValueChange = { inputValue = it },
                        singleLine = true,
                        label = { Text(row.subtitle ?: row.kind) },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            editingRow = null
                            onSetting(key, inputValue)
                        },
                        enabled = !busy,
                    ) {
                        Text(strings.save)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { editingRow = null }) {
                        Text(strings.cancel)
                    }
                },
            )
        }
    }
}

@Composable
private fun PluginSettingRowView(
    row: PluginSettingRow,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
) {
    val editable = row.isEditable && row.key != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (editable && !row.isSwitch) {
                    Modifier.clickable(enabled = !busy, onClick = onEdit)
                } else {
                    Modifier
                },
            )
            .then(
                if (row.key != null) Modifier.testTag("plugin-row-${row.key}") else Modifier,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                row.title?.let { "${row.kind}: $it" } ?: row.kind,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            row.subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            row.isSwitch && editable -> Switch(
                checked = row.value?.toBoolean() == true,
                onCheckedChange = onToggle,
                enabled = !busy,
                modifier = Modifier.testTag("plugin-switch-${row.key}"),
            )
            editable -> Text(
                "${row.optionText()}  ›",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun InstallDialog(
    inspection: PluginInspection,
    busy: Boolean,
    onDismiss: () -> Unit,
    onInstall: (approved: Boolean, grants: List<String>) -> Unit,
    onTrustSigner: (String) -> Unit,
) {
    var approved by remember(inspection.id) { mutableStateOf(false) }
    val selected = remember(inspection.id) {
        mutableStateOf(inspection.permissions.map { it.name }.toSet())
    }
    val strings = LocalUiStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.installPluginTitle.format(inspection.name)) },
        text = {
            Column {
                Text("v${inspection.version} · ${inspection.runtime}")
                if (inspection.author.isNotBlank()) Text(strings.byAuthor.format(inspection.author))
                if (inspection.description.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(inspection.description, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.filesCount.format(inspection.fileCount) + " · " +
                        formatByteSize(inspection.totalBytes) + " · " +
                        when {
                            inspection.signerKey == null -> strings.unsigned
                            !inspection.signatureValid -> strings.signatureInvalid
                            inspection.signerTrusted -> strings.signedTrusted
                            else -> strings.signedNotTrusted
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (inspection.signerKey != null && !inspection.signatureValid) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (inspection.signatureValid && !inspection.signerTrusted) {
                    inspection.signerKey?.let { key ->
                        Text(
                            strings.signerPrefix.format(key.take(16)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { onTrustSigner(key) }, enabled = !busy) {
                            Text(strings.trustThisSigner)
                        }
                    }
                }
                if (inspection.permissions.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(strings.permissions, fontWeight = FontWeight.SemiBold)
                    inspection.permissions.forEach { permission ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = permission.name in selected.value,
                                onCheckedChange = { checked ->
                                    selected.value = if (checked) {
                                        selected.value + permission.name
                                    } else {
                                        selected.value - permission.name
                                    }
                                },
                            )
                            Text(permission.name, modifier = Modifier.weight(1f))
                            Text(
                                riskLabel(permission.risk, strings),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (permission.risk == "high") {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = approved, onCheckedChange = { approved = it })
                    Text(
                        strings.reviewedApprove,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!approved && inspection.permissions.any { it.risk == "high" }) {
                    Text(
                        strings.highRiskDisabled,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onInstall(approved, selected.value.toList()) },
                enabled = !busy,
            ) {
                Text(strings.install)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(strings.cancel) }
        },
    )
}

private fun riskLabel(risk: String, strings: UiStrings): String = when (risk) {
    "high" -> strings.riskHigh
    "medium" -> strings.riskMedium
    "low" -> strings.riskLow
    else -> risk
}

/** Copies one of the built-in example plugins out of the APK assets. */
private fun copyBundledPlugin(context: android.content.Context, name: String): String? {
    return try {
        val directory = File(context.filesDir, "plugins").apply { mkdirs() }
        val target = File(directory, "$name.py")
        context.assets.open("plugins/$name.py").use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        target.absolutePath
    } catch (error: Throwable) {
        null
    }
}

private fun displayName(context: android.content.Context, uri: android.net.Uri): String? =
    try {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Throwable) {
        null
    }

/**
 * Copies the picked document into private storage with a hard byte limit.
 * The provider's declared size is deliberately ignored: it can lie, be
 * missing or be smaller than the actual stream.
 */
private fun copyPlugin(context: android.content.Context, uri: android.net.Uri): String {
    val target = File(
        File(context.filesDir, "plugins").apply { mkdirs() },
        SafPluginFiles.incomingName(displayName(context, uri), System.currentTimeMillis()),
    )
    return try {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("plugin file is not readable")
        input.use { source ->
            target.outputStream().use { sink ->
                SafStreams.copyLimited(source, sink, SafStreams.MAX_PLUGIN_BYTES)
            }
        }
        target.absolutePath
    } catch (error: Throwable) {
        // A rejected or truncated copy must not leave a half file that could be
        // inspected or installed later.
        target.delete()
        throw error
    }
}
