package com.ayurust.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ShareCompat
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramProfileAction
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.CommonChat
import com.ayurust.data.model.Presence
import com.ayurust.data.model.UserProfile
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The shared UiStrings table gains no keys for this screen yet: the labels it
// does not already provide stay local so another screen can extend it
// independently.
private const val SHARE_CONTACT_LABEL = "Share contact"
private const val NO_BIO_LABEL = "(no bio)"
private const val PROFILE_LOAD_FAILED_LABEL = "Could not load profile"
private const val MUTE_FAILED_LABEL = "Could not update notifications"
/** How long the copy icon shows a check after a tap. */
private const val COPIED_FEEDBACK_MS = 1_500L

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
    onOpenChat: (Long, String) -> Unit = { _, _ -> },
    onOpenMessage: (Long, Long, String) -> Unit = { _, _, _ -> },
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
    var avatarLoading by remember(chatId) { mutableStateOf(false) }
    var avatarViewer by remember(chatId) { mutableStateOf(false) }
    var muteBusy by remember(chatId) { mutableStateOf(false) }
    // The dialog row may be outside the paged chat list (deep link), so the
    // result of the last toggle wins over `chat.muted` until this screen closes.
    var mutedOverride by remember(chatId) { mutableStateOf<Boolean?>(null) }
    val muted = mutedOverride ?: chat?.muted ?: false
    var blockedOverride by remember(chatId) { mutableStateOf<Boolean?>(null) }
    var blockBusy by remember(chatId) { mutableStateOf(false) }
    var blockConfirm by remember(chatId) { mutableStateOf(false) }
    var contactOverride by remember(chatId) { mutableStateOf<Boolean?>(null) }
    var contactBusy by remember(chatId) { mutableStateOf(false) }
    var reportConfirm by remember(chatId) { mutableStateOf(false) }
    var reportBusy by remember(chatId) { mutableStateOf(false) }
    var common by remember(chatId) { mutableStateOf<List<CommonChat>>(emptyList()) }
    var commonFailed by remember(chatId) { mutableStateOf(false) }

    LaunchedEffect(chatId, attempt) {
        val result = container.telegramRepository.commonChats(chatId)
        common = result.getOrDefault(emptyList())
        commonFailed = result.isFailure
    }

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
        avatarLoading = true
        val file = File(container.appContext.cacheDir, "avatars/$chatId.jpg")
        avatar = withContext(Dispatchers.IO) {
            if (!file.isFile || file.length() == 0L) {
                runCatching {
                    container.telegramRepository.downloadAvatar(chatId, file.absolutePath)
                        .getOrDefault(false)
                }
            }
            val decoded = if (file.isFile && file.length() > 0L) {
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            } else {
                null
            }
            // A truncated cache entry must not persist as a permanent blank.
            if (decoded == null && file.isFile) file.delete()
            decoded
        }
        avatarLoading = false
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (profile == null) {
                TopAppBar(
                    title = { Text(strings.profile) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = strings.back,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                )
            }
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
                    container = container,
                    chatId = chatId,
                    chatKind = chat?.kind,
                    profile = current,
                    avatar = avatar,
                    avatarLoading = avatarLoading,
                    avatarColor = chat?.avatarColor ?: 0,
                    muted = muted,
                    muteBusy = muteBusy,
                    blocked = blockedOverride ?: current.blocked,
                    blockBusy = blockBusy,
                    isContact = contactOverride ?: current.isContact,
                    contactBusy = contactBusy,
                    commonChats = common,
                    commonFailed = commonFailed,
                    strings = strings,
                    onSendMessage = onSendMessage,
                    onOpenChat = onOpenChat,
                    onOpenMessage = onOpenMessage,
                    onAvatarClick = { avatarViewer = true },
                    onBack = onBack,
                    onBlockClick = { blockConfirm = true },
                    onReport = { reportConfirm = true },
                    reportBusy = reportBusy,
                    onToggleContact = {
                        val adding = !(contactOverride ?: current.isContact)
                        if (adding && current.phone.isNullOrBlank()) {
                            scope.launch { snackbar.showSnackbar(strings.contactNeedsPhone) }
                        } else {
                            scope.launch {
                                contactBusy = true
                                val parts = current.name.trim().split(' ', limit = 2)
                                val result = if (adding) {
                                    container.telegramRepository.addContact(
                                        chatId,
                                        parts.firstOrNull().orEmpty(),
                                        parts.getOrNull(1).orEmpty(),
                                        current.phone.orEmpty(),
                                    )
                                } else {
                                    container.telegramRepository.deleteContact(chatId)
                                }
                                result
                                    .onSuccess { contactOverride = adding }
                                    .onFailure {
                                        snackbar.showSnackbar(strings.actionFailed)
                                    }
                                contactBusy = false
                            }
                        }
                    },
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

    if (avatarViewer && avatar != null) {
        Dialog(
            onDismissRequest = { avatarViewer = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .clickable { avatarViewer = false },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = avatar!!,
                    contentDescription = strings.photos,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
    if (reportConfirm) {
        AlertDialog(
            onDismissRequest = { if (!reportBusy) reportConfirm = false },
            title = { Text(strings.reportSpam) },
            text = { Text(strings.reportSpamText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            reportBusy = true
                            container.telegramRepository.reportSpam(chatId)
                                .onSuccess { snackbar.showSnackbar(strings.reportSpamSent) }
                                .onFailure { snackbar.showSnackbar(strings.actionFailed) }
                            reportBusy = false
                            reportConfirm = false
                        }
                    },
                ) { Text(strings.reportSpam) }
            },
            dismissButton = {
                TextButton(onClick = { reportConfirm = false }) { Text(strings.cancel) }
            },
        )
    }

    if (blockConfirm) {
        val blocked = blockedOverride ?: profile?.blocked ?: false
        AlertDialog(
            onDismissRequest = { blockConfirm = false },
            title = { Text(if (blocked) strings.unblockUser else strings.blockConfirmTitle) },
            text = { Text(if (blocked) strings.unblockConfirmText else strings.blockConfirmText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        blockConfirm = false
                        val target = !blocked
                        scope.launch {
                            blockBusy = true
                            container.telegramRepository.setBlocked(chatId, target)
                                .onSuccess {
                                    blockedOverride = target
                                    snackbar.showSnackbar(
                                        if (target) strings.blockUser else strings.unblockUser,
                                    )
                                }
                                .onFailure { snackbar.showSnackbar(strings.actionFailed) }
                            blockBusy = false
                        }
                    },
                ) { Text(if (blocked) strings.unblockUser else strings.blockUser) }
            },
            dismissButton = {
                TextButton(onClick = { blockConfirm = false }) { Text(strings.cancel) }
            },
        )
    }
}

