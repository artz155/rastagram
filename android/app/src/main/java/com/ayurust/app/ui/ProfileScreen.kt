package com.ayurust.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch

/** Account overview with live profile fields and an initials avatar. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    container: com.ayurust.app.AppContainer,
    me: String?,
    profile: com.ayurust.data.model.SelfProfile? = null,
    onOpenSettings: () -> Unit,
    onOpenPlugins: () -> Unit,
    onLogout: () -> Unit,
) {
    var confirmLogout by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf("") }
    var editBio by remember { mutableStateOf("") }
    var editError by remember { mutableStateOf<String?>(null) }
    var localName by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val strings = LocalUiStrings.current
    val displayName = localName ?: profile?.name?.trim().orEmpty()
        .ifBlank { me?.trim().orEmpty() }
        .ifBlank { strings.telegramAccount }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { TopAppBar(title = { Text(strings.profile) }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            TelegramProfileHeader(
                title = displayName,
                username = profile?.username?.trim()?.trimStart('@')
                    ?.takeIf { it.isNotEmpty() }?.let { "@$it" },
                subtitle = profile?.phone?.trim()?.takeIf { it.isNotEmpty() } ?: strings.ayuRustCore,
                badge = {
                    if (profile?.premium == true) {
                        Surface(
                            modifier = Modifier.padding(top = 8.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = strings.premium,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }
                },
            ) {
                InitialsAvatar(title = displayName, color = 0xFF3390EC.toInt(), size = 96.dp)
            }
            TelegramSectionGap()
            TelegramSectionHeader(strings.telegramAccount)
            TelegramSettingsRow(
                icon = Icons.Filled.Edit,
                title = strings.editProfile,
                subtitle = strings.editProfileSubtitle,
                onClick = {
                    editName = displayName
                    editBio = ""
                    editError = null
                    editOpen = true
                },
            )
            TelegramSettingsRow(
                icon = Icons.Filled.Settings,
                title = strings.settings,
                subtitle = strings.settingsSubtitle,
                onClick = onOpenSettings,
            )
            TelegramSettingsRow(
                icon = Icons.Filled.Extension,
                title = strings.plugins,
                subtitle = strings.pluginsSubtitle,
                tone = TelegramTileTone.Green,
                divider = false,
                onClick = onOpenPlugins,
            )
            TelegramSectionGap()
            TelegramSettingsRow(
                icon = Icons.AutoMirrored.Filled.Logout,
                title = strings.logout,
                subtitle = strings.logoutSubtitle,
                tone = TelegramTileTone.Red,
                divider = false,
                onClick = { confirmLogout = true },
            )
        }
}
    if (editOpen) {
        AlertDialog(
            onDismissRequest = { editOpen = false },
            title = { Text(strings.editProfile) },
            text = {
                Column {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text(strings.name) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editBio,
                        onValueChange = { editBio = it },
                        label = { Text(strings.bio) },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    editError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = editName.isNotBlank(),
                    onClick = {
                        val parts = editName.trim().split(' ', limit = 2)
                        val first = parts.firstOrNull().orEmpty()
                        val last = parts.getOrNull(1).orEmpty()
                        scope.launch {
                            container.telegramRepository
                                .updateProfile(first, last, editBio.trim())
                                .onSuccess {
                                    localName = editName.trim()
                                    editOpen = false
                                }
                                .onFailure { editError = it.message ?: strings.couldNotSave }
                        }
                    },
                ) { Text(strings.save) }
            },
            dismissButton = {
                TextButton(onClick = { editOpen = false }) { Text(strings.cancel) }
            },
        )
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(strings.logoutConfirmTitle) },
            text = { Text(strings.logoutConfirmText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLogout = false
                        onLogout()
                    },
                ) { Text(strings.signOut) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text(strings.cancel) }
            },
        )
    }
}
