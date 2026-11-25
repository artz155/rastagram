package com.ayurust.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ayurust.app.ui.components.TelegramField
import com.ayurust.app.ui.components.TelegramPrimaryButton
import com.ayurust.app.ui.components.TelegramWizardFooter
import com.ayurust.app.ui.components.TelegramWizardTitle
import com.ayurust.ui.strings.LocalUiStrings

/**
 * Creates a broadcast channel.
 *
 * [creating], [createError] and [onCreate] are owned by the chat list view
 * model so the request survives configuration changes and the app can open the
 * new chat through the same flow as a resolved username chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelCreateScreen(
    creating: Boolean,
    createError: String?,
    onBack: () -> Unit,
    onCreate: (String, String) -> Unit,
    onDismissError: () -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var about by rememberSaveable { mutableStateOf("") }
    val strings = LocalUiStrings.current
    val canCreate = title.isNotBlank() && !creating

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
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                TelegramWizardTitle(strings.newChannelTitle, Icons.Filled.Campaign)
                TelegramField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(strings.channelName) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                TelegramField(
                    value = about,
                    onValueChange = { about = it },
                    label = { Text(strings.channelDescription) },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
                createError?.let { message ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = strings.channelCreateFailed,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (message.isNotBlank()) {
                            Text(
                                text = message,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(
                            onClick = {
                                onDismissError()
                                onCreate(title.trim(), about.trim())
                            },
                        ) { Text(strings.retry) }
                    }
                }
            }
            TelegramWizardFooter {
                TelegramPrimaryButton(
                    onClick = { onCreate(title.trim(), about.trim()) },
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
                        Spacer(Modifier.size(10.dp))
                        Text(strings.creating)
                    } else {
                        Text(strings.createChannel)
                    }
                }
            }
        }
    }
}
