package com.ayurust.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.Contact
import com.ayurust.ui.components.InitialsAvatar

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
        topBar = {
            TopAppBar(
                title = { Text(strings.newGroup) },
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
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(strings.groupName) },
                placeholder = { Text(strings.groupNamePlaceholder) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(strings.filterContacts) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.members,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = String.format(strings.selectedCount, selectedIds.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            createError?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp),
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
            Box(Modifier.weight(1f)) {
                when {
                    loading -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }

                    loadError != null -> Column(Modifier.padding(16.dp)) {
                        Text(
                            text = loadError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { reloadKey += 1 }) { Text(strings.retry) }
                    }

                    contacts.isEmpty() -> Text(
                        text = strings.noContactsToAdd,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )

                    filtered.isEmpty() -> Text(
                        text = strings.noContactsMatchFilter,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )

                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(filtered, key = { contact -> contact.userId }) { contact ->
                            val checked = contact.userId in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedIds = if (checked) {
                                            selectedIds - contact.userId
                                        } else {
                                            selectedIds + contact.userId
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { next ->
                                        selectedIds = if (next) {
                                            selectedIds + contact.userId
                                        } else {
                                            selectedIds - contact.userId
                                        }
                                    },
                                )
                                InitialsAvatar(
                                    title = contact.name,
                                    color = 0xFF3390EC.toInt(),
                                    size = 40.dp,
                                )
                                Spacer(Modifier.size(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = contact.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = contact.username?.let { "@$it" }
                                            ?: contact.phone.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 68.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Surface(tonalElevation = 3.dp) {
                Button(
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