private fun presenceText(
    presence: Presence,
    strings: com.ayurust.ui.strings.UiStrings,
): String? = when (presence) {
    Presence.Online -> strings.online
    is Presence.Offline -> {
        val minutes = ((System.currentTimeMillis() / 1000 - presence.wasOnline) / 60)
            .coerceAtLeast(0)
        when {
            minutes < 1 -> strings.online
            minutes < 60 -> String.format(strings.lastSeenMinutes, minutes)
            minutes < 1_440 -> String.format(strings.lastSeenHours, minutes / 60)
            else -> String.format(strings.lastSeenDays, minutes / 1_440)
        }
    }
    Presence.Recently -> strings.lastSeenRecently
    Presence.LastWeek -> strings.lastSeenWeek
    Presence.LastMonth -> strings.lastSeenMonth
    Presence.Unknown -> null
}

@Composable
private fun ProfileContent(
    container: AppContainer,
    chatId: Long,
    chatKind: ChatKind?,
    profile: UserProfile,
    avatar: ImageBitmap?,
    avatarLoading: Boolean,
    avatarColor: Int,
    muted: Boolean,
    muteBusy: Boolean,
    blocked: Boolean,
    blockBusy: Boolean,
    isContact: Boolean,
    contactBusy: Boolean,
    commonChats: List<CommonChat>,
    commonFailed: Boolean,
    strings: UiStrings,
    onSendMessage: () -> Unit,
    onOpenChat: (Long, String) -> Unit,
    onOpenMessage: (Long, Long, String) -> Unit,
    onAvatarClick: () -> Unit,
    onBack: () -> Unit,
    onBlockClick: () -> Unit,
    onToggleContact: () -> Unit,
    onReport: () -> Unit,
    reportBusy: Boolean,
    onToggleMute: () -> Unit,
) {
    val context = LocalContext.current
    val actions = profileActions(profile, chatId, chatKind)
    val phone = actions.phone
    val username = actions.username
    val share = actions.share
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (avatar != null) 340.dp else 260.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = avatar != null, onClick = onAvatarClick),
                contentAlignment = Alignment.Center,
            ) {
                if (avatar != null) {
                    Image(
                        bitmap = avatar!!,
                        contentDescription = strings.photos,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        MaterialTheme.colorScheme.surface,
                                    ),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        InitialsAvatar(title = profile.name, color = avatarColor, size = 112.dp)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to androidx.compose.ui.graphics.Color.Transparent,
                            0.5f to androidx.compose.ui.graphics.Color.Transparent,
                            1f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.78f),
                        ),
                    ),
            )
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(8.dp)
                    .background(
                        androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f),
                        CircleShape,
                    ),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = strings.back,
                    tint = androidx.compose.ui.graphics.Color.White,
                )
            }
            if (avatarLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center).size(28.dp),
                    strokeWidth = 2.dp,
                    color = androidx.compose.ui.graphics.Color.White,
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = androidx.compose.ui.graphics.Color.White,
                    )
                    if (profile.premium) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(50),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(strings.premium, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                presenceText(profile.presence, strings)?.let { presence ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Shield,
                            contentDescription = null,
                            tint = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.86f),
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = presence,
                            style = MaterialTheme.typography.bodyMedium,
                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.86f),
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                .padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 12.dp),
        ) {
            if (actions.canMessage) {
                TelegramProfileAction(
                    label = strings.contactWrite,
                    icon = Icons.AutoMirrored.Filled.Send,
                    modifier = Modifier.weight(1f),
                    onClick = onSendMessage,
                )
            }
            TelegramProfileAction(
                label = if (muted) strings.unmute else strings.mute,
                icon = if (muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                modifier = Modifier.weight(1f),
                enabled = !muteBusy,
                onClick = onToggleMute,
            )
            if (actions.canBlock) {
                TelegramProfileAction(
                    label = if (blocked) strings.unblockUser else strings.blockUser,
                    icon = Icons.Filled.Block,
                    modifier = Modifier.weight(1f),
                    enabled = !blockBusy,
                    onClick = onBlockClick,
                )
            }
            if (share != null) {
                TelegramProfileAction(
                    label = SHARE_CONTACT_LABEL,
                    icon = Icons.Filled.Share,
                    modifier = Modifier.weight(1f),
                    onClick = { shareProfile(context, share) },
                )
            }
        }
        TelegramSectionGap()
        TelegramSectionHeader(strings.profile)
        if (phone != null) {
            CopyProfileRow(
                title = phone,
                subtitle = strings.phoneNumber,
                onCopy = { copyToClipboard(context, strings.phoneNumber, phone) },
            )
        }
        if (username != null) {
            CopyProfileRow(
                title = username,
                subtitle = strings.username,
                onCopy = { copyToClipboard(context, strings.username, username) },
            )
        }
        TelegramSettingsRow(title = profile.bio.ifBlank { NO_BIO_LABEL }, subtitle = strings.bio, divider = false)
        ProfilePhotosRow(container = container, userId = profile.userId)
        TelegramSettingsRow(
            title = strings.reportSpam,
            icon = Icons.Filled.Report,
            tone = TelegramTileTone.Red,
            enabled = !reportBusy,
            onClick = onReport,
        )
        if (actions.showContactAction) {
            TelegramSettingsRow(
                title = if (isContact) strings.deleteContact else strings.addContact,
                icon = Icons.Filled.PersonAdd,
                enabled = !contactBusy,
                divider = false,
                onClick = onToggleContact,
            )
        }
        ProfileSavedMusicSection(container = container, userId = chatId)
        if (actions.showSharedMedia) {
            TelegramSectionGap()
            SharedMediaSection(
                container = container,
                chatId = chatId,
                onOpenMessage = { messageId -> onOpenMessage(chatId, messageId, profile.name) },
            )
        }
        if (commonChats.isNotEmpty() || !commonFailed) {
            TelegramSectionGap()
            TelegramSectionHeader(strings.commonChats)
            if (commonChats.isEmpty()) {
                TelegramSettingsRow(title = strings.commonChatsEmpty, divider = false)
            } else {
                commonChats.forEachIndexed { index, chat ->
                    TelegramSettingsRow(
                        title = chat.title,
                        subtitle = if (chat.kind == ChatKind.CHANNEL) strings.channel else strings.group,
                        icon = if (chat.kind == ChatKind.CHANNEL) Icons.Filled.Campaign else Icons.Filled.Group,
                        divider = index != commonChats.lastIndex,
                        onClick = { onOpenChat(chat.id, chat.title) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CopyProfileRow(
    title: String,
    subtitle: String,
    onCopy: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var copied by remember(title) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_FEEDBACK_MS)
            copied = false
        }
    }
    val copy = {
        onCopy()
        copied = true
    }
    TelegramSettingsRow(
        title = title,
        subtitle = subtitle,
        onClick = copy,
        trailing = {
            IconButton(onClick = copy) {
                Icon(
                    imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                    contentDescription = strings.copy,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    )
}

/** Copies through the platform clipboard, which also shows the system toast. */
private fun copyToClipboard(
    context: android.content.Context,
    label: String,
    value: String,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
}

/** Opens the system share sheet with the peer's `t.me` link or phone number. */
private fun shareProfile(context: android.content.Context, share: ProfileShare) {
    ShareCompat.IntentBuilder(context)
        .setType("text/plain")
        .setSubject(share.subject)
        .setText(share.text)
        .setChooserTitle(SHARE_CONTACT_LABEL)
        .startChooser()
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
