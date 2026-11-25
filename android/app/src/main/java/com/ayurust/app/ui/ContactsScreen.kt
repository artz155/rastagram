package com.ayurust.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramField
import com.ayurust.data.model.Chat
import com.ayurust.data.model.Contact
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import java.text.Collator
import kotlinx.coroutines.launch

/**
 * Saved Telegram contacts. Selecting one resolves its username and opens the
 * conversation; contacts without a username are listed but not clickable.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenChat: (Chat) -> Unit,
) {
    var contacts by remember { mutableStateOf<List<Contact>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    LaunchedEffect(Unit) {
        container.telegramRepository.contacts()
            .onSuccess { contacts = it }
            .onFailure { error = it.message ?: strings.couldNotLoadContacts }
        loading = false
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(strings.contacts) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TelegramField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text(strings.filterContacts) },
                search = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            when {
                loading -> Row(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }

                error != null -> Text(
                    text = error.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )

                contacts.isEmpty() -> Text(
                    text = strings.noSavedContacts,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )

                else -> {
                    val filtered = contacts.filter { contact ->
                        query.isBlank() ||
                            contact.name.contains(query, ignoreCase = true) ||
                            contact.username?.contains(query, ignoreCase = true) == true
                    }
                    val groups = filtered.groupBy { contactInitial(it.name) }
                    val letters = groups.keys.sortedWith(Collator.getInstance())
                    LazyColumn(Modifier.fillMaxSize()) {
                        letters.forEach { letter ->
                            stickyHeader(key = "initial-$letter") {
                                Text(
                                    text = letter,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                        .semantics { heading() },
                                )
                            }
                            items(groups.getValue(letter), key = { it.userId }) { contact ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = contact.username != null) {
                                            val username = contact.username ?: return@clickable
                                            scope.launch {
                                                container.telegramRepository.startChat(username)
                                                    .onSuccess(onOpenChat)
                                                    .onFailure {
                                                        error = it.message ?: strings.couldNotOpenChat
                                                    }
                                            }
                                        }
                                        .heightIn(min = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    InitialsAvatar(title = contact.name, color = 0, size = 42.dp)
                                    Spacer(Modifier.size(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            contact.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = contact.username?.let { "@$it" } ?: contact.phone.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 70.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun contactInitial(name: String): String {
    val codePoint = name.trim().takeIf { it.isNotEmpty() }?.codePointAt(0) ?: return "#"
    return if (Character.isLetter(codePoint)) String(Character.toChars(codePoint)).uppercase() else "#"
}
