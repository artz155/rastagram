package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.cache.MediaCache
import com.ayurust.data.model.CoreStats
import com.ayurust.feature.chats.media.AutoDownloadKind
import com.ayurust.feature.chats.media.AutoDownloadNetwork
import com.ayurust.feature.chats.media.AutoDownloadPolicy
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Data & diagnostics → Storage and cache.
 *
 * Shows what the app keeps on disk and lets the user drop the regenerable parts.
 * Every deletion target is a child of `Context.cacheDir`; the database, session
 * files, plugins and `filesDir` are never touched here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageSettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val mediaCacheSettings = remember {
        com.ayurust.data.cache.MediaCacheSettings(container.appContext)
    }
    var usage by remember { mutableStateOf<CacheUsage?>(null) }
    var stats by remember { mutableStateOf<CoreStats?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var quotaMb by remember { mutableStateOf(mediaCacheSettings.quotaMb) }
    val autoDownload = remember {
        com.ayurust.app.security.AutoDownloadSettings(container.appContext)
    }
    var autoDownloadConfig by remember { mutableStateOf(autoDownload.read()) }
    var networkDialog by remember { mutableStateOf<AutoDownloadKind?>(null) }
    var limitDialog by remember { mutableStateOf<AutoDownloadKind?>(null) }

    suspend fun reload() {
        loading = true
        val cacheRoot = container.appContext.cacheDir
        val loadedUsage = withContext(Dispatchers.IO) {
            runCatching { StorageCache.usage(cacheRoot) }
        }
        val loadedStats = withContext(Dispatchers.IO) {
            runCatching { container.bridgeProvider.bridge?.stats() }.getOrNull()
        }
        val loadedQuotaMb = withContext(Dispatchers.IO) { mediaCacheSettings.quotaMb }
        val loadedAutoDownload = withContext(Dispatchers.IO) { autoDownload.read() }
        loadedUsage
            .onSuccess {
                usage = it
                loadError = false
            }
            .onFailure { loadError = true }
        stats = loadedStats
        quotaMb = loadedQuotaMb
        autoDownloadConfig = loadedAutoDownload
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    val clearMediaCache: () -> Unit = {
        if (!busy) {
            scope.launch {
                busy = true
                val freed = withContext(Dispatchers.IO) {
                    runCatching { StorageCache.clearMediaCache(container.appContext.cacheDir) }
                }
                freed
                    .onSuccess { bytes ->
                        notice = strings.storageFreed.format(StorageCache.formatSize(bytes))
                        noticeIsError = false
                    }
                    .onFailure {
                        notice = strings.storageClearFailed
                        noticeIsError = true
                    }
                busy = false
                reload()
            }
        }
    }

    val clearAllCache: () -> Unit = {
        if (!busy) {
            scope.launch {
                busy = true
                val freed = withContext(Dispatchers.IO) {
                    runCatching { StorageCache.clearAllCache(container.appContext.cacheDir) }
                }
                freed
                    .onSuccess { bytes ->
                        notice = strings.storageFreed.format(StorageCache.formatSize(bytes))
                        noticeIsError = false
                    }
                    .onFailure {
                        notice = strings.storageClearFailed
                        noticeIsError = true
                    }
                busy = false
                reload()
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(strings.storageTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                        )
                    }
                },
                actions = {
                    if (loading || busy) {
                        Row(Modifier.padding(end = 16.dp)) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    } else {
                        IconButton(onClick = { scope.launch { reload() } }) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = strings.storageRefresh,
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        val currentUsage = usage
        val currentStats = stats
        val currentNotice = notice
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "storage-top") { TelegramSectionGap() }
            item(key = "cache-header") { TelegramSectionHeader(strings.storageCacheSection) }
            when {
                currentUsage == null && loading -> {
                    item(key = "cache-loading") {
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
                            Text(
                                strings.storageLoading,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                currentUsage == null -> {
                    item(key = "cache-error") {
                        TelegramSettingsRow(
                            title = strings.storageCacheUnavailable,
                            icon = Icons.Filled.WarningAmber,
                            tone = TelegramTileTone.Red,
                            divider = false,
                            trailing = {
                                TextButton(onClick = { scope.launch { reload() } }) {
                                    Text(strings.retry)
                                }
                            },
                        )
                    }
                }
                else -> {
                    item(key = "cache-total") {
                        TelegramSettingsRow(
                            title = strings.storageTotal,
                            subtitle = StorageCache.formatSize(currentUsage.totalBytes),
                            icon = Icons.Filled.Storage,
                        )
                    }
                    if (currentUsage.isEmpty) {
                        item(key = "cache-empty") {
                            TelegramSettingsRow(
                                title = strings.storageCacheEmpty,
                                icon = Icons.Filled.Folder,
                                divider = false,
                            )
                        }
                    } else {
                        item(key = "cache-media") {
                            TelegramSettingsRow(
                                title = strings.storageMedia,
                                subtitle = strings.storageMediaDescription,
                                icon = Icons.Filled.Movie,
                                trailing = {
                                    CacheSize(StorageCache.formatSize(currentUsage.mediaBytes))
                                },
                            )
                        }
                        item(key = "cache-previews") {
                            TelegramSettingsRow(
                                title = strings.storagePreviews,
                                subtitle = strings.storagePreviewsDescription,
                                icon = Icons.Filled.Image,
                                trailing = {
                                    CacheSize(StorageCache.formatSize(currentUsage.previewBytes))
                                },
                            )
                        }
                        item(key = "cache-stories") {
                            TelegramSettingsRow(
                                title = strings.storageStories,
                                subtitle = strings.storageStoriesDescription,
                                icon = Icons.Filled.PhotoLibrary,
                                trailing = {
                                    CacheSize(StorageCache.formatSize(currentUsage.storyBytes))
                                },
                            )
                        }
                        item(key = "cache-other") {
                            TelegramSettingsRow(
                                title = strings.storageOther,
                                subtitle = strings.storageOtherDescription,
                                icon = Icons.Filled.Folder,
                                divider = false,
                                trailing = {
                                    CacheSize(StorageCache.formatSize(currentUsage.otherBytes))
                                },
                            )
                        }
                    }
                }
            }

            item(key = "database-header") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.storageDatabaseSection)
            }
            item(key = "database-size") {
                TelegramSettingsRow(
                    title = strings.storageDatabaseSize,
                    subtitle = currentStats?.databaseBytes?.let {
                        StorageCache.formatSize(it)
                    } ?: strings.storageStatsUnavailable,
                    icon = Icons.Filled.Storage,
                    tone = TelegramTileTone.Green,
                )
            }
            item(key = "database-messages") {
                TelegramSettingsRow(
                    title = strings.storageMessages,
                    subtitle = currentStats?.messages?.toString()
                        ?: strings.storageStatsUnavailable,
                    icon = Icons.AutoMirrored.Filled.Chat,
                    tone = TelegramTileTone.Green,
                )
            }
            item(key = "database-chats") {
                TelegramSettingsRow(
                    title = strings.storageChats,
                    subtitle = currentStats?.chats?.toString()
                        ?: strings.storageStatsUnavailable,
                    icon = Icons.Filled.People,
                    tone = TelegramTileTone.Green,
                    divider = false,
                )
            }

            item(key = "quota-header") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.storageQuotaSection)
            }
            item(key = "quota-value") {
                val quotaLabel = if (quotaMb <= 0L) {
                    strings.mediaCacheUnlimited
                } else {
                    StorageCache.formatSize(MediaCache.quotaBytes(quotaMb))
                }
                TelegramSettingsRow(
                    title = strings.mediaCache,
                    subtitle = strings.mediaCacheUsage.format(
                        StorageCache.formatSize(currentUsage?.mediaBytes ?: 0L),
                        quotaLabel,
                    ),
                    icon = Icons.Filled.DataUsage,
                    tone = TelegramTileTone.Green,
                    divider = false,
                )
            }
            item(key = "quota-hint") {
                NoteText(strings.storageQuotaHint)
            }

            item(key = "autodownload-header") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.autoDownloadSection)
            }
            item(key = "autodownload-photos") {
                TelegramSettingsRow(
                    title = strings.autoDownloadPhotos,
                    subtitle = strings.autoDownloadPhotoHint,
                    icon = Icons.Filled.Image,
                    trailing = {
                        CacheSize(autoDownloadNetworkLabel(strings, autoDownloadConfig.photo))
                    },
                    onClick = { networkDialog = AutoDownloadKind.PHOTO },
                )
            }
            item(key = "autodownload-videos") {
                TelegramSettingsRow(
                    title = strings.autoDownloadVideos,
                    icon = Icons.Filled.Movie,
                    trailing = {
                        CacheSize(autoDownloadNetworkLabel(strings, autoDownloadConfig.video))
                    },
                    onClick = { networkDialog = AutoDownloadKind.VIDEO },
                )
            }
            item(key = "autodownload-files") {
                TelegramSettingsRow(
                    title = strings.autoDownloadFiles,
                    icon = Icons.Filled.InsertDriveFile,
                    trailing = {
                        CacheSize(autoDownloadNetworkLabel(strings, autoDownloadConfig.file))
                    },
                    onClick = { networkDialog = AutoDownloadKind.FILE },
                )
            }
            item(key = "autodownload-video-limit") {
                TelegramSettingsRow(
                    title = strings.autoDownloadVideoLimit,
                    icon = Icons.Filled.Movie,
                    trailing = {
                        CacheSize(
                            strings.autoDownloadMegabytes.format(
                                (autoDownloadConfig.videoMaxBytes / AutoDownloadPolicy.MEGABYTE)
                                    .toInt(),
                            ),
                        )
                    },
                    onClick = { limitDialog = AutoDownloadKind.VIDEO },
                )
            }
            item(key = "autodownload-file-limit") {
                TelegramSettingsRow(
                    title = strings.autoDownloadFileLimit,
                    icon = Icons.Filled.InsertDriveFile,
                    divider = false,
                    trailing = {
                        CacheSize(
                            strings.autoDownloadMegabytes.format(
                                (autoDownloadConfig.fileMaxBytes / AutoDownloadPolicy.MEGABYTE)
                                    .toInt(),
                            ),
                        )
                    },
                    onClick = { limitDialog = AutoDownloadKind.FILE },
                )
            }
            item(key = "autodownload-hint") {
                NoteText(strings.autoDownloadHint)
            }

            item(key = "cleanup-header") {
                TelegramSectionGap()
                TelegramSectionHeader(strings.storageActions)
            }
            item(key = "cleanup-media") {
                TelegramSettingsRow(
                    title = strings.storageCleanMedia,
                    subtitle = strings.storageCleanMediaDescription,
                    icon = Icons.Filled.DeleteSweep,
                    tone = TelegramTileTone.Red,
                    enabled = !busy && !loading,
                    onClick = clearMediaCache,
                )
            }
            item(key = "cleanup-all") {
                TelegramSettingsRow(
                    title = strings.storageClearAll,
                    subtitle = strings.storageClearAllDescription,
                    icon = Icons.Filled.WarningAmber,
                    tone = TelegramTileTone.Red,
                    enabled = !busy && !loading,
                    divider = currentNotice == null,
                    onClick = { confirmClearAll = true },
                )
            }
            if (currentNotice != null) {
                item(key = "cleanup-notice") {
                    NoteText(currentNotice, error = noticeIsError)
                }
            }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text(strings.storageClearAllConfirmTitle) },
            text = {
                Text(
                    strings.storageClearAllConfirmText.format(
                        StorageCache.formatSize(usage?.totalBytes ?: 0L),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearAll = false
                        clearAllCache()
                    },
                ) {
                    Text(strings.storageClearAllConfirm)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    networkDialog?.let { kind ->
        val title = when (kind) {
            AutoDownloadKind.PHOTO -> strings.autoDownloadPhotos
            AutoDownloadKind.VIDEO -> strings.autoDownloadVideos
            AutoDownloadKind.FILE -> strings.autoDownloadFiles
        }
        val current = autoDownloadConfig.networkFor(kind)
        AlertDialog(
            onDismissRequest = { networkDialog = null },
            title = { Text(title) },
            text = {
                Column {
                    AutoDownloadNetwork.entries.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    autoDownload.setNetwork(kind, option)
                                    autoDownloadConfig = autoDownload.read()
                                    networkDialog = null
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = current == option, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(autoDownloadNetworkLabel(strings, option))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { networkDialog = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    limitDialog?.let { kind ->
        val title = when (kind) {
            AutoDownloadKind.VIDEO -> strings.autoDownloadVideoLimit
            AutoDownloadKind.FILE -> strings.autoDownloadFileLimit
            AutoDownloadKind.PHOTO -> strings.autoDownloadPhotos
        }
        val currentBytes = when (kind) {
            AutoDownloadKind.VIDEO -> autoDownloadConfig.videoMaxBytes
            AutoDownloadKind.FILE -> autoDownloadConfig.fileMaxBytes
            AutoDownloadKind.PHOTO -> AutoDownloadPolicy.PHOTO_MAX_BYTES
        }
        val currentMb = (currentBytes / AutoDownloadPolicy.MEGABYTE).toInt()
        AlertDialog(
            onDismissRequest = { limitDialog = null },
            title = { Text(title) },
            text = {
                Column {
                    AutoDownloadPolicy.LIMIT_MB_OPTIONS.forEach { megabytes ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    autoDownload.setLimitMb(kind, megabytes)
                                    autoDownloadConfig = autoDownload.read()
                                    limitDialog = null
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = currentMb == megabytes, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(strings.autoDownloadMegabytes.format(megabytes))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { limitDialog = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

private fun autoDownloadNetworkLabel(
    strings: UiStrings,
    network: AutoDownloadNetwork,
): String = when (network) {
    AutoDownloadNetwork.WIFI_AND_MOBILE -> strings.autoDownloadWifiMobile
    AutoDownloadNetwork.WIFI_ONLY -> strings.autoDownloadWifiOnly
    AutoDownloadNetwork.NEVER -> strings.autoDownloadNever
}

@Composable
private fun CacheSize(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NoteText(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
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
