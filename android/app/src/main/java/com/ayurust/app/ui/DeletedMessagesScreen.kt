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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.DeletedMessage
import com.ayurust.ui.components.formatMessageTime

/**
 * AyuGram-style "deleted messages" viewer: every message that was recalled from
 * the server but kept by anti-recall, newest first.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DeletedMessagesScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenChat: (Long, String) -> Unit,
) {
    var entries by remember { mutableStateOf<List<DeletedMessage>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val strings = LocalUiStrings.current

    LaunchedEffect(Unit) {
        runCatching { container.messageRepository.deleted(500) }
            .onSuccess {
                entries = it
                loading = false
            }
            .onFailure {
                error = it.message ?: strings.couldNotReadCache
                loading = false
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.deletedMessages) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        when {
            loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { Text(strings.loading) }

            error != null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(strings.couldNotReadDeleted, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(error.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }

            entries.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(strings.nothingDeletedYet, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.deletedHint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> {
                val visible = remember(entries, query) {
                    if (query.isBlank()) {
                        entries
                    } else {
                        entries.filter { entry ->
                            entry.message.text.contains(query, ignoreCase = true) ||
                                entry.chatTitle.contains(query, ignoreCase = true)
                        }
                    }
                }
                Column(Modifier.fillMaxSize().padding(padding)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        label = { Text(strings.searchPlaceholder) },
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                    if (visible.isEmpty()) {
                        Text(
                            strings.noLocalMatches,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(visible, key = { "${it.chatId}-${it.message.id}" }) { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenChat(entry.chatId, entry.chatTitle) }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = entry.chatTitle.ifBlank { strings.chat },
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = formatMessageTime(entry.message.sentAt),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = entry.message.text.ifBlank {
                                                strings.mediaMessage
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
