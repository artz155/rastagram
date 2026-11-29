package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.feature.chats.translate.MlKitOfflineTranslator
import com.ayurust.feature.chats.translate.TranslateLanguage
import com.ayurust.feature.chats.translate.TranslationLanguages
import com.ayurust.feature.chats.translate.TranslationMode
import com.ayurust.ui.strings.LocalUiStrings
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Settings → Chats → Translation.
 *
 * ML Kit models are downloaded ahead of time so a chat can be translated while
 * the device is offline and without a premium account. Every model operation
 * re-reads the downloaded set from ML Kit instead of trusting local state, so
 * the list stays correct if the system drops or re-downloads a model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineTranslationScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val settings = container.translationSettings
    val scope = rememberCoroutineScope()
    val translator = remember { MlKitOfflineTranslator(container.appContext) }
    DisposableEffect(translator) {
        onDispose { translator.close() }
    }
    val systemTag = remember { Locale.getDefault().toLanguageTag() }

    var downloaded by remember { mutableStateOf<Set<String>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var operationError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(emptySet<String>()) }
    var query by remember { mutableStateOf("") }
    var targetDialogOpen by remember { mutableStateOf(false) }
    var targetQuery by remember { mutableStateOf("") }

    suspend fun reload() {
        translator.downloadedModels()
            .onSuccess {
                downloaded = it
                loadError = null
            }
            .onFailure { error ->
                downloaded = null
                loadError = error.messageOr(strings.actionFailed)
            }
    }

    LaunchedEffect(Unit) { reload() }

    fun runModelOperation(
        tag: String,
        failureText: String,
        operation: suspend () -> Result<Unit>,
    ) {
        if (tag in busy) return
        scope.launch {
            busy = busy + tag
            operationError = null
            val failure = operation().exceptionOrNull()
            if (failure != null) {
                operationError = "$failureText: ${failure.messageOr(strings.actionFailed)}"
            }
            reload()
            busy = busy - tag
        }
    }

    val download: (String) -> Unit = { tag ->
        runModelOperation(tag, strings.translationModelDownloadFailed) {
            translator.downloadModel(tag, settings.wifiOnlyModels)
        }
    }
    val remove: (String) -> Unit = { tag ->
        runModelOperation(tag, strings.translationModelDeleteFailed) {
            translator.deleteModel(tag)
        }
    }

    val languages = remember(query) { TranslationScreenLogic.filterLanguages(query) }
    val downloadedCount = downloaded?.let { tags ->
        TranslationLanguages.ALL.count { it.tag in tags }
    } ?: 0
    val summary = TranslationScreenLogic.summary(
        downloaded = downloadedCount,
        total = TranslationLanguages.ALL.size,
        template = strings.translationModelsSummary,
    )
    val currentDownloaded = downloaded
    val currentLoadError = loadError
    val currentOperationError = operationError

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(strings.translationSettings) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "translation-top") { TelegramSectionGap() }
            item(key = "translation-mode-header") {
                TelegramSectionHeader(strings.translationModeTitle)
            }
            item(key = "translation-mode-server") {
                TranslationModeRow(
                    title = strings.translationModeServer,
                    description = strings.translationModeServerDescription,
                    selected = settings.mode == TranslationMode.SERVER,
                    onSelect = { settings.updateMode(TranslationMode.SERVER) },
                )
            }
            item(key = "translation-mode-offline") {
                TranslationModeRow(
                    title = strings.translationModeOffline,
                    description = strings.translationModeOfflineDescription,
                    selected = settings.mode == TranslationMode.OFFLINE,
                    onSelect = { settings.updateMode(TranslationMode.OFFLINE) },
                )
            }
            item(key = "translation-mode-auto") {
                TranslationModeRow(
                    title = strings.translationModeAuto,
                    description = strings.translationModeAutoDescription,
                    selected = settings.mode == TranslationMode.AUTO,
                    onSelect = { settings.updateMode(TranslationMode.AUTO) },
                )
            }
            item(key = "translation-target") {
                TelegramSettingsRow(
                    title = strings.translationTargetTitle,
                    subtitle = strings.translationTargetDescription,
                    icon = Icons.Filled.Language,
                    tone = TelegramTileTone.Green,
                    onClick = {
                        targetQuery = ""
                        targetDialogOpen = true
                    },
                    trailing = {
                        Text(
                            TranslationScreenLogic.targetLabel(
                                tag = settings.targetTag,
                                systemTag = systemTag,
                                systemLabel = strings.translationSystemLanguage,
                            ),
                            modifier = Modifier.widthIn(max = 150.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
            item(key = "translation-auto-incoming") {
                TranslationToggleRow(
                    title = strings.translationAutoIncoming,
                    description = strings.translationAutoIncomingDescription,
                    checked = settings.autoTranslateIncoming,
                    onCheckedChange = settings::updateAutoTranslateIncoming,
                )
            }
            item(key = "translation-wifi-only") {
                TranslationToggleRow(
                    title = strings.translationWifiOnly,
                    description = strings.translationWifiOnlyDescription,
                    checked = settings.wifiOnlyModels,
                    onCheckedChange = settings::updateWifiOnlyModels,
                    divider = false,
                )
            }

            item(key = "translation-models-header") {
                TelegramSectionGap()
                TelegramSectionHeader(
                    title = strings.translationModelsTitle,
                    trailing = {
                        IconButton(onClick = { scope.launch { reload() } }) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = strings.translationModelsRefresh,
                            )
                        }
                    },
                )
            }
            item(key = "translation-models-summary") {
                TranslationNote(summary)
            }
            item(key = "translation-models-description") {
                TranslationNote(strings.translationModelsDescription)
            }
            if (currentOperationError != null) {
                item(key = "translation-models-operation-error") {
                    TranslationNote(currentOperationError, error = true)
                }
            }
            if (currentLoadError != null) {
                item(key = "translation-models-load-error") {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                    ) {
                        Text(
                            currentLoadError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { scope.launch { reload() } }) {
                            Text(strings.translationModelsRefresh)
                        }
                    }
                }
            } else if (currentDownloaded == null) {
                item(key = "translation-models-loading") {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }

            item(key = "translation-models-search") {
                TranslationSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = strings.translationModelsSearch,
                )
            }

            if (languages.isEmpty()) {
                item(key = "translation-models-empty") {
                    TranslationNote(strings.translationModelsEmpty)
                }
            } else {
                val downloadedTags = currentDownloaded.orEmpty()
                itemsIndexed(
                    items = languages,
                    key = { _, language -> "translation-model-${language.tag}" },
                ) { index, language ->
                    TranslationModelRow(
                        language = language,
                        status = TranslationScreenLogic.modelStatus(
                            tag = language.tag,
                            downloaded = downloadedTags,
                            busy = busy,
                        ),
                        divider = index != languages.lastIndex,
                        onDownload = { download(language.tag) },
                        onDelete = { remove(language.tag) },
                    )
                }
            }
        }
    }

    if (targetDialogOpen) {
        val options = remember(targetQuery) {
            TranslationScreenLogic.filterLanguages(targetQuery)
        }
        AlertDialog(
            onDismissRequest = { targetDialogOpen = false },
            title = { Text(strings.translationTargetDialogTitle) },
            text = {
                Column {
                    TranslationSearchField(
                        value = targetQuery,
                        onValueChange = { targetQuery = it },
                        placeholder = strings.translationModelsSearch,
                    )
                    Column(
                        Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (targetQuery.isBlank()) {
                            TargetLanguageOption(
                                title = TranslationScreenLogic.targetLabel(
                                    tag = "",
                                    systemTag = systemTag,
                                    systemLabel = strings.translationSystemLanguage,
                                ),
                                subtitle = null,
                                selected = settings.targetTag.isEmpty(),
                                onClick = {
                                    settings.updateTargetTag("")
                                    targetDialogOpen = false
                                },
                            )
                        }
                        if (options.isEmpty()) {
                            TranslationNote(strings.translationModelsEmpty)
                        } else {
                            options.forEach { language ->
                                TargetLanguageOption(
                                    title = TranslationLanguages.displayName(language.tag),
                                    subtitle = language.tag,
                                    selected = settings.targetTag == language.tag,
                                    onClick = {
                                        settings.updateTargetTag(language.tag)
                                        targetDialogOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { targetDialogOpen = false }) {
                    Text(strings.close)
                }
            },
        )
    }
}

@Composable
private fun TranslationModeRow(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    TelegramSettingsRow(
        title = title,
        subtitle = description,
        tone = TelegramTileTone.Green,
        onClick = onSelect,
        trailing = {
            RadioButton(selected = selected, onClick = null)
        },
    )
}

@Composable
private fun TranslationToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    divider: Boolean = true,
) {
    TelegramSettingsRow(
        title = title,
        subtitle = description,
        tone = TelegramTileTone.Green,
        divider = divider,
        toggleState = checked,
        onToggle = onCheckedChange,
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                modifier = Modifier
                    .scale(0.84f)
                    .clearAndSetSemantics { },
            )
        },
    )
}

@Composable
private fun TranslationModelRow(
    language: TranslateLanguage,
    status: TranslationModelStatus,
    divider: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val statusLabel = when (status) {
        TranslationModelStatus.DOWNLOADED -> strings.translationModelDownloaded
        TranslationModelStatus.DOWNLOADING -> strings.translationModelDownloading
        TranslationModelStatus.AVAILABLE -> strings.translationModelNotDownloaded
    }
    TelegramSettingsRow(
        title = TranslationLanguages.displayName(language.tag),
        subtitle = "${language.tag} · $statusLabel",
        divider = divider,
        trailing = {
            when (status) {
                TranslationModelStatus.DOWNLOADING -> CircularProgressIndicator(
                    modifier = Modifier
                        .size(24.dp)
                        .semantics {
                            contentDescription = strings.translationModelDownloading
                        },
                    strokeWidth = 2.dp,
                )
                TranslationModelStatus.DOWNLOADED -> IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "${strings.translationModelDelete}: " +
                            language.englishName,
                    )
                }
                TranslationModelStatus.AVAILABLE -> IconButton(onClick = onDownload) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = "${strings.translationModelDownload}: " +
                            language.englishName,
                    )
                }
            }
        },
    )
}

@Composable
private fun TargetLanguageOption(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TranslationSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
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
        placeholder = { Text(placeholder) },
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
private fun TranslationNote(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
    )
}

private fun Throwable.messageOr(fallback: String): String =
    message?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
