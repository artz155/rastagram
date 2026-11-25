package com.ayurust.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramField
import com.ayurust.app.ui.components.TelegramPrimaryButton
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramWizardFooter
import com.ayurust.app.ui.components.TelegramWizardTitle
import com.ayurust.data.model.Contact
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings

/**
 * Creates a basic Telegram group from saved contacts.
 *
 * [container] loads the contact list on first composition; [creating],
 * [createError] and [onCreate] are owned by the chat list view model so the
 * request survives configuration changes and the app can open the new chat
 * through the same flow as a resolved username chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupCreateScreen(
    container: AppContainer,
    creating: Boolean,
    createError: String?,
    onBack: () -> Unit,
    onCreate: (String, List<Long>) -> Unit,
    onDismissError: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var contacts by remember { mutableStateOf(emptyList<Contact>()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val strings = LocalUiStrings.current

    LaunchedEffect(reloadKey) {
        loading = true
        loadError = null
        container.telegramRepository.contacts()
            .onSuccess { loaded ->
                contacts = loaded
                val known = loaded.mapTo(mutableSetOf()) { it.userId }
                selectedIds = selectedIds.filterTo(mutableSetOf()) { it in known }
            }
            .onFailure { error ->
                contacts = emptyList()
                selectedIds = emptySet()
                loadError = error.message ?: strings.couldNotLoadContactList
            }
        loading = false
    }

    val filtered = if (query.isBlank()) {
        contacts
    } else {
        contacts.filter { contact ->
            contact.name.contains(query.trim(), ignoreCase = true) ||
                contact.username?.contains(query.trim(), ignoreCase = true) == true
        }
    }
    val canCreate = name.isNotBlank() && selectedIds.isNotEmpty() && !creating

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { },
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
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            LazyColumn(Modifier.weight(1f)) {
                item(key = "title") { TelegramWizardTitle(strings.newGroup, Icons.Filled.Group) }
                item(key = "name") {
                    TelegramField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(strings.groupName) },
                        placeholder = { Text(strings.groupNamePlaceholder) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                item(key = "search") {
                    TelegramField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(strings.filterContacts) },
                        search = true,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                item(key = "members") {
                    SelectedMembers(contacts.filter { it.userId in selectedIds })
                    TelegramSectionHeader(strings.members) {
                        Text(
                            text = String.format(strings.selectedCount, selectedIds.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                when {
                    loading -> item(key = "loading") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                    }

                    loadError != null -> item(key = "load-error") {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                text = loadError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = { reloadKey += 1 }) { Text(strings.retry) }
                        }
                    }

                    filtered.isEmpty() -> item(key = "empty") {
                        Text(
                            text = if (contacts.isEmpty()) strings.noContactsToAdd else strings.noContactsMatchFilter,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }

                    else -> items(filtered, key = { it.userId }) { contact ->
                        val checked = contact.userId in selectedIds
                        GroupMemberRow(
                            contact = contact,
                            checked = checked,
                            onCheckedChange = { next ->
                                selectedIds = if (next) {
                                    selectedIds + contact.userId
                                } else {
                                    selectedIds - contact.userId
                                }
                            },
                        )
                    }
                }
            }
            TelegramWizardFooter {
                createError?.let { message ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDismissError) { Text(strings.dismiss) }
                    }
                }
                TelegramPrimaryButton(
                    onClick = { onCreate(name.trim(), selectedIds.toList()) },
                    enabled = canCreate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    if (creating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(strings.createGroup)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedMembers(selected: List<Contact>) {
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        if (selected.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(selected, key = { it.userId }) { contact ->
                    Row(
                        modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp, end = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InitialsAvatar(title = contact.name, color = 0, size = 24.dp)
                        Text(
                            contact.name,
                            modifier = Modifier.widthIn(max = 160.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupMemberRow(contact: Contact, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialsAvatar(title = contact.name, color = 0, size = 42.dp)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                contact.name,
                style = MaterialTheme.typography.bodyLarge,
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
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
    }
    HorizontalDivider(modifier = Modifier.padding(start = 70.dp), thickness = 0.5.dp)
}
