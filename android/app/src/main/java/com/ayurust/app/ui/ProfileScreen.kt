package com.ayurust.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ayurust.app.music.MusicPlayerState
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.app.ui.components.TelegramTileTone
import com.ayurust.feature.chats.stories.StoryCandidate
import com.ayurust.feature.chats.stories.StoryComposerDialog
import com.ayurust.feature.chats.stories.StoriesViewModel
import com.ayurust.feature.chats.stories.readStoryCandidate
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.components.PixelGlyph
import com.ayurust.ui.components.PixelIcon
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch

/** Account overview with live profile fields and an initials avatar. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    container: com.ayurust.app.AppContainer,
    me: String?,
    storiesViewModel: StoriesViewModel,
    profile: com.ayurust.data.model.SelfProfile? = null,
    avatarPath: String? = null,
    avatarVersion: Int = 0,
    onBack: (() -> Unit)? = null,
    onOpenSettings: () -> Unit,
    onOpenPlugins: () -> Unit,
    onLogout: () -> Unit,
    onStoryPublished: () -> Unit = {},
    onAvatarUpdated: () -> Unit = {},
    onOpenMusic: () -> Unit = {},
) {
    var confirmLogout by remember { mutableStateOf(false) }
    var avatarViewer by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    var editFirst by remember { mutableStateOf("") }
    var editLast by remember { mutableStateOf("") }
    var editBio by remember { mutableStateOf("") }
    var editUsername by remember { mutableStateOf("") }
    var editSaving by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var localProfile by remember(profile) {
        mutableStateOf<com.ayurust.data.model.SelfProfile?>(null)
    }
    var storyCandidate by remember { mutableStateOf<StoryCandidate?>(null) }
    val storiesState by storiesViewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = LocalContext.current
    val strings = LocalUiStrings.current
    val avatarPicker = rememberAvatarPhotoPicker(
        container = container,
        chatId = null,
        onUploaded = {
            onAvatarUpdated()
            scope.launch { snackbarHostState.showSnackbar(strings.avatarUpdated) }
        },
    )
    LaunchedEffect(avatarPicker.error) {
        avatarPicker.error?.let { snackbarHostState.showSnackbar(it) }
    }
    val storyPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            val candidate = try {
                readStoryCandidate(context.contentResolver, uri)
            } catch (_: Exception) {
                null
            }
            if (candidate == null) {
                scope.launch { snackbarHostState.showSnackbar(strings.storyUnsupportedFile) }
            } else {
                storiesViewModel.clearAddError()
                storyCandidate = candidate
            }
        }
    }
    LaunchedEffect(storiesState.addedStoryId) {
        if (storiesState.addedStoryId == null) return@LaunchedEffect
        storiesViewModel.consumeAddedStory()
        storyCandidate = null
        onStoryPublished()
        snackbarHostState.showSnackbar(strings.storyPublished)
    }
    val currentProfile = localProfile ?: profile
    val displayName = currentProfile?.name?.trim().orEmpty()
        .ifBlank { me?.trim().orEmpty() }
        .ifBlank { strings.telegramAccount }
    val musicState by container.musicPlayer.state.collectAsState()
    val beginEdit = {
        val source = currentProfile
        val (first, last) = ProfileEditRules.splitFullName(
            source?.name?.takeIf { it.isNotBlank() } ?: me.orEmpty(),
        )
        editFirst = first
        editLast = last
        editBio = source?.bio.orEmpty()
        editUsername = source?.username?.trimStart('@').orEmpty()
        editError = null
        editSaving = false
        editOpen = true
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (onBack != null) {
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
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            TelegramProfileHeader(
                title = displayName,
                username = null,
                subtitle = strings.online,
                badge = {
                    if (currentProfile?.premium == true) {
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
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .clickable(
                            enabled = !avatarPicker.busy,
                            onClickLabel = if (avatarPath != null) strings.photos else strings.changePhoto,
                            onClick = {
                                if (avatarPath != null) {
                                    avatarViewer = true
                                } else {
                                    avatarPicker.open()
                                }
                            },
                        ),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    if (avatarPath != null) {
                        coil.compose.AsyncImage(
                            model = coil.request.ImageRequest.Builder(context)
                                .data(java.io.File(avatarPath))
                                .memoryCacheKey("self-avatar-$avatarVersion")
                                .build(),
                            contentDescription = strings.photos,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        InitialsAvatar(
                            title = displayName,
                            color = 0xFF3390EC.toInt(),
                            size = 96.dp,
                        )
                    }
                    if (avatarPicker.busy) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxSize(),
                        ) {}
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            color = androidx.compose.ui.graphics.Color.White,
                        )
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                            modifier = Modifier
                                .size(28.dp)
                                .align(androidx.compose.ui.Alignment.BottomEnd)
                                .clickable(enabled = !avatarPicker.busy) {
                                    avatarPicker.open()
                                },
                        ) {
                            Icon(
                                Icons.Filled.PhotoCamera,
                                contentDescription = strings.changePhoto,
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.padding(5.dp),
                            )
                        }
                    }
                }
            }
            ProfileQuickActions(
                onChangePhoto = avatarPicker::open,
                onEdit = beginEdit,
                onSettings = onOpenSettings,
            )
            ProfileMusicCard(
                state = musicState,
                onOpen = onOpenMusic,
                onToggle = container.musicPlayer::toggle,
            )
            val phone = currentProfile?.phone?.trim().orEmpty()
            val bio = currentProfile?.bio?.trim().orEmpty()
            val username = currentProfile?.username?.trim()?.trimStart('@').orEmpty()
            if (phone.isNotEmpty() || bio.isNotEmpty() || username.isNotEmpty()) {
                ProfileInfo(phone = phone, bio = bio, username = username)
            }
            ProfileSavedMusicSection(container = container, userId = 0)
            TelegramSectionGap()
            TelegramSectionHeader(strings.telegramAccount)
            TelegramSettingsRow(
                icon = Icons.Filled.Add,
                title = strings.addStory,
                subtitle = strings.addStorySubtitle,
                onClick = {
                    storiesViewModel.clearAddError()
                    storyPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                    )
                },
            )
            TelegramSettingsRow(
                icon = Icons.Filled.Edit,
                title = strings.editProfile,
                subtitle = strings.editProfileSubtitle,
                onClick = beginEdit,
            )
            currentProfile?.id?.takeIf { it > 0 }?.let { userId ->
                ProfilePhotosRow(container = container, userId = userId)
            }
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
    if (avatarViewer && avatarPath != null) {
        Dialog(
            onDismissRequest = { avatarViewer = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .clickable { avatarViewer = false },
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                coil.compose.AsyncImage(
                    model = java.io.File(avatarPath),
                    contentDescription = strings.photos,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
    if (editOpen) {
        val firstError = ProfileEditRules.firstNameError(editFirst)
        val lastError = ProfileEditRules.lastNameError(editLast)
        val bioError = ProfileEditRules.bioError(editBio)
        val usernameError = ProfileEditRules.usernameError(editUsername)
        val canSave = firstError == null && lastError == null && bioError == null &&
            usernameError == null && !editSaving
        AlertDialog(
            onDismissRequest = { if (!editSaving) editOpen = false },
            title = { Text(strings.editProfile) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    OutlinedTextField(
                        value = editFirst,
                        onValueChange = { editFirst = it },
                        label = { Text(strings.firstName) },
                        singleLine = true,
                        enabled = !editSaving,
                        isError = firstError != null,
                        supportingText = if (firstError != null) {
                            { Text(profileEditErrorText(firstError, strings)) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editLast,
                        onValueChange = { editLast = it },
                        label = { Text(strings.lastName) },
                        singleLine = true,
                        enabled = !editSaving,
                        isError = lastError != null,
                        supportingText = if (lastError != null) {
                            { Text(profileEditErrorText(lastError, strings)) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editBio,
                        onValueChange = { editBio = it },
                        label = { Text(strings.bio) },
                        maxLines = 3,
                        enabled = !editSaving,
                        isError = bioError != null,
                        supportingText = {
                            Text(
                                bioError?.let { profileEditErrorText(it, strings) }
                                    ?: "${codePoints(editBio)}/${ProfileEditRules.MAX_BIO_LENGTH}",
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editUsername,
                        onValueChange = { editUsername = it },
                        label = { Text(strings.username) },
                        singleLine = true,
                        enabled = !editSaving,
                        isError = usernameError != null,
                        prefix = { Text("@") },
                        supportingText = {
                            Text(
                                usernameError?.let { profileEditErrorText(it, strings) }
                                    ?: strings.usernameHint,
                            )
                        },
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
                    enabled = canSave,
                    onClick = {
                        val first = ProfileEditRules.normalizeName(editFirst)
                        val last = ProfileEditRules.normalizeName(editLast)
                        val bio = ProfileEditRules.normalizeBio(editBio)
                        val username = ProfileEditRules.normalizeUsername(editUsername)
                        val source = currentProfile
                        val usernameChanged = username !=
                            ProfileEditRules.normalizeUsername(source?.username.orEmpty())
                        val name = listOf(first, last)
                            .filter { it.isNotEmpty() }
                            .joinToString(" ")
                        scope.launch {
                            editSaving = true
                            editError = null
                            val profileResult =
                                container.telegramRepository.updateProfile(first, last, bio)
                            val profileFailure = profileResult.exceptionOrNull()
                            if (profileFailure != null) {
                                editSaving = false
                                editError = profileFailure.message ?: strings.couldNotSave
                                return@launch
                            }
                            val updatedUsername = if (!usernameChanged) {
                                source?.username
                            } else {
                                val usernameResult =
                                    container.telegramRepository.updateUsername(username)
                                val usernameFailure = usernameResult.exceptionOrNull()
                                if (usernameFailure != null) {
                                    editSaving = false
                                    editError = usernameFailure.message ?: strings.couldNotSave
                                    return@launch
                                }
                                usernameResult.getOrNull()
                            }
                            localProfile = com.ayurust.data.model.SelfProfile(
                                id = source?.id ?: 0L,
                                name = name.ifBlank { source?.name.orEmpty() },
                                username = updatedUsername,
                                phone = source?.phone,
                                bio = bio,
                                premium = source?.premium == true,
                            )
                            editSaving = false
                            editOpen = false
                        }
                    },
                ) { Text(strings.save) }
            },
            dismissButton = {
                TextButton(
                    enabled = !editSaving,
                    onClick = { editOpen = false },
                ) { Text(strings.cancel) }
            },
        )
    }

    storyCandidate?.let { candidate ->
        StoryComposerDialog(
            candidate = candidate,
            uploading = storiesState.addingStory,
            error = storiesState.addError,
            onDismiss = {
                if (!storiesState.addingStory) {
                    storyCandidate = null
                    storiesViewModel.clearAddError()
                }
            },
            onPublish = { caption, privacy ->
                storiesViewModel.publishStory(
                    candidate.uri,
                    candidate.kind,
                    caption,
                    privacy,
                    candidate.mimeType,
                )
            },
            onClearError = storiesViewModel::clearAddError,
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

/**
 * Three compact action pills under the avatar, matching the AyuGram-style
 * profile header while reusing the existing photo picker and edit dialog.
 */
