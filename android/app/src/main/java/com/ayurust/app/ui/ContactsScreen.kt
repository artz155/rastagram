package com.ayurust.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramField
import com.ayurust.data.model.Chat
import com.ayurust.data.model.Contact
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings
import java.text.Collator
import kotlinx.coroutines.launch

/**
 * Saved Telegram contacts. Selecting one resolves its username and opens the
 * conversation; contacts without a username are listed but not clickable.
 *
 * A contact can be added by phone (`contacts.importContacts` on the Rust side)
 * and removed with a long-press confirmation, which sends
 * `contacts.deleteContacts` and drops the row locally.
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
    var reload by remember { mutableStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var addBusy by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Contact?>(null) }
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current

    LaunchedEffect(reload) {
        if (contacts.isEmpty()) loading = true
        error = null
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
                actions = {
                    IconButton(
                        onClick = {
                            addError = null
                            adding = true
                        },
                    ) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = strings.addContact)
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
            val filtered = contacts.filter { contact ->
                query.isBlank() ||
                    contact.name.contains(query, ignoreCase = true) ||
                    contact.username?.contains(query, ignoreCase = true) == true
            }
            when {
                loading -> Row(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalArrangement = Arrangement.Center,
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

                filtered.isEmpty() -> Text(
                    text = strings.noContactsMatchFilter,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )

                else -> {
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
                                        .combinedClickable(
                                            onClick = {
                                                val username = contact.username
                                                    ?: return@combinedClickable
                                                scope.launch {
                                                    container.telegramRepository
                                                        .startChat(username)
                                                        .onSuccess(onOpenChat)
                                                        .onFailure {
                                                            error = it.message
                                                                ?: strings.couldNotOpenChat
                                                        }
                                                }
                                            },
                                            onLongClickLabel = strings.deleteContact,
                                            onLongClick = {
                                                deleteError = null
                                                deleting = contact
                                            },
                                        )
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
                                            text = contact.username?.let { "@$it" }
                                                ?: contact.phone.orEmpty(),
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

    if (adding) {
        AddContactDialog(
            busy = addBusy,
            error = addError,
            strings = strings,
            onDismiss = { if (!addBusy) adding = false },
            onSubmit = { phone, firstName, lastName ->
                scope.launch {
                    addBusy = true
                    addError = null
                    container.telegramRepository.importContact(phone, firstName, lastName)
                        .onSuccess { contact ->
                            if (!contact.imported) {
                                addError = strings.phoneNotOnTelegram
                            } else {
                                adding = false
                                contacts = (contacts + contact)
                                    .associateBy { it.userId }
                                    .values
                                    .sortedBy { it.name.lowercase() }
                                reload += 1
                            }
                        }
                        .onFailure { addError = it.message ?: strings.actionFailed }
                    addBusy = false
                }
            },
        )
    }

    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!deleteBusy) deleting = null },
            title = { Text(strings.deleteContactQuestion) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.deleteContactText)
                    if (deleteError != null) {
                        Text(deleteError!!, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !deleteBusy,
                    onClick = {
                        scope.launch {
                            deleteBusy = true
                            deleteError = null
                            container.telegramRepository
                                .deleteContact(target.userId, target.accessHash)
                                .onSuccess {
                                    contacts = contacts.filterNot { it.userId == target.userId }
                                    deleting = null
                                }
                                .onFailure { deleteError = it.message ?: strings.actionFailed }
                            deleteBusy = false
                        }
                    },
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(enabled = !deleteBusy, onClick = { deleting = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@Composable
private fun AddContactDialog(
    busy: Boolean,
    error: String?,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onSubmit: (phone: String, firstName: String, lastName: String) -> Unit,
) {
    var phone by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    val phoneCheck = ContactRules.validatePhone(phone)
    val firstCheck = ContactRules.validateFirstName(firstName)
    val lastCheck = ContactRules.validateLastName(lastName)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.addContactTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TelegramField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text(strings.contactPhone) },
                    enabled = !busy,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (phone.isNotBlank() && phoneCheck is PhoneValidation.Invalid) {
                    Text(
                        text = strings.invalidPhone,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TelegramField(
                    value = firstName,
                    onValueChange = { firstName = it },
                    label = { Text(strings.contactFirstName) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (firstName.isNotBlank() && firstCheck is NameValidation.Invalid) {
                    Text(
                        text = strings.invalidName,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TelegramField(
                    value = lastName,
                    onValueChange = { lastName = it },
                    label = { Text(strings.contactLastName) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (lastName.isNotBlank() && lastCheck is NameValidation.Invalid) {
                    Text(
                        text = strings.invalidName,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (error != null) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy &&
                    phoneCheck is PhoneValidation.Valid &&
                    firstCheck is NameValidation.Valid &&
                    lastCheck is NameValidation.Valid,
                onClick = {
                    val normalizedPhone = (phoneCheck as PhoneValidation.Valid).phone
                    val normalizedFirst = (firstCheck as NameValidation.Valid).name
                    val normalizedLast = (lastCheck as NameValidation.Valid).name
                    onSubmit(normalizedPhone, normalizedFirst, normalizedLast)
                },
            ) {
                Text(strings.add)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(strings.cancel)
            }
        },
    )
}

private fun contactInitial(name: String): String {
    val codePoint = name.trim().takeIf { it.isNotEmpty() }?.codePointAt(0) ?: return "#"
    return if (Character.isLetter(codePoint)) String(Character.toChars(codePoint)).uppercase() else "#"
}
