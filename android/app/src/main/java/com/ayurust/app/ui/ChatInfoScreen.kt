package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramProfileAction
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.Participant
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.components.formatListTimestamp
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.humanizeAdminAction
import kotlinx.coroutines.launch

/**
 * Basic chat info: the local dialog row, its kind and the actions that do not
 * need extra network data (mute, pin, clear history, delete).
 */
private fun ttlLabel(seconds: Long, strings: com.ayurust.ui.strings.UiStrings): String = when {
    seconds <= 0L -> strings.autoDeleteOff
    seconds < 86_400L -> "${seconds / 3_600} h"
    seconds < 604_800L -> strings.autoDeleteDay
    seconds < 2_592_000L -> strings.autoDeleteWeek
    else -> strings.autoDeleteMonth
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInfoScreen(
    container: AppContainer,
    chatId: Long,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenUser: (Long) -> Unit = {},
    onOpenMessage: (Long) -> Unit = {},
    onChatUpdated: (String) -> Unit = {},
    avatarPath: String? = null,
    avatarVersion: Int = 0,
    onAvatarUpdated: () -> Unit = {},
    onNeedAvatar: (Long) -> Unit = {},
    onOpenStats: (Long, String) -> Unit = { _, _ -> },
) {
    var chat by remember(chatId) { mutableStateOf<Chat?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var leaveBusy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var inviteName by remember { mutableStateOf("") }
    var inviteBusy by remember { mutableStateOf(false) }
    var members by remember(chatId) { mutableStateOf<List<Participant>>(emptyList()) }
    var membersLoading by remember(chatId) { mutableStateOf(false) }
    var membersFailed by remember(chatId) { mutableStateOf(false) }
    var membersReload by remember(chatId) { mutableIntStateOf(0) }
    var membersQuery by remember(chatId) { mutableStateOf("") }
    var groupPermissions by remember(chatId) {
        mutableStateOf<com.ayurust.data.model.GroupPermissions?>(null)
    }
    var joinRequests by remember(chatId) {
        mutableStateOf<List<com.ayurust.data.model.JoinRequest>>(emptyList())
    }
    var joinRequestsLoading by remember(chatId) { mutableStateOf(false) }
    var joinRequestsFailed by remember(chatId) { mutableStateOf(false) }
    var joinRequestsReload by remember(chatId) { mutableIntStateOf(0) }
    var joinRequestBusy by remember(chatId) { mutableStateOf<Long?>(null) }
    var joinRequestError by remember(chatId) { mutableStateOf(false) }
    var adminLog by remember(chatId) {
        mutableStateOf<List<com.ayurust.data.model.AdminLogEntry>>(emptyList())
    }
    var adminLogLoading by remember(chatId) { mutableStateOf(false) }
    var adminLogFailed by remember(chatId) { mutableStateOf(false) }
    var adminLogReload by remember(chatId) { mutableIntStateOf(0) }
    var invites by remember(chatId) {
        mutableStateOf<List<com.ayurust.data.model.InviteLink>>(emptyList())
    }
    var invitesLoading by remember(chatId) { mutableStateOf(false) }
    var invitesFailed by remember(chatId) { mutableStateOf(false) }
    var invitesReload by remember(chatId) { mutableIntStateOf(0) }
    var inviteActionLink by remember(chatId) { mutableStateOf<String?>(null) }
    var inviteActionError by remember(chatId) { mutableStateOf(false) }
    var showCreateInvite by remember { mutableStateOf(false) }
    var inviteTitleDraft by remember { mutableStateOf("") }
    var inviteExpiryDraft by remember { mutableStateOf<Long?>(null) }
    var inviteUsageDraft by remember { mutableStateOf<Long?>(null) }
    var inviteCreateBusy by remember { mutableStateOf(false) }
    var inviteCreateError by remember { mutableStateOf(false) }
    var inviteRevokeTarget by remember {
        mutableStateOf<com.ayurust.data.model.InviteLink?>(null)
    }
    var inviteRevokeBusy by remember { mutableStateOf(false) }
    var managedMember by remember { mutableStateOf<Participant?>(null) }
    var memberBusy by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf(false) }
    var showEditInfo by remember { mutableStateOf(false) }
    var titleDraft by remember { mutableStateOf("") }
    var aboutDraft by remember { mutableStateOf("") }
    var editInfoBusy by remember { mutableStateOf(false) }
    var editInfoError by remember { mutableStateOf(false) }
    var showSlowMode by remember { mutableStateOf(false) }
    var slowModeBusy by remember { mutableStateOf(false) }
    var soundOn by remember(chatId) { mutableStateOf(true) }
    var vibrationOn by remember(chatId) { mutableStateOf(true) }
    var previewOn by remember(chatId) { mutableStateOf(true) }
    var ttlSeconds by remember(chatId) { mutableStateOf(0L) }
    var showTtl by remember(chatId) { mutableStateOf(false) }
    var ttlBusy by remember(chatId) { mutableStateOf(false) }
    var confirmClear by remember(chatId) { mutableStateOf(false) }
    var clearBusy by remember(chatId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    // Expiry labels are relative; the screen is short-lived enough that a
    // composition-time snapshot is accurate to the minute.
    val nowSeconds = System.currentTimeMillis() / 1_000
    val avatarPicker = rememberAvatarPhotoPicker(
        container = container,
        chatId = chatId,
        onUploaded = {
            onAvatarUpdated()
            android.widget.Toast.makeText(
                context,
                strings.avatarUpdated,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        },
    )
    LaunchedEffect(avatarPicker.error) {
        avatarPicker.error?.let { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(chatId) {
        // The info screen can be opened for a chat the list never rendered, so
        // ask for its avatar when the cache has nothing to show yet.
        if (avatarPath == null) onNeedAvatar(chatId)
    }

    LaunchedEffect(chatId) {
        chat = container.chatRepository.state.value.chats.firstOrNull { it.id == chatId }
        val prefs = container.chatNotifications.load(chatId)
        soundOn = prefs.sound
        vibrationOn = prefs.vibrate
        previewOn = prefs.preview
    }

    val membersVisible = chat?.kind == ChatKind.GROUP || chat?.kind == ChatKind.CHANNEL
    // Join requests and the admin log exist only for channels and megagroups
    // (ChatKind.CHANNEL in this app); basic groups have neither.
    val adminSectionsVisible = chat?.kind == ChatKind.CHANNEL
    // Invite management follows the same gate as "edit chat info": channels
    // need the admin probe, basic groups rely on the server to reject a
    // non-admin. The list read then hides the section when it fails.
    val canEditInfo = chat != null && membersVisible &&
        (chat?.kind != ChatKind.CHANNEL || groupPermissions?.isAdmin != false)
    val invitesVisible = canEditInfo
    LaunchedEffect(chatId) {
        ttlSeconds = container.telegramRepository.chatTtl(chatId).getOrDefault(0L)
    }
    LaunchedEffect(chatId, membersVisible, membersReload) {
        if (!membersVisible) return@LaunchedEffect
        membersLoading = true
        membersFailed = false
        container.telegramRepository.participants(chatId)
            .onSuccess { members = it }
            .onFailure { membersFailed = true }
        membersLoading = false
    }
    LaunchedEffect(chatId, membersVisible) {
        if (!membersVisible) return@LaunchedEffect
        // A failed lookup leaves the section hidden: showing "No" for every
        // action would claim restrictions that may not exist.
        container.telegramRepository.groupPermissions(chatId)
            .onSuccess { groupPermissions = it }
            .onFailure { groupPermissions = null }
    }
    // Join requests and the admin log are admin-only reads. Telegram answers a
    // non-admin with an error, so a failure keeps the section hidden instead of
    // claiming there is nothing to review.
    LaunchedEffect(chatId, adminSectionsVisible, joinRequestsReload) {
        if (!adminSectionsVisible) return@LaunchedEffect
        joinRequestsLoading = true
        container.telegramRepository.joinRequests(chatId)
            .onSuccess {
                joinRequests = it
                joinRequestsFailed = false
            }
            .onFailure { joinRequestsFailed = true }
        joinRequestsLoading = false
    }
    LaunchedEffect(chatId, adminSectionsVisible, adminLogReload) {
        if (!adminSectionsVisible) return@LaunchedEffect
        adminLogLoading = true
        container.telegramRepository.adminLog(chatId)
            .onSuccess {
                adminLog = it
                adminLogFailed = false
            }
            .onFailure { adminLogFailed = true }
        adminLogLoading = false
    }
    // Invite links are administrator data: a failed read hides the section
    // instead of claiming the chat has no links.
    LaunchedEffect(chatId, invitesVisible, invitesReload) {
        if (!invitesVisible) return@LaunchedEffect
        invitesLoading = true
        container.telegramRepository.exportedInvites(chatId)
            .onSuccess {
                invites = it
                invitesFailed = false
            }
            .onFailure { invitesFailed = true }
        invitesLoading = false
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(strings.chatInfo) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            val current = chat
            val kind = when (current?.kind) {
                ChatKind.PRIVATE -> strings.privateChat
                ChatKind.GROUP -> strings.group
                ChatKind.CHANNEL -> strings.channel
                ChatKind.SAVED_MESSAGES -> strings.savedMessages
                ChatKind.SECRET -> strings.secretChat
                null -> null
            }
            TelegramProfileHeader(
                title = current?.displayTitle ?: strings.chat,
                subtitle = kind,
            ) {
                // Basic groups have no admin probe (the server is the authority),
                // channels hide the action for members, matching "edit info".
                val canChangePhoto = membersVisible &&
                    (current?.kind != ChatKind.CHANNEL || groupPermissions?.isAdmin != false)
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = canChangePhoto && !avatarPicker.busy,
                            onClickLabel = strings.changePhoto,
                            onClick = avatarPicker::open,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (avatarPath != null) {
                        coil.compose.AsyncImage(
                            model = coil.request.ImageRequest.Builder(context)
                                .data(java.io.File(avatarPath))
                                .memoryCacheKey("chat-avatar-$chatId-$avatarVersion")
                                .build(),
                            contentDescription = current?.displayTitle,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        InitialsAvatar(
                            title = current?.title ?: strings.chat,
                            color = current?.avatarColor ?: 0xFF3390EC.toInt(),
                            size = 96.dp,
                        )
                    }
                    if (avatarPicker.busy) {
                        androidx.compose.material3.Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxSize(),
                        ) {}
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            color = androidx.compose.ui.graphics.Color.White,
                        )
                    }
                }
            }
            if (current != null) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                ) {
                    TelegramProfileAction(
                        icon = Icons.Filled.Search,
                        label = strings.searchInChat,
                        description = strings.searchInChatSubtitle,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenSearch,
                    )
                    TelegramProfileAction(
                        icon = if (current.muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                        label = if (current.muted) strings.unmute else strings.mute,
                        description = strings.muteSubtitle,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                container.telegramRepository.setMuted(current.id, !current.muted)
                                container.chatRepository.refresh()
                                chat = container.chatRepository.state.value.chats
                                    .firstOrNull { it.id == chatId }
                            }
                        },
                    )
                    TelegramProfileAction(
                        icon = Icons.Filled.Delete,
                        label = strings.deleteChat,
                        description = strings.deleteChatSubtitle,
                        modifier = Modifier.weight(1f),
                        destructive = true,
                        onClick = { confirmDelete = true },
                    )
                }
                TelegramSectionGap()
                SharedMediaSection(
                    container = container,
                    chatId = chatId,
                    onOpenMessage = onOpenMessage,
                )
                if (membersVisible) {
                    TelegramSectionGap()
                    TelegramSectionHeader(
                        title = strings.members,
                        trailing = {
                            if (members.isNotEmpty()) {
                                Text(
                                    "${members.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                    )
                    TelegramSettingsRow(
                        icon = Icons.Filled.PersonAdd,
                        title = strings.addMember,
                        subtitle = strings.inviteUsernameHint,
                        onClick = {
                            actionError = false
                            inviteName = ""
                            showInvite = true
                        },
                    )
                    TelegramSettingsRow(
                        icon = Icons.Filled.Link,
                        title = strings.inviteLink,
                        subtitle = strings.inviteLinkDescription,
                        onClick = {
                            actionError = false
                            scope.launch {
                                container.telegramRepository.exportInviteLink(chatId)
                                    .onSuccess { link ->
                                        clipboard.setText(AnnotatedString(link))
                                        android.widget.Toast.makeText(
                                            context,
                                            strings.linkCopied,
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                    .onFailure { actionError = true }
                            }
                        },
                    )
                    if (members.isNotEmpty()) {
                        OutlinedTextField(
                            value = membersQuery,
                            onValueChange = { membersQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            placeholder = { Text(strings.findMembers) },
                            singleLine = true,
                            leadingIcon = {
                                Icon(Icons.Filled.Search, contentDescription = null)
                            },
                        )
                    }
                    when {
                        membersLoading -> Box(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }

                        membersFailed -> TelegramSettingsRow(
                            title = strings.membersUnavailable,
                            subtitle = strings.retry,
                            tone = TelegramTileTone.Red,
                            divider = false,
                            onClick = { membersReload += 1 },
                        )

                        members.isEmpty() -> TelegramSettingsRow(
                            title = strings.membersEmpty,
                            divider = false,
                        )

                        else -> {
                            val query = membersQuery.trim().lowercase()
                            val visible = if (query.isEmpty()) {
                                members
                            } else {
                                members.filter { member ->
                                    member.name.lowercase().contains(query) ||
                                        member.username?.lowercase()?.contains(query) == true
                                }
                            }
                            if (visible.isEmpty()) {
                                TelegramSettingsRow(
                                    title = strings.membersEmpty,
                                    divider = false,
                                )
                            } else {
                                visible.forEachIndexed { index, member ->
                                    MemberRow(
                                        name = member.name,
                                        username = member.username,
                                        divider = index != visible.lastIndex,
                                        admin = member.admin,
                                        onClick = { onOpenUser(member.userId) },
                                        onManage = { managedMember = member },
                                    )
                                }
                            }
                        }
                    }
                    TelegramSettingsRow(
                        icon = Icons.AutoMirrored.Filled.Logout,
                        title = strings.leaveChat,
                        tone = TelegramTileTone.Red,
                        divider = false,
                        enabled = !leaveBusy,
                        onClick = {
                            actionError = false
                            confirmLeave = true
                        },
                    )
                }
                // Megagroups are ChatKind.CHANNEL in this app; basic groups
                // have no default member restrictions to report.
                val permissions = groupPermissions
                if (current.kind == ChatKind.CHANNEL && permissions != null) {
                    TelegramSectionGap()
                    TelegramSectionHeader(
                        title = strings.groupPermissionsHeader,
                        trailing = {
                            if (permissions.isAdmin) {
                                Text(
                                    strings.groupPermissionsAdmin,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                    )
                    PermissionRow(
                        title = strings.groupPermissionsPost,
                        allowed = permissions.canPost,
                        strings = strings,
                    )
                    PermissionRow(
                        title = strings.groupPermissionsMedia,
                        allowed = permissions.canSendMedia,
                        strings = strings,
                    )
                    PermissionRow(
                        title = strings.groupPermissionsPolls,
                        allowed = permissions.canCreatePolls,
                        strings = strings,
                        divider = false,
                    )
                }
                if (invitesVisible &&
                    (invitesLoading || !invitesFailed || invites.isNotEmpty())
                ) {
                    TelegramSectionGap()
                    TelegramSectionHeader(
                        title = strings.invitesHeader,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    enabled = !invitesLoading,
                                    onClick = { invitesReload += 1 },
                                ) { Text(strings.adminLogRefresh) }
                                TextButton(
                                    onClick = {
                                        inviteCreateError = false
                                        inviteTitleDraft = ""
                                        inviteExpiryDraft = null
                                        inviteUsageDraft = null
                                        showCreateInvite = true
                                    },
                                ) { Text(strings.invitesCreate) }
                            }
                        },
                    )
                    when {
                        invitesLoading && invites.isEmpty() -> Box(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }

                        invites.isEmpty() -> TelegramSettingsRow(
                            title = strings.invitesEmpty,
                            divider = false,
                        )

                        else -> invites.forEachIndexed { index, invite ->
                            InviteLinkRow(
                                invite = invite,
                                now = nowSeconds,
                                busy = inviteActionLink == invite.link,
                                divider = index != invites.lastIndex || invitesFailed,
                                copyLabel = strings.copyLink,
                                revokeLabel = strings.invitesRevoke,
                                deleteLabel = strings.delete,
                                onCopy = {
                                    clipboard.setText(AnnotatedString(invite.link))
                                    android.widget.Toast.makeText(
                                        context,
                                        strings.linkCopied,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                onRevoke = {
                                    inviteActionError = false
                                    inviteRevokeTarget = invite
                                },
                                onDelete = {
                                    inviteActionError = false
                                    inviteActionLink = invite.link
                                    scope.launch {
                                        container.telegramRepository
                                            .deleteRevokedInvite(chatId, invite.link)
                                            .onSuccess {
                                                invites = invites
                                                    .filterNot { it.link == invite.link }
                                            }
                                            .onFailure { inviteActionError = true }
                                        inviteActionLink = null
                                    }
                                },
                            )
                        }
                    }
                    if (invitesFailed && invites.isNotEmpty()) {
                        TelegramSettingsRow(
                            title = strings.invitesUnavailable,
                            subtitle = strings.retry,
                            tone = TelegramTileTone.Red,
                            divider = false,
                            onClick = { invitesReload += 1 },
                        )
                    } else if (inviteActionError) {
                        TelegramSettingsRow(
                            title = strings.actionFailed,
                            tone = TelegramTileTone.Red,
                            divider = false,
                        )
                    }
                }
                // Statistics exist for broadcast channels and megagroups. In
                // this app both are ChatKind.CHANNEL; basic groups have no
                // statistics report, so the row stays hidden there.
                if (invitesVisible && current.kind == ChatKind.CHANNEL) {
                    TelegramSectionGap()
                    TelegramSettingsRow(
                        icon = Icons.Filled.BarChart,
                        title = strings.chatStats,
                        subtitle = strings.chatStatsSubtitle,
                        divider = false,
                        onClick = { onOpenStats(chatId, current.title) },
                    )
                }
                // Admin-only sections: a failed read (not an admin, no rights)
                // keeps them hidden unless rows from an earlier load remain.
                val joinRequestsVisible = adminSectionsVisible &&
                    (joinRequestsLoading || !joinRequestsFailed || joinRequests.isNotEmpty())
                if (joinRequestsVisible) {
                    TelegramSectionGap()
                    TelegramSectionHeader(
                        title = strings.joinRequestsHeader,
                        trailing = {
                            if (joinRequests.isNotEmpty()) {
                                Text(
                                    "${joinRequests.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                    )
                    when {
                        joinRequestsLoading && joinRequests.isEmpty() -> Box(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }

                        joinRequests.isEmpty() -> TelegramSettingsRow(
                            title = strings.joinRequestsEmpty,
                            divider = false,
                        )

                        else -> {
                            joinRequests.forEachIndexed { index, request ->
                                JoinRequestRow(
                                    name = request.name,
                                    username = request.username,
                                    bio = request.bio,
                                    date = request.date,
                                    approveLabel = strings.joinRequestApprove,
                                    declineLabel = strings.joinRequestDecline,
                                    busy = joinRequestBusy == request.userId,
                                    divider = index != joinRequests.lastIndex || joinRequestsFailed,
                                    onApprove = {
                                        joinRequestError = false
                                        joinRequestBusy = request.userId
                                        scope.launch {
                                            container.telegramRepository
                                                .resolveJoinRequest(chatId, request.userId, true)
                                                .onSuccess {
                                                    // Handled rows are gone even
                                                    // when another admin got there
                                                    // first (false, not an error).
                                                    joinRequests = joinRequests
                                                        .filterNot { it.userId == request.userId }
                                                }
                                                .onFailure { joinRequestError = true }
                                            joinRequestBusy = null
                                        }
                                    },
                                    onDecline = {
                                        joinRequestError = false
                                        joinRequestBusy = request.userId
                                        scope.launch {
                                            container.telegramRepository
                                                .resolveJoinRequest(chatId, request.userId, false)
                                                .onSuccess {
                                                    joinRequests = joinRequests
                                                        .filterNot { it.userId == request.userId }
                                                }
                                                .onFailure { joinRequestError = true }
                                            joinRequestBusy = null
                                        }
                                    },
                                )
                            }
                            if (joinRequestsFailed) {
                                TelegramSettingsRow(
                                    title = strings.joinRequestsUnavailable,
                                    subtitle = strings.retry,
                                    tone = TelegramTileTone.Red,
                                    divider = false,
                                    onClick = { joinRequestsReload += 1 },
                                )
                            } else if (joinRequestError) {
                                TelegramSettingsRow(
                                    title = strings.actionFailed,
                                    tone = TelegramTileTone.Red,
                                    divider = false,
                                )
                            }
                        }
                    }
                }
                val adminLogVisible = adminSectionsVisible &&
                    (adminLogLoading || !adminLogFailed || adminLog.isNotEmpty())
                if (adminLogVisible) {
                    TelegramSectionGap()
                    TelegramSectionHeader(
                        title = strings.adminLogHeader,
                        trailing = {
                            TextButton(
                                enabled = !adminLogLoading,
                                onClick = { adminLogReload += 1 },
                            ) { Text(strings.adminLogRefresh) }
                        },
                    )
                    when {
                        adminLogLoading && adminLog.isEmpty() -> Box(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }

                        adminLog.isEmpty() -> TelegramSettingsRow(
                            title = strings.adminLogEmpty,
                            divider = false,
                        )

                        else -> adminLog.forEachIndexed { index, entry ->
                            TelegramSettingsRow(
                                title = humanizeAdminAction(entry.action, strings),
                                subtitle = adminLogSubtitle(entry),
                                divider = index != adminLog.lastIndex || adminLogFailed,
                            )
                        }
                    }
                    if (adminLogFailed && adminLog.isNotEmpty()) {
                        TelegramSettingsRow(
                            title = strings.adminLogUnavailable,
                            subtitle = strings.retry,
                            tone = TelegramTileTone.Red,
                            divider = false,
                            onClick = { adminLogReload += 1 },
                        )
                    }
                }
                TelegramSectionGap()
                TelegramSectionHeader(strings.chatInfo)
                TelegramSettingsRow(
                    icon = Icons.Filled.Info,
                    title = current.displayTitle,
                    subtitle = kind,
                )
                if (membersVisible) {
                    // Channels know whether the account is an administrator from
                    // the permissions probe; basic groups have no such probe, so
                    // the row stays visible there and the server rejects a
                    // non-admin edit, which the dialog reports without losing
                    // the input.
                    if (canEditInfo) {
                        TelegramSettingsRow(
                            icon = Icons.Filled.Edit,
                            title = strings.editChatInfo,
                            subtitle = current.displayTitle,
                            divider = true,
                            onClick = {
                                editInfoError = false
                                titleDraft = current.title
                                aboutDraft = ""
                                showEditInfo = true
                            },
                        )
                        TelegramSettingsRow(
                            icon = Icons.Filled.PhotoCamera,
                            title = strings.changePhoto,
                            subtitle = if (avatarPicker.busy) {
                                strings.avatarUploading
                            } else {
                                strings.changePhotoSubtitle
                            },
                            enabled = !avatarPicker.busy,
                            divider = current.kind == ChatKind.CHANNEL,
                            onClick = avatarPicker::open,
                        )
                    }
                    // Slow mode is a channel/megagroup setting; basic groups
                    // (ChatKind.GROUP) are rejected by the Rust API.
                    if (current.kind == ChatKind.CHANNEL) {
                        TelegramSettingsRow(
                            icon = Icons.Filled.Timer,
                            title = strings.slowMode,
                            divider = false,
                            onClick = { showSlowMode = true },
                        )
                    }
                }
                TelegramSettingsRow(
                    icon = Icons.Filled.PushPin,
                    title = if (current.pinned) strings.unpin else strings.pin,
                    subtitle = strings.pinSubtitle,
                    divider = true,
                    onClick = {
                        scope.launch {
                            container.chatRepository.setPinned(current.id, !current.pinned)
                            chat = container.chatRepository.state.value.chats
                                .firstOrNull { it.id == chatId }
                        }
                    },
                )
                TelegramSectionGap()
                TelegramSectionHeader(strings.notificationsHeader)
                TelegramSettingsRow(
                    icon = Icons.Filled.Notifications,
                    title = strings.chatSound,
                    toggleState = soundOn,
                    divider = true,
                    onToggle = { enabled ->
                        soundOn = enabled
                        scope.launch {
                            container.chatNotifications.setSound(chatId, enabled)
                        }
                    },
                    trailing = { Switch(checked = soundOn, onCheckedChange = null) },
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.Vibration,
                    title = strings.chatVibration,
                    toggleState = vibrationOn,
                    divider = true,
                    tone = TelegramTileTone.Green,
                    onToggle = { enabled ->
                        vibrationOn = enabled
                        scope.launch {
                            container.chatNotifications.setVibrate(chatId, enabled)
                        }
                    },
                    trailing = { Switch(checked = vibrationOn, onCheckedChange = null) },
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.Visibility,
                    title = strings.chatMessagePreview,
                    toggleState = previewOn,
                    divider = true,
                    tone = TelegramTileTone.Coral,
                    onToggle = { enabled ->
                        previewOn = enabled
                        scope.launch {
                            container.chatNotifications.setPreview(chatId, enabled)
                        }
                    },
                    trailing = { Switch(checked = previewOn, onCheckedChange = null) },
                )
                Text(
                    strings.chatNotificationsHint,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TelegramSectionGap()
                TelegramSettingsRow(
                    icon = Icons.Filled.DeleteSweep,
                    title = strings.clearHistory,
                    subtitle = strings.clearHistoryHint,
                    tone = TelegramTileTone.Red,
                    divider = false,
                    enabled = !clearBusy,
                    onClick = { confirmClear = true },
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.Timer,
                    title = strings.autoDelete,
                    subtitle = ttlLabel(ttlSeconds, strings),
                    divider = false,
                    enabled = !ttlBusy,
                    onClick = { showTtl = true },
                )
                TelegramSettingsRow(
                    icon = Icons.Filled.FileDownload,
                    title = strings.exportChat,
                    subtitle = strings.exportChatDescription,
                    divider = false,
                    enabled = !exportBusy,
                    onClick = {                        actionError = false
                        scope.launch {
                            exportBusy = true
                            val file = runCatching {
                                exportChatJson(context, container, chatId)
                            }.getOrNull()
                            if (file == null) {
                                android.widget.Toast.makeText(
                                    context,
                                    strings.actionFailed,
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                shareExport(context, file, strings.exportChatTitle)
                            }
                            exportBusy = false
                        }
                    },
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { if (!clearBusy) confirmClear = false },
            title = { Text(strings.clearHistory) },
            text = { Text(strings.clearHistoryText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            clearBusy = true
                            container.telegramRepository.clearHistory(chatId)
                                .onSuccess {
                                    container.chatRepository.refresh()
                                    confirmClear = false
                                    onBack()
                                }
                                .onFailure { actionError = true }
                            clearBusy = false
                        }
                    },
                ) { Text(strings.clear) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showTtl) {
        val options = listOf(
            0L to strings.autoDeleteOff,
            86_400L to strings.autoDeleteDay,
            604_800L to strings.autoDeleteWeek,
            2_592_000L to strings.autoDeleteMonth,
        )
        AlertDialog(
            onDismissRequest = { if (!ttlBusy) showTtl = false },
            title = { Text(strings.autoDelete) },
            text = {
                Column {
                    options.forEach { (seconds, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !ttlBusy) {
                                    scope.launch {
                                        ttlBusy = true
                                        container.telegramRepository.setChatTtl(chatId, seconds)
                                            .onSuccess {
                                                ttlSeconds = seconds
                                                showTtl = false
                                            }
                                        ttlBusy = false
                                    }
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = ttlSeconds == seconds,
                                onClick = null,
                                enabled = !ttlBusy,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTtl = false }) { Text(strings.cancel) }
            },
        )
    }

    if (confirmDelete) {        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(strings.deleteChatQuestion) },
            text = { Text(strings.deleteChatText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            container.chatRepository.delete(chatId)
                            confirmDelete = false
                            onBack()
                        }
                    },
                ) { Text(strings.delete) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showInvite) {
        AlertDialog(
            onDismissRequest = { if (!inviteBusy) showInvite = false },
            title = { Text(strings.addMember) },
            text = {
                Column {
                    OutlinedTextField(
                        value = inviteName,
                        onValueChange = {
                            inviteName = it
                            actionError = false
                        },
                        singleLine = true,
                        enabled = !inviteBusy,
                        label = { Text(strings.username) },
                        placeholder = { Text(strings.inviteUsernameHint) },
                    )
                    if (actionError) {
                        Text(
                            strings.actionFailed,
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !inviteBusy && inviteName.isNotBlank(),
                    onClick = {
                        val username = inviteName.trim()
                            .removePrefix("https://t.me/")
                            .removePrefix("http://t.me/")
                            .removePrefix("t.me/")
                            .removePrefix("@")
                        if (username.isBlank()) {
                            actionError = true
                            return@TextButton
                        }
                        inviteBusy = true
                        scope.launch {
                            container.telegramRepository.inviteToGroup(chatId, username)
                                .onSuccess { participant ->
                                    showInvite = false
                                    actionError = false
                                    members = (members + participant).distinctBy { it.userId }
                                }
                                .onFailure { actionError = true }
                            inviteBusy = false
                        }
                    },
                ) { Text(strings.add) }
            },
            dismissButton = {
                TextButton(enabled = !inviteBusy, onClick = { showInvite = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { if (!leaveBusy) confirmLeave = false },
            title = { Text(strings.leaveChatQuestion) },
            text = {
                Text(if (actionError) strings.actionFailed else strings.leaveChatText)
            },
            confirmButton = {
                TextButton(
                    enabled = !leaveBusy,
                    onClick = {
                        leaveBusy = true
                        scope.launch {
                            container.telegramRepository.leaveChat(chatId)
                                .onSuccess {
                                    leaveBusy = false
                                    confirmLeave = false
                                    container.chatRepository.refresh()
                                    onBack()
                                }
                                .onFailure {
                                    leaveBusy = false
                                    actionError = true
                                }
                        }
                    },
                ) { Text(strings.leaveChat) }
            },
            dismissButton = {
                TextButton(enabled = !leaveBusy, onClick = { confirmLeave = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    if (showEditInfo) {
        val titleError = ChatInfoEditRules.titleError(titleDraft)
        val aboutError = ChatInfoEditRules.aboutError(aboutDraft)
        val titleProblem = when (titleError) {
            ChatInfoEditError.TITLE_REQUIRED -> strings.chatTitleRequired
            ChatInfoEditError.TITLE_TOO_LONG -> strings.chatTitleTooLong
            else -> null
        }
        val aboutProblem = if (aboutError != null) strings.chatDescriptionTooLong else null
        AlertDialog(
            onDismissRequest = { if (!editInfoBusy) showEditInfo = false },
            title = { Text(strings.editChatInfo) },
            text = {
                Column {
                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = {
                            titleDraft = it
                            editInfoError = false
                        },
                        label = { Text(strings.chatTitleHint) },
                        singleLine = true,
                        isError = titleError != null,
                        enabled = !editInfoBusy,
                        supportingText = {
                            Text(
                                titleProblem ?: "${ChatInfoEditRules.titleLength(titleDraft)}/" +
                                    "${ChatInfoEditRules.MAX_TITLE}",
                            )
                        },
                    )
                    Spacer(Modifier.size(8.dp))
                    OutlinedTextField(
                        value = aboutDraft,
                        onValueChange = {
                            aboutDraft = it
                            editInfoError = false
                        },
                        label = { Text(strings.chatDescriptionHint) },
                        minLines = 2,
                        maxLines = 4,
                        isError = aboutError != null,
                        enabled = !editInfoBusy,
                        supportingText = {
                            Text(
                                aboutProblem ?: "${ChatInfoEditRules.aboutLength(aboutDraft)}/" +
                                    "${ChatInfoEditRules.MAX_ABOUT}",
                            )
                        },
                    )
                    Text(
                        strings.chatDescriptionHintEmpty,
                        modifier = Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (editInfoError) {
                        Text(
                            strings.actionFailed,
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !editInfoBusy && titleError == null && aboutError == null,
                    onClick = {
                        val title = ChatInfoEditRules.normalizeTitle(titleDraft)
                        val about = ChatInfoEditRules.normalizeAbout(aboutDraft)
                        scope.launch {
                            editInfoBusy = true
                            editInfoError = false
                            container.telegramRepository
                                .updateChatInfo(chatId, title, about)
                                .onSuccess {
                                    container.chatRepository.refresh()
                                    chat = container.chatRepository.state.value.chats
                                        .firstOrNull { it.id == chatId }
                                        ?: chat?.copy(title = title)
                                    onChatUpdated(title)
                                    aboutDraft = ""
                                    showEditInfo = false
                                }
                                .onFailure { editInfoError = true }
                            editInfoBusy = false
                        }
                    },
                ) { Text(strings.save) }
            },
            dismissButton = {
                TextButton(enabled = !editInfoBusy, onClick = { showEditInfo = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    if (showSlowMode) {
        val options = listOf(
            0L to strings.slowModeOff,
            30L to strings.slowMode30,
            60L to strings.slowMode60,
            300L to strings.slowMode300,
            900L to strings.slowMode900,
            3600L to strings.slowMode3600,
        )
        AlertDialog(
            onDismissRequest = { if (!slowModeBusy) showSlowMode = false },
            title = { Text(strings.slowMode) },
            text = {
                Column {
                    options.forEach { (seconds, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !slowModeBusy) {
                                    scope.launch {
                                        slowModeBusy = true
                                        container.telegramRepository
                                            .setSlowMode(chatId, seconds)
                                            .onSuccess { showSlowMode = false }
                                            .onFailure { actionError = true }
                                        slowModeBusy = false
                                    }
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSlowMode = false }) { Text(strings.cancel) }
            },
        )
    }

    if (showCreateInvite) {
        AlertDialog(
            onDismissRequest = { if (!inviteCreateBusy) showCreateInvite = false },
            title = { Text(strings.invitesCreate) },
            text = {
                Column {
                    OutlinedTextField(
                        value = inviteTitleDraft,
                        onValueChange = {
                            inviteTitleDraft = it
                            inviteCreateError = false
                        },
                        singleLine = true,
                        enabled = !inviteCreateBusy,
                        label = { Text(strings.invitesTitleLabel) },
                        placeholder = { Text(strings.invitesTitleHint) },
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        strings.invitesExpiryLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    InviteLinkRules.EXPIRY_OPTIONS.forEach { option ->
                        InviteOptionRow(
                            selected = inviteExpiryDraft == option,
                            enabled = !inviteCreateBusy,
                            label = InviteLinkRules.expiryOptionLabel(option, strings),
                            onSelect = { inviteExpiryDraft = option },
                        )
                    }
                    Text(
                        strings.invitesUsageLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    InviteLinkRules.USAGE_OPTIONS.forEach { option ->
                        InviteOptionRow(
                            selected = inviteUsageDraft == option,
                            enabled = !inviteCreateBusy,
                            label = InviteLinkRules.usageOptionLabel(option, strings),
                            onSelect = { inviteUsageDraft = option },
                        )
                    }
                    if (inviteCreateError) {
                        Text(
                            strings.actionFailed,
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !inviteCreateBusy,
                    onClick = {
                        inviteCreateBusy = true
                        inviteCreateError = false
                        scope.launch {
                            container.telegramRepository.createInviteLink(
                                chatId = chatId,
                                title = InviteLinkRules.normalizeTitle(inviteTitleDraft),
                                expireSeconds = InviteLinkRules
                                    .expirySecondsForSend(inviteExpiryDraft),
                                usageLimit = InviteLinkRules
                                    .usageLimitForSend(inviteUsageDraft),
                            )
                                .onSuccess { created ->
                                    invites = listOf(created) +
                                        invites.filterNot { it.link == created.link }
                                    showCreateInvite = false
                                }
                                .onFailure { inviteCreateError = true }
                            inviteCreateBusy = false
                        }
                    },
                ) { Text(strings.invitesCreate) }
            },
            dismissButton = {
                TextButton(
                    enabled = !inviteCreateBusy,
                    onClick = { showCreateInvite = false },
                ) { Text(strings.cancel) }
            },
        )
    }

    inviteRevokeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!inviteRevokeBusy) inviteRevokeTarget = null },
            title = { Text(strings.invitesRevokeQuestion) },
            text = { Text(strings.invitesRevokeText) },
            confirmButton = {
                TextButton(
                    enabled = !inviteRevokeBusy,
                    onClick = {
                        inviteRevokeBusy = true
                        scope.launch {
                            container.telegramRepository
                                .revokeInviteLink(chatId, target.link)
                                .onSuccess { revoked ->
                                    invites = invites.map {
                                        if (it.link == revoked.link) revoked else it
                                    }
                                    inviteRevokeTarget = null
                                    // Revoking the primary link makes Telegram
                                    // issue a new one; reload to show it.
                                    invitesReload += 1
                                }
                                .onFailure {
                                    inviteActionError = true
                                    inviteRevokeTarget = null
                                }
                            inviteRevokeBusy = false
                        }
                    },
                ) {
                    Text(strings.invitesRevoke, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !inviteRevokeBusy,
                    onClick = { inviteRevokeTarget = null },
                ) { Text(strings.cancel) }
            },
        )
    }

    managedMember?.let { member ->
        AlertDialog(
            onDismissRequest = { if (!memberBusy) managedMember = null },
            title = { Text(member.name) },
            text = {
                Column {
                    TextButton(
                        enabled = !memberBusy,
                        onClick = {
                            scope.launch {
                                memberBusy = true
                                actionError = false
                                container.telegramRepository
                                    .setAdmin(chatId, member.userId, !member.admin)
                                    .onSuccess {
                                        managedMember = null
                                        membersReload += 1
                                    }
                                    .onFailure { actionError = true }
                                memberBusy = false
                            }
                        },
                    ) { Text(if (member.admin) strings.removeAdmin else strings.makeAdmin) }
                    TextButton(
                        enabled = !memberBusy,
                        onClick = {
                            scope.launch {
                                memberBusy = true
                                actionError = false
                                container.telegramRepository
                                    .kickParticipant(chatId, member.userId)
                                    .onSuccess {
                                        managedMember = null
                                        membersReload += 1
                                    }
                                    .onFailure { actionError = true }
                                memberBusy = false
                            }
                        },
                    ) {
                        Text(
                            strings.removeMember,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (actionError) {
                        Text(
                            strings.actionFailed,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !memberBusy,
                    onClick = { managedMember = null },
                ) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun InviteOptionRow(
    selected: Boolean,
    enabled: Boolean,
    label: String,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * One invite link with its usage/lifetime line and the actions its state
 * allows: revoke for active rows, delete for revoked ones.
 */
@Composable
private fun InviteLinkRow(
    invite: com.ayurust.data.model.InviteLink,
    now: Long,
    busy: Boolean,
    divider: Boolean,
    copyLabel: String,
    revokeLabel: String,
    deleteLabel: String,
    onCopy: () -> Unit,
    onRevoke: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Link,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    InviteLinkRules.rowTitle(invite),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    InviteLinkRules.statusLabel(invite, now, strings),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                invite.createdBy?.takeIf { it.isNotBlank() }?.let { creator ->
                    Text(
                        creator,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(enabled = !busy, onClick = onCopy) { Text(copyLabel) }
            if (InviteLinkRules.canRevoke(invite)) {
                TextButton(enabled = !busy, onClick = onRevoke) {
                    Text(revokeLabel, color = MaterialTheme.colorScheme.error)
                }
            }
            if (InviteLinkRules.canDelete(invite)) {
                TextButton(enabled = !busy, onClick = onDelete) {
                    Text(deleteLabel, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (divider) {
            HorizontalDivider(modifier = Modifier.padding(start = 52.dp), thickness = 0.5.dp)
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    allowed: Boolean,
    strings: com.ayurust.ui.strings.UiStrings,
    divider: Boolean = true,
) {
    TelegramSettingsRow(
        title = title,
        divider = divider,
        trailing = {
            Text(
                if (allowed) strings.groupPermissionsYes else strings.groupPermissionsNo,
                style = MaterialTheme.typography.bodyMedium,
                color = if (allowed) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        },
    )
}

@Composable
private fun MemberRow(
    name: String,
    username: String?,
    divider: Boolean,
    admin: Boolean = false,
    onClick: () -> Unit,
    onManage: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, end = if (onManage != null) 4.dp else 16.dp, top = 8.dp,
                    bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialsAvatar(title = name, color = 0xFF3390EC.toInt(), size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (admin) "$name · admin" else name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!username.isNullOrBlank()) {
                    Text(
                        "@$username",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onManage != null) {
                IconButton(onClick = onManage) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "Member actions",
                    )
                }
            }
        }
        if (divider) {
            HorizontalDivider(modifier = Modifier.padding(start = 70.dp), thickness = 0.5.dp)
        }
    }
}

/** `Name · 14:05` under a journal event; either half may be missing. */
private fun adminLogSubtitle(entry: com.ayurust.data.model.AdminLogEntry): String? {
    val parts = listOfNotNull(
        entry.userName.takeIf { it.isNotBlank() },
        entry.date.takeIf { it > 0 }?.let { formatListTimestamp(it) },
    )
    return parts.joinToString(" · ").ifEmpty { null }
}

/** One pending join request with its accept/decline actions. */
@Composable
private fun JoinRequestRow(
    name: String,
    username: String?,
    bio: String?,
    date: Long,
    approveLabel: String,
    declineLabel: String,
    busy: Boolean,
    divider: Boolean,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialsAvatar(title = name, color = 0xFF3390EC.toInt(), size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    username?.takeIf { it.isNotBlank() }?.let { "@$it" },
                    date.takeIf { it > 0 }?.let { formatListTimestamp(it) },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                bio?.takeIf { it.isNotBlank() }?.let { text ->
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(enabled = !busy, onClick = onApprove) { Text(approveLabel) }
            TextButton(enabled = !busy, onClick = onDecline) {
                Text(declineLabel, color = MaterialTheme.colorScheme.error)
            }
        }
        if (divider) {
            HorizontalDivider(modifier = Modifier.padding(start = 70.dp), thickness = 0.5.dp)
        }
    }
}

/**
 * Writes the cached history of [chatId] to a JSON file under `cache/media`.
 *
 * Pages older messages until the local database is exhausted or 10 000 rows are
 * collected; returns `null` when there is nothing to export.
 */
private suspend fun exportChatJson(
    context: android.content.Context,
    container: AppContainer,
    chatId: Long,
): java.io.File? {
    val bridge = container.bridgeProvider.bridge ?: return null
    val collected = ArrayList<com.ayurust.data.model.Message>()
    var before: Long? = null
    while (collected.size < 10_000) {
        val page = bridge.loadMessages(chatId, before, 200)
        if (page.messages.isEmpty()) break
        collected += page.messages
        val next = page.nextBeforeId
        if (page.reachedStart || next == null || next == before) break
        before = next
    }
    if (collected.isEmpty()) return null
    val array = org.json.JSONArray()
    collected.sortedBy { it.sentAt }.forEach { message ->
        val row = org.json.JSONObject()
        row.put("id", message.id)
        row.put("date", message.sentAt)
        row.put("outgoing", message.outgoing)
        row.put("text", message.text)
        row.put("deleted", message.deleted)
        row.put("edited", message.edited)
        message.replyTo?.let { row.put("replyTo", it) }
        message.media?.let { media ->
            row.put("mediaKind", media.kind.name.lowercase())
            row.put("mediaSize", media.sizeBytes)
            row.put("mimeType", media.mimeType)
        }
        array.put(row)
    }
    val file = java.io.File(java.io.File(context.cacheDir, "media"), "chat-$chatId-export.json")
    file.parentFile?.mkdirs()
    file.writeText(array.toString(2))
    return file
}

/** Shares an exported file through the system share sheet. */
private fun shareExport(
    context: android.content.Context,
    file: java.io.File,
    title: String,
) {
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context,
        "${context.packageName}.files",
        file,
    )
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(android.content.Intent.createChooser(send, title))
}
