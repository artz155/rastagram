package com.ayurust.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.ui.components.formatByteSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
                val path = withContext(Dispatchers.IO) { copyPlugin(context, uri) }
                if (path == null) {
                    viewModel.clearError()
                } else {
                    viewModel.inspect(path)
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
                    busy = state.busy,
                    onToggle = { enabled -> viewModel.setEnabled(plugin.id, enabled) },
                    onGrant = { permission, granted ->
                        viewModel.setGrant(plugin.id, permission, granted)
                    },
                    onUninstall = { viewModel.uninstall(plugin.id) },
                    onTest = { viewModel.test(plugin.id) },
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
private fun PluginCard(
    plugin: PluginInfo,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onGrant: (String, Boolean) -> Unit,
    onUninstall: () -> Unit,
    onTest: () -> Unit,
) {
    val strings = LocalUiStrings.current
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
                TextButton(onClick = onTest, enabled = !busy && plugin.enabled) {
                    Text(strings.test)
                }
                TextButton(onClick = onUninstall, enabled = !busy) {
                    Text(strings.uninstall)
                }
            }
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

private fun copyPlugin(context: android.content.Context, uri: android.net.Uri): String? {
    return try {
        val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else {
                null
            }
        }
        val lowerName = name?.lowercase().orEmpty()
        val extension = when {
            lowerName.endsWith(".elyx.zip") -> "elyx.zip"
            lowerName.endsWith(".eaf.zip") -> "eaf.zip"
            else -> lowerName.substringAfterLast('.', "ayup")
                .takeIf { it == "ayup" || it == "py" || it == "plugin" || it == "elyx" || it == "eaf" }
                ?: "ayup"
        }
        val directory = File(context.filesDir, "plugins").apply { mkdirs() }
        val target = File(directory, "incoming-${System.currentTimeMillis()}.$extension")
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        target.absolutePath
    } catch (_: Throwable) {
        null
    }
}