@Composable
internal fun ProfileQuickActions(
    onChangePhoto: () -> Unit,
    onEdit: () -> Unit,
    onSettings: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProfileActionPill(
            glyph = PixelGlyph.CAMERA,
            label = strings.changePhoto,
            onClick = onChangePhoto,
            modifier = Modifier.weight(1f),
        )
        ProfileActionPill(
            glyph = PixelGlyph.EDIT,
            label = strings.editProfile,
            onClick = onEdit,
            modifier = Modifier.weight(1f),
        )
        ProfileActionPill(
            glyph = PixelGlyph.SETTINGS,
            label = strings.settings,
            onClick = onSettings,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ProfileActionPill(
    glyph: PixelGlyph,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            PixelIcon(
                glyph = glyph,
                size = 26.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(7.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

/** Compact phone/bio/username rows used by the profile content area. */
@Composable
internal fun ProfileInfo(phone: String, bio: String, username: String) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        if (phone.isNotEmpty()) {
            ProfileInfoRow(value = phone, label = strings.phoneNumber)
        }
        if (bio.isNotEmpty()) {
            ProfileInfoRow(value = bio, label = strings.bio)
        }
        if (username.isNotEmpty()) {
            ProfileInfoRow(value = "@$username", label = strings.username)
        }
    }
}

@Composable
private fun ProfileInfoRow(value: String, label: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(value, style = MaterialTheme.typography.bodyLarge)
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ProfileMusicCard(
    state: MusicPlayerState,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onOpen),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    ),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                PixelIcon(
                    glyph = PixelGlyph.MUSIC,
                    size = 24.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.track?.title ?: strings.music,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    state.track?.artist?.takeIf { it.isNotBlank() }
                        ?: strings.musicAddTrack,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if (state.track != null) {
                IconButton(onClick = onToggle) {
                    Icon(
                        if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

/** Maps a validation failure to the localized text shown under the field. */
private fun profileEditErrorText(
    error: ProfileEditError,
    strings: com.ayurust.ui.strings.UiStrings,
): String = when (error) {
    ProfileEditError.FIRST_NAME_REQUIRED -> strings.firstNameRequired
    ProfileEditError.NAME_TOO_LONG -> strings.nameTooLong
    ProfileEditError.BIO_TOO_LONG -> strings.bioTooLong
    ProfileEditError.USERNAME_TOO_SHORT -> strings.usernameTooShort
    ProfileEditError.USERNAME_TOO_LONG -> strings.usernameTooLong
    ProfileEditError.USERNAME_INVALID -> strings.usernameInvalid
}

private fun codePoints(value: String): Int = value.codePointCount(0, value.length)
