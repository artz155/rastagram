package com.ayurust.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.UserProfile
import com.ayurust.ui.components.InitialsAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The shared UiStrings table gains no keys for this screen yet: the labels it
// does not already provide stay local so another screen can extend it
// independently.
private const val SEND_MESSAGE_LABEL = "Send message"
private const val NO_BIO_LABEL = "(no bio)"
private const val USERNAME_LABEL = "Username"
private const val PROFILE_LOAD_FAILED_LABEL = "Could not load profile"
private const val MUTE_FAILED_LABEL = "Could not update notifications"

/**
 * Profile of another account: avatar, name, username, phone, bio and premium
 * status, plus the actions that make sense from a private conversation.
 * Groups and channels never reach this screen; they keep [ChatInfoScreen].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfileScreen(
    container: AppContainer,
    chatId: Long,
    onBack: () -> Unit,
    onSendMessage: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val chatState by container.chatRepository.state.collectAsState()
    val chat = chatState.chats.firstOrNull { it.id == chatId }

    var profile by remember(chatId) { mutableStateOf<UserProfile?>(null) }
    var loading by remember(chatId) { mutableStateOf(true) }
    var error by remember(chatId) { mutableStateOf<String?>(null) }
    var attempt by remember(chatId) { mutableIntStateOf(0) }
    var avatar by remember(chatId) { mutableStateOf<ImageBitmap?>(null) }
    var muteBusy by remember(chatId) { mutableStateOf(false) }
    // The dialog row may be outside the paged chat list (deep link), so the
    // result of the last toggle wins over `chat.muted` until this screen closes.
    var mutedOverride by remember(chatId) { mutableStateOf<Boolean?>(null) }
    val muted = mutedOverride ?: chat?.muted ?: false

    LaunchedEffect(chatId, attempt) {
        loading = true
        error = null
        container.telegramRepository.userProfile(chatId)
            .onSuccess { loaded ->
                profile = loaded
                loading = false
            }
            .onFailure { failure ->
                error = failure.message?.takeIf { it.isNotBlank() } ?: PROFILE_LOAD_FAILED_LABEL
                loading = false
            }
    }

    // The Rust session caches the resolved peer while fetching the profile, so
    // the photo can be downloaded immediately afterwards. A failure only keeps
    // the initials avatar, never an error screen.
    LaunchedEffect(profile?.userId) {
        if (profile == null || avatar != null) return@LaunchedEffect
        val file = File(container.appContext.cacheDir, "avatars/$chatId.jpg")
        avatar = withContext(Dispatchers.IO) {
            if (!file.isFile || file.length() == 0L) {
                runCatching {
                    container.telegramRepository.downloadAvatar(chatId, file.absolutePath)
                        .getOrDefault(false)
                }
            }
            if (file.isFile && file.length() > 0L) {
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            } else {
                null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.profile) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val current = profile
            when {
                current != null -> ProfileContent(
                    profile = current,
                    avatar = avatar,
                    avatarColor = chat?.avatarColor ?: 0,
                    muted = muted,
                    muteBusy = muteBusy,
                    strings = strings,
                    onSendMessage = onSendMessage,
                    onToggleMute = {
                        val target = !muted
                        scope.launch {
                            muteBusy = true
                            container.telegramRepository.setMuted(chatId, target)
                                .onSuccess {
                                    mutedOverride = target
                                    container.chatRepository.refresh()
                                }
                                .onFailure { snackbar.showSnackbar(MUTE_FAILED_LABEL) }
                            muteBusy = false
                        }
                    },
                )
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> ErrorContent(
                    message = error ?: PROFILE_LOAD_FAILED_LABEL,
                    retryLabel = strings.retry,
                    onRetry = { attempt += 1 },
                )
            }
        }
    }
}

@Composable
private fun ProfileContent(
    profile: UserProfile,
    avatar: ImageBitmap?,
    avatarColor: Int,
    muted: Boolean,
    muteBusy: Boolean,
    strings: UiStrings,
    onSendMessage: () -> Unit,
    onToggleMute: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (avatar != null) {
                Image(
                    bitmap = avatar,
                    contentDescription = null,
                    modifier = Modifier
                        .size(104.dp)
                        .clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
            } else {
                InitialsAvatar(title = profile.name, color = avatarColor, size = 104.dp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = profile.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        val username = profile.username?.trim()?.trimStart('@')
        if (!username.isNullOrEmpty()) {
            Text(
                text = "@$username",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (profile.premium) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(50),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(strings.premium, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        ProfileDetails(profile, strings)
        Spacer(Modifier.height(20.dp))
        Text(
            text = strings.bio,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = profile.bio.ifBlank { NO_BIO_LABEL },
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onSendMessage, modifier = Modifier.fillMaxWidth()) {
            Text(SEND_MESSAGE_LABEL)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onToggleMute,
            enabled = !muteBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                if (muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(if (muted) strings.unmute else strings.mute)
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun ProfileDetails(profile: UserProfile, strings: UiStrings) {
    val phone = profile.phone?.trim()
    val username = profile.username?.trim()?.trimStart('@')
    if (phone.isNullOrEmpty() && username.isNullOrEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(Modifier.padding(vertical = 4.dp)) {
            if (!phone.isNullOrEmpty()) {
                DetailRow(label = strings.phoneNumber, value = phone)
            }
            if (!username.isNullOrEmpty() && !phone.isNullOrEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            if (!username.isNullOrEmpty()) {
                DetailRow(label = USERNAME_LABEL, value = "@$username")
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ErrorContent(message: String, retryLabel: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(retryLabel) }
    }
}
