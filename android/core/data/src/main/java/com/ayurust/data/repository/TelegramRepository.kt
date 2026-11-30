package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.ChatStats
import com.ayurust.data.model.CustomEmojiFile
import com.ayurust.data.model.DialogSyncPage
import com.ayurust.data.model.Message
import com.ayurust.data.model.PrivacyValue
import com.ayurust.data.model.ProfilePhoto
import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.SavedMusicRef
import com.ayurust.data.model.TelegramAuthState
import com.ayurust.data.model.TelegramLoginStep
import kotlinx.coroutines.CancellationException
import uniffi.ayu_ffi.FfiPrivacy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns the Telegram login flow and the sync entry points. All native calls run
 * on [dispatcher]; the UI only sees plain state.
 *
 * The session file contains MTProto authorization keys. It is placed in
 * app-private storage by the caller; credential encryption is handled by the
 * app's SecretStore, not by this class.
 */
class TelegramRepository(
    private val provider: AyuBridgeProvider,
    private val sessionFile: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : StoriesGateway {
    private val _state = MutableStateFlow(TelegramAuthState())
    val state: StateFlow<TelegramAuthState> = _state.asStateFlow()

    /** Read-history events from Rust; emitted after SQLite is updated. */
    val readUpdates: Flow<Long>
        get() = runCatching { provider.bridge?.readUpdates }.getOrNull() ?: emptyFlow()

    /** New/edited/deleted message events from Rust, keyed by dialog id. */
    val messageUpdates: Flow<Long>
        get() = runCatching { provider.bridge?.messageUpdates }.getOrNull() ?: emptyFlow()

    suspend fun open(
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): Result<TelegramAuthState> = call {
        sessionFile.parentFile?.mkdirs()
        it.telegramOpen(sessionFile.absolutePath, apiId, apiHash, sessionKey)
    }

    suspend fun restore(
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): Result<TelegramAuthState> {
        var opened = open(apiId, apiHash, sessionKey)
        // A regenerated Keystore key cannot decrypt the old session. The auth
        // key is unrecoverable in that case, so drop the file and re-login
        // instead of leaving the app permanently stuck.
        val failure = opened.exceptionOrNull()?.message.orEmpty()
        if (opened.isFailure && failure.contains("decrypt", ignoreCase = true)) {
            sessionFile.delete()
            opened = open(apiId, apiHash, sessionKey)
        }
        opened.getOrElse { return opened }
        return call { it.telegramIsAuthorized() }
    }

    suspend fun requestCode(phone: String): Result<TelegramAuthState> = call {
        it.telegramRequestCode(phone)
    }

    suspend fun submitCode(code: String): Result<TelegramAuthState> = call {
        it.telegramSubmitCode(code)
    }

    suspend fun submitPassword(password: String): Result<TelegramAuthState> = call {
        it.telegramSubmitPassword(password)
    }

    /**
     * Re-reads the native login state without a network round. Used after a QR
     * confirmation (signed in) and after Telegram asks for the 2FA password.
     */
    suspend fun refreshState(): Result<TelegramAuthState> = call { it.telegramState() }

    /**
     * Exports a QR code for "link a desktop device". The code stays valid until
     * [QrLoginCode.expiresAt]; call it again shortly before that to refresh.
     */
    suspend fun qrStart(): Result<QrLoginCode> = callResult {
        it.telegramQrStart()
    }

    /**
     * One poll of the QR login. Returns the wire status: `"waiting"`,
     * `"success"`, `"migrate:<dc>"`, `"password"` or `"expired"`.
     */
    suspend fun qrPoll(token: ByteArray): Result<String> = callResult {
        it.telegramQrPoll(token)
    }

    suspend fun logout(): Result<TelegramAuthState> = call { it.telegramLogout() }

    /** Pulls dialogs into SQLite. Returns how many were applied. */
    suspend fun syncDialogs(limit: Int = 200): Result<Int> = callResult {
        it.telegramSyncDialogs(limit)
    }

    /** Continues the cursor-based server dialog sync by one page. */
    suspend fun syncDialogPage(limit: Int = 200): Result<DialogSyncPage> = callResult {
        it.telegramSyncDialogPage(limit)
    }

    /** One-off newest page for the periodic reconcile pass. */
    suspend fun reconcileDialogPage(limit: Int = 200): Result<DialogSyncPage> = callResult {
        it.telegramReconcileDialogPage(limit)
    }

    /** Drops the server cursor; the next page starts a fresh full traversal. */
    suspend fun resetDialogSync(): Result<Unit> = callResult {
        it.telegramResetDialogSync()
    }

    /** Cursor progress without a network request. */
    suspend fun dialogSyncState(): Result<DialogSyncPage> = callResult {
        it.telegramDialogSyncState()
    }

    /** Dialog search over the full SQLite cache, not just the loaded page. */
    suspend fun searchDialogs(
        query: String,
        archived: Boolean,
        limit: Int = 100,
    ): Result<List<com.ayurust.data.model.Chat>> = callResult {
        it.searchDialogs(query, archived, limit)
    }

    /** Non-fatal problems from the last sync, drained so they are reported once. */
    suspend fun syncWarnings(): List<String> = callResult {
        it.telegramSyncWarnings()
    }.getOrDefault(emptyList())

    /** Applies queued real-time updates. Returns how many rows changed. */
    suspend fun pollUpdates(): Result<Int> = callResult {
        it.telegramPollUpdates()
    }

    /** Monotonic read-event counter for a chat; see `telegram_read_sequence`. */
    suspend fun readSequence(chatId: Long): Result<Long> = callResult {
        it.telegramReadSequence(chatId)
    }

    /** Typing action, suppressed by Ghost Mode when configured. */
    suspend fun sendTyping(chatId: Long): Result<Boolean> = callResult {
        it.telegramSendTyping(chatId)
    }

    /**
     * Saves the composer draft on the server; an empty [text] removes it. The
     * core mirrors a successful save into the local draft setting.
     */
    suspend fun saveDraft(chatId: Long, text: String): Result<Boolean> = callResult {
        it.telegramSaveDraft(chatId, text)
    }

    /** Cloud drafts (`messages.getAllDrafts`) as chat id to composer text. */
    suspend fun drafts(): Result<Map<Long, String>> = callResult {
        it.telegramDrafts().associate { draft -> draft.chatId to draft.text }
    }

    /** Online/offline pulse, suppressed by Ghost Mode when configured. */
    suspend fun setOnline(online: Boolean): Result<Boolean> = callResult {
        it.telegramSetOnline(online)
    }

    /** Server-side read receipt, suppressed by Ghost Mode when configured. */
    suspend fun markRead(chatId: Long): Result<Boolean> = callResult {
        it.telegramMarkRead(chatId)
    }

    /**
     * Explicit "read until": marks the chat read up to [messageId] and always
     * sends the receipt, even when Ghost Mode hides ordinary read receipts.
     */
    suspend fun readUntil(chatId: Long, messageId: Long): Result<Boolean> = callResult {
        it.telegramReadUntil(chatId, messageId)
    }

    /**
     * Moves a chat into the archive or back on the server. Archive state is
     * server-side (folder 1), so the change survives restarts and other devices
     * see it after the next dialog sync.
     */
    suspend fun setArchived(chatId: Long, archived: Boolean): Result<Boolean> = callResult {
        it.telegramSetArchived(chatId, archived)
    }

    /**
     * Sets Telegram's server-side "mark as unread" flag. The chat list applies
     * the badge optimistically; this call is the authoritative half.
     */
    suspend fun setDialogUnread(chatId: Long, unread: Boolean): Result<Boolean> = callResult {
        it.telegramSetDialogUnread(chatId, unread)
    }

    /** Folder rules straight from the server, for the folder editor. */
    suspend fun dialogFolders(): Result<List<com.ayurust.data.model.DialogFolder>> = callResult {
        it.telegramDialogFolders()
    }

    /**
     * Creates a folder when [id] is 0, updates it otherwise. The returned id is
     * the folder the server stored, which the editor remembers after a create.
     */
    suspend fun saveFolder(
        id: Long,
        title: String,
        emoticon: String?,
        includeIds: List<Long>,
        excludeIds: List<Long>,
    ): Result<Long> = callResult {
        it.telegramSaveFolder(id, title, emoticon, includeIds, excludeIds)
    }

    /** Deletes a dialog folder; folder 0 and the archive are rejected. */
    suspend fun deleteFolder(id: Long): Result<Unit> = callResult {
        it.telegramDeleteFolder(id)
    }

    suspend fun fetchHistory(
        chatId: Long,
        limit: Int = 50,
        beforeId: Long? = null,
    ): Result<List<Message>> = callResult {
        it.telegramFetchHistory(chatId, beforeId, limit)
    }

    suspend fun sendText(
        chatId: Long,
        text: String,
        replyTo: Long? = null,
        silent: Boolean = false,
        formatted: Boolean = false,
    ): Result<Message> = callResult {
        if (formatted) {
            it.telegramSendTextFormatted(chatId, text, replyTo, silent)
        } else {
            it.telegramSendText(chatId, text, replyTo, silent)
        }
    }

    suspend fun deleteMessage(chatId: Long, messageId: Long): Result<Unit> = callResult {
        it.telegramDeleteMessage(chatId, messageId)
    }

    suspend fun downloadMedia(chatId: Long, messageId: Long, path: String): Result<Long> =
        callResult {
            it.telegramDownloadMedia(chatId, messageId, path)
        }

    suspend fun downloadThumbnail(
        chatId: Long,
        messageId: Long,
        path: String,
        maxWidth: Int = 800,
    ): Result<Long> = callResult {
        it.telegramDownloadThumbnail(chatId, messageId, path, maxWidth)
    }

    suspend fun downloadAvatar(chatId: Long, path: String): Result<Boolean> = callResult {
        it.telegramDownloadAvatar(chatId, path)
    }

    /** Downloads custom-emoji images into [directory], reusing existing files. */
    suspend fun loadCustomEmoji(
        documentIds: List<Long>,
        directory: File,
    ): Result<List<CustomEmojiFile>> = callResult {
        it.loadCustomEmoji(documentIds, directory.absolutePath)
    }

    /** Uploads a recorded voice note and returns the stored server message. */
    suspend fun sendVoice(chatId: Long, path: String, durationSecs: Int): Result<Message> =
        callResult {
            it.telegramSendVoice(chatId, path, durationSecs)
        }

    suspend fun editMessage(chatId: Long, messageId: Long, text: String): Result<Message> =
        callResult {
            it.telegramEditMessage(chatId, messageId, text)
        }

    /** Toggles a reaction: pass the emoticon to add it, `null` to remove it. */
    suspend fun sendReaction(
        chatId: Long,
        messageId: Long,
        emoticon: String?,
    ): Result<Message> = callResult {
        it.telegramSendReaction(chatId, messageId, emoticon)
    }

    /** Sends a message that Telegram delivers at [sendAtUnixSeconds]. */
    suspend fun scheduleMessage(
        chatId: Long,
        text: String,
        replyTo: Long?,
        sendAtUnixSeconds: Long,
    ): Result<Message> = callResult {
        it.telegramScheduleMessage(chatId, text, replyTo, sendAtUnixSeconds)
    }

    /** Messages scheduled in [chatId], soonest first. */
    suspend fun scheduledMessages(chatId: Long): Result<List<Message>> = callResult {
        it.telegramScheduledMessages(chatId)
    }

    /** Cancels scheduled messages by their server-side ids. */
    suspend fun deleteScheduled(chatId: Long, ids: List<Long>): Result<Unit> = callResult {
        it.telegramDeleteScheduled(chatId, ids)
    }

    /** Mutes/unmutes a chat on the server; local cache follows. */
    suspend fun setMuted(chatId: Long, muted: Boolean): Result<Boolean> = callResult {
        it.telegramSetMuted(chatId, muted)
    }

    suspend fun setMuteUntil(chatId: Long, untilUnixSeconds: Long?): Result<Boolean> = callResult {
        it.telegramSetMuteUntil(chatId, untilUnixSeconds)
    }

    suspend fun selfProfile(): Result<com.ayurust.data.model.SelfProfile> = callResult {
        it.telegramSelfProfile()
    }

    /** Name, username, phone, bio and premium flag of another user. */
    suspend fun userProfile(chatId: Long): Result<com.ayurust.data.model.UserProfile> = callResult {
        it.telegramUserProfile(chatId)
    }

    /**
     * One page of historical profile pictures, newest first. Rust downloads the
     * chosen thumbnails into [directory] and returns their absolute paths.
     */
    suspend fun userPhotos(
        userId: Long,
        offset: Int = 0,
        limit: Int = 20,
        directory: File,
    ): Result<List<ProfilePhoto>> = callResult {
        it.telegramUserPhotos(userId, offset, limit, directory.absolutePath)
    }

    /**
     * Read-only music saved on a profile. [userId] 0 means the signed-in
     * account; [offset] pages through the list.
     */
    suspend fun savedMusic(
        userId: Long,
        offset: Int = 0,
        limit: Int = 50,
    ): Result<com.ayurust.data.model.SavedMusic> = callResult {
        it.telegramSavedMusic(userId, offset, limit)
    }

    /** Downloads one track returned by [savedMusic] into [path]. */
    suspend fun downloadSavedMusic(documentId: Long, path: String): Result<Long> = callResult {
        it.telegramDownloadSavedMusic(documentId, path)
    }

    /**
     * Adds ([unsave] = false) or removes ([unsave] = true) one song on the
     * signed-in account's profile. For a reorder [SavedMusicRef.afterId] names
     * the track it should follow (`null` moves it to the top).
     */
    suspend fun saveMusic(reference: SavedMusicRef, unsave: Boolean = false): Result<Unit> =
        callResult { it.telegramSaveMusic(reference, unsave) }

    suspend fun searchMedia(
        chatId: Long,
        kind: String,
        query: String,
        limit: Int = 50,
    ): Result<List<Message>> = callResult { it.telegramSearchMedia(chatId, kind, query, limit) }

    suspend fun searchInChat(chatId: Long, query: String, limit: Int = 50): Result<List<Message>> =
        callResult {
            it.telegramSearchMessages(chatId, query, limit)
        }

    suspend fun searchGlobal(query: String, limit: Int = 50): Result<List<Message>> = callResult {
        it.telegramSearchGlobal(query, limit)
    }

    suspend fun fetchMessage(chatId: Long, messageId: Long): Result<Message> = callResult {
        it.telegramFetchMessage(chatId, messageId)
    }

    /** Reports a peer for spam. */
    suspend fun reportSpam(chatId: Long): Result<Unit> = callResult {
        it.telegramReportSpam(chatId)
    }

    /** Queues a message until the peer is online. */
    suspend fun sendWhenOnline(chatId: Long, text: String, replyTo: Long? = null): Result<Message> =
        callResult { it.telegramSendTextWhenOnline(chatId, text, replyTo) }

    /** Deletes a chat's history on the server and locally. */
    suspend fun clearHistory(chatId: Long): Result<Unit> = callResult {
        it.telegramClearHistory(chatId)
    }

    /**
     * Deletes every message up to and including [messageId] on the server and
     * drops the same rows from the local cache.
     */
    suspend fun clearHistoryUntil(chatId: Long, messageId: Long): Result<Unit> = callResult {
        it.telegramDeleteHistory(chatId, messageId)
    }

    /** Adds a user to the contact list. */
    suspend fun addContact(
        chatId: Long,
        firstName: String,
        lastName: String,
        phone: String,
    ): Result<Unit> = callResult { it.telegramAddContact(chatId, firstName, lastName, phone) }

    /**
     * Imports a phone number into the contact list. The result has
     * [com.ayurust.data.model.Contact.imported] set to false when Telegram has
     * no account for that number.
     */
    suspend fun importContact(
        phone: String,
        firstName: String,
        lastName: String,
    ): Result<com.ayurust.data.model.Contact> = callResult {
        it.telegramImportContact(phone, firstName, lastName)
    }

    /** Removes a user from the contact list; [accessHash] 0 uses the peer cache. */
    suspend fun deleteContact(userId: Long, accessHash: Long = 0L): Result<Boolean> = callResult {
        it.telegramDeleteContact(userId, accessHash)
    }

    /** Contacts matching [query]; blank returns the whole saved list. */
    suspend fun searchContacts(query: String): Result<List<com.ayurust.data.model.Contact>> =
        callResult {
            it.telegramSearchContacts(query)
        }

    suspend fun pinnedMessage(chatId: Long): Result<Message?> = callResult {
        it.telegramPinnedMessage(chatId)
    }

    suspend fun pinMessage(chatId: Long, messageId: Long, pinned: Boolean): Result<Message?> =
        callResult {
            it.telegramPinMessage(chatId, messageId, pinned)
        }

    suspend fun transcribeAudio(chatId: Long, messageId: Long): Result<String> = callResult {
        it.telegramTranscribeAudio(chatId, messageId)
    }

    suspend fun translateMessage(chatId: Long, messageId: Long, toLang: String): Result<String> =
        callResult {
            it.telegramTranslateMessage(chatId, messageId, toLang)
        }

    suspend fun updateProfile(firstName: String, lastName: String, about: String): Result<Unit> =
        callResult {
            it.telegramUpdateProfile(firstName, lastName, about)
        }

    /** Changes the public username; `null` clears it. Returns the new value. */
    suspend fun updateUsername(username: String?): Result<String?> = callResult {
        it.telegramUpdateUsername(username?.trim()?.trimStart('@')?.takeIf(String::isNotEmpty))
    }

    /** Uploads a validated JPEG/PNG/WebP file as the account's profile photo. */
    suspend fun setOwnPhoto(path: String): Result<Boolean> = callResult {
        it.telegramSetOwnPhoto(path)
    }

    /** Uploads a validated JPEG/PNG/WebP file as a group's or channel's photo. */
    suspend fun setChatPhoto(chatId: Long, path: String): Result<Boolean> = callResult {
        it.telegramSetChatPhoto(chatId, path)
    }

    suspend fun contacts(): Result<List<com.ayurust.data.model.Contact>> = callResult {
        it.telegramContacts()
    }

    /** Recent members of a group, megagroup or channel. */
    suspend fun participants(
        chatId: Long,
        limit: Int = 200,
    ): Result<List<com.ayurust.data.model.Participant>> = callResult {
        it.telegramParticipants(chatId, limit)
    }

    /** Whether the account may post a new message to the chat. */
    suspend fun canPost(chatId: Long): Result<Boolean> = callResult {
        it.telegramCanPost(chatId)
    }

    /** Default member rights of a group plus the account's own admin flag. */
    suspend fun groupPermissions(
        chatId: Long,
    ): Result<com.ayurust.data.model.GroupPermissions> = callResult {
        it.telegramGroupPermissions(chatId)
    }

    /** Invites a public username and returns the new member. */
    suspend fun inviteToGroup(
        chatId: Long,
        username: String,
    ): Result<com.ayurust.data.model.Participant> = callResult {
        it.telegramInviteToGroup(chatId, username.trim())
    }

    /** Leaves a group or channel; the local chat row is removed on success. */
    suspend fun leaveChat(chatId: Long): Result<Unit> = callResult {
        it.telegramLeaveChat(chatId)
    }

    /** Who reacted to a message, with the emoji each account left. */
    suspend fun messageReactions(
        chatId: Long,
        messageId: Long,
    ): Result<List<com.ayurust.data.model.ReactionActor>> = callResult {
        it.telegramMessageReactions(chatId, messageId)
    }

    /** Removes a member from a group or channel (needs the ban-users right). */
    suspend fun kickParticipant(chatId: Long, userId: Long): Result<Unit> = callResult {
        it.telegramKickParticipant(chatId, userId)
    }

    /** Grants a moderator role or removes every admin right. */
    suspend fun setAdmin(chatId: Long, userId: Long, admin: Boolean): Result<Unit> = callResult {
        it.telegramSetAdmin(chatId, userId, admin)
    }

    /** Primary invite link of a group or channel, created on demand. */
    suspend fun exportInviteLink(chatId: Long): Result<String> = callResult {
        it.telegramExportInviteLink(chatId)
    }

    /** Renames a group or channel; the local cache is updated by the core. */
    suspend fun editChatTitle(chatId: Long, title: String): Result<Unit> = callResult {
        it.telegramEditChatTitle(chatId, title.trim())
    }

    /**
     * Renames a group or channel and, when [about] is not blank, replaces its
     * description. The core trims both values and validates the limits; the
     * local chat row keeps the new title after a successful call.
     */
    suspend fun updateChatInfo(chatId: Long, title: String, about: String): Result<Unit> =
        callResult {
            it.telegramUpdateChatInfo(chatId, title.trim(), about.trim())
        }

    /** Sets the slow-mode interval (seconds; 0 disables it). */
    suspend fun setSlowMode(chatId: Long, seconds: Long): Result<Unit> = callResult {
        it.telegramSetSlowMode(chatId, seconds)
    }

    /**
     * Pending join requests of a channel or megagroup.
     *
     * Fails when the account is not an administrator: callers must hide the
     * section on failure instead of showing "no requests".
     */
    suspend fun joinRequests(chatId: Long): Result<List<com.ayurust.data.model.JoinRequest>> =
        callResult { it.telegramJoinRequests(chatId) }

    /** Approves or declines one request; `false` means it was handled already. */
    suspend fun resolveJoinRequest(
        chatId: Long,
        userId: Long,
        approve: Boolean,
    ): Result<Boolean> = callResult { it.telegramResolveJoinRequest(chatId, userId, approve) }

    /** Last 50 administrator actions, newest first. Fails for non-admins. */
    suspend fun adminLog(chatId: Long): Result<List<com.ayurust.data.model.AdminLogEntry>> =
        callResult { it.telegramAdminLog(chatId) }

    /**
     * All invite links of a group or channel, active first.
     *
     * Fails when the account cannot manage invites: callers hide the section on
     * failure instead of showing "no links".
     */
    suspend fun exportedInvites(
        chatId: Long,
    ): Result<List<com.ayurust.data.model.InviteLink>> =
        callResult { it.telegramExportedInvites(chatId) }

    /** Creates a link; null [expireSeconds]/[usageLimit] mean no restriction. */
    suspend fun createInviteLink(
        chatId: Long,
        title: String,
        expireSeconds: Long?,
        usageLimit: Long?,
    ): Result<com.ayurust.data.model.InviteLink> = callResult {
        it.telegramCreateInviteLink(chatId, title.trim(), expireSeconds, usageLimit)
    }

    /** Revokes one link and returns its new revoked state. */
    suspend fun revokeInviteLink(
        chatId: Long,
        link: String,
    ): Result<com.ayurust.data.model.InviteLink> = callResult {
        it.telegramRevokeInviteLink(chatId, link)
    }

    /** Removes a revoked link from the chat's list. */
    suspend fun deleteRevokedInvite(chatId: Long, link: String): Result<Unit> = callResult {
        it.telegramDeleteRevokedInvite(chatId, link)
    }

    suspend fun startChat(username: String): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramStartChat(username)
    }

    /** Joins a `t.me/...` invite/public link and returns the opened dialog. */
    suspend fun joinChat(link: String): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramJoinChat(link.trim())
    }

    /** Presses an inline keyboard button on a bot message. */
    suspend fun pressCallback(
        chatId: Long,
        messageId: Long,
        data: ByteArray,
    ): Result<com.ayurust.data.model.CallbackAnswer> = callResult {
        it.telegramBotCallback(chatId, messageId, data)
    }

    /** Blocks or unblocks another account. */
    suspend fun setBlocked(chatId: Long, blocked: Boolean): Result<Unit> = callResult {
        it.telegramSetBlocked(chatId, blocked)
    }

    /** Groups and channels shared with another account. */
    suspend fun commonChats(chatId: Long): Result<List<com.ayurust.data.model.CommonChat>> =
        callResult { it.telegramCommonChats(chatId) }

    /** Auto-delete period of a chat in seconds; `0` means off. */
    suspend fun chatTtl(chatId: Long): Result<Long> = callResult { it.telegramChatTtl(chatId) }

    /** Statistics of a channel or megagroup for the latest reporting period. */
    suspend fun chatStats(chatId: Long): Result<ChatStats> = callResult {
        it.telegramChatStats(chatId)
    }

    /** Turns the auto-delete timer of a chat on or off. */
    suspend fun setChatTtl(chatId: Long, periodSecs: Long): Result<Unit> = callResult {
        it.telegramSetChatTtl(chatId, periodSecs)
    }

    /** Devices currently signed into the account. */
    suspend fun sessions(): Result<List<com.ayurust.data.model.Session>> = callResult {
        it.telegramSessions()
    }

    /** Signs another device out. */
    suspend fun terminateSession(hash: Long): Result<Unit> = callResult {
        it.telegramTerminateSession(hash)
    }

    /** Reads one account privacy rule: status, photo, calls, forwards. */
    suspend fun privacy(key: String): Result<PrivacyValue> = callResult {
        when (it.telegramPrivacy(key)) {
            FfiPrivacy.EVERYBODY -> PrivacyValue.EVERYBODY
            FfiPrivacy.CONTACTS -> PrivacyValue.CONTACTS
            FfiPrivacy.NOBODY -> PrivacyValue.NOBODY
            FfiPrivacy.CUSTOM -> PrivacyValue.CUSTOM
        }
    }

    /** Rewrites one account privacy rule. */
    suspend fun setPrivacy(key: String, value: PrivacyValue): Result<Unit> = callResult {
        it.telegramSetPrivacy(
            key,
            when (value) {
                PrivacyValue.EVERYBODY -> FfiPrivacy.EVERYBODY
                PrivacyValue.CONTACTS -> FfiPrivacy.CONTACTS
                PrivacyValue.NOBODY -> FfiPrivacy.NOBODY
                PrivacyValue.CUSTOM -> FfiPrivacy.CUSTOM
            },
        )
    }

    /** Ephemeral typing state of a chat. */
    suspend fun typing(chatId: Long): com.ayurust.data.model.TypingKind? = callResult {
        when (it.telegramTyping(chatId)) {
            uniffi.ayu_ffi.FfiTypingKind.TYPING -> com.ayurust.data.model.TypingKind.TYPING
            uniffi.ayu_ffi.FfiTypingKind.RECORDING -> com.ayurust.data.model.TypingKind.RECORDING
            uniffi.ayu_ffi.FfiTypingKind.UPLOADING -> com.ayurust.data.model.TypingKind.UPLOADING
            uniffi.ayu_ffi.FfiTypingKind.CHOOSING -> com.ayurust.data.model.TypingKind.CHOOSING
            null -> null
        }
    }.getOrNull()

    /** Users blocked by this account. */
    suspend fun blockedUsers(): Result<List<com.ayurust.data.model.BlockedUser>> = callResult {
        it.telegramBlockedUsers()
    }

    /** Slash commands advertised by a bot in this chat. */
    suspend fun botCommands(chatId: Long): Result<List<com.ayurust.data.model.BotCommand>> =
        callResult { it.telegramBotCommands(chatId) }

    /** Creates a basic Telegram group and returns the local chat row. */
    suspend fun createGroup(
        title: String,
        memberIds: List<Long>,
    ): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramCreateGroup(title.trim(), memberIds)
    }

    /** Creates a broadcast channel and returns the local chat row. */
    suspend fun createChannel(
        title: String,
        about: String,
    ): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramCreateChannel(title.trim(), about.trim())
    }

    override suspend fun stories(): Result<List<com.ayurust.data.model.StoryPeer>> = callResult {
        it.telegramStories()
    }

    override suspend fun downloadStoryMedia(peerId: Long, storyId: Long, path: String): Result<Long> =
        callResult {
            it.telegramDownloadStoryMedia(peerId, storyId, path)
        }

    /** Returns false when Ghost Mode suppressed the read receipt. */
    override suspend fun readStories(peerId: Long, maxId: Long): Result<Boolean> = callResult {
        it.telegramReadStories(peerId, maxId)
    }

    override suspend fun storyViewers(peerId: Long, storyId: Long): Result<List<com.ayurust.data.model.StoryViewer>> =
        callResult {
            it.telegramStoryViewers(peerId, storyId)
        }

    suspend fun recentStickers(): Result<List<com.ayurust.data.model.Sticker>> = callResult {
        it.telegramRecentStickers()
    }

    suspend fun downloadStickerThumb(stickerId: Long, path: String): Result<Long> = callResult {
        it.telegramDownloadStickerThumb(stickerId, path)
    }

    /** Downloads the full TGS/WebM sticker document; preview remains the fallback. */
    suspend fun downloadStickerFile(stickerId: Long, path: String): Result<Long> = callResult {
        it.telegramDownloadStickerFile(stickerId, path)
    }

    suspend fun sendSticker(chatId: Long, stickerId: Long): Result<Message> = callResult {
        it.telegramSendSticker(chatId, stickerId)
    }

    /** Installed sticker sets in display order. */
    suspend fun stickerSets(): Result<List<com.ayurust.data.model.StickerSet>> = callResult {
        it.stickerSets()
    }

    suspend fun uninstallStickerSet(
        id: ULong,
        accessHash: Long,
    ): Result<Boolean> = callResult {
        it.uninstallStickerSet(id, accessHash)
    }

    /** Persists the full display order; [ids] must contain every installed set. */
    suspend fun reorderStickerSets(ids: List<ULong>): Result<Boolean> = callResult {
        it.reorderStickerSets(ids)
    }

    /** Loads one set for the preview grid; metadata only, no bytes. */
    suspend fun stickerSetPreview(
        id: ULong,
        accessHash: Long,
    ): Result<com.ayurust.data.model.StickerPreview> = callResult {
        it.stickerSetPreview(id, accessHash)
    }

    /** Previews a set by its `t.me/addstickers/<name>` short name. */
    suspend fun stickerSetPreviewByName(
        shortName: String,
    ): Result<com.ayurust.data.model.StickerPreview> = callResult {
        it.stickerSetPreviewByName(shortName)
    }

    /** Installs one set. Repeating the call is harmless. */
    suspend fun installStickerSet(
        id: ULong,
        accessHash: Long,
        archived: Boolean = false,
    ): Result<Boolean> = callResult {
        it.installStickerSet(id, accessHash, archived)
    }

    override suspend fun reactToStory(peerId: Long, storyId: Long, emoticon: String?): Result<Unit> =
        callResult {
            it.telegramReactStory(peerId, storyId, emoticon)
        }

    /** Sends a text reply to a story in the author's chat. */
    override suspend fun replyToStory(
        peerId: Long,
        storyId: Long,
        text: String,
    ): Result<Boolean> = callResult {
        it.telegramReplyToStory(peerId, storyId, text)
    }

    /** Publishes a photo or video story on the signed-in account. */
    override suspend fun sendStory(
        path: String,
        isVideo: Boolean,
        caption: String,
        durationSecs: Int,
        width: Int,
        height: Int,
    ): Result<Unit> = callResult {
        it.telegramSendStory(path, isVideo, caption, durationSecs, width, height)
    }

    /** Publishes a story with a caption and privacy; returns its server id. */
    override suspend fun postStory(
        kind: String,
        path: String,
        caption: String,
        privacy: String,
    ): Result<Long> = callResult {
        it.telegramPostStory(kind, path, caption, privacy)
    }

    suspend fun forwardMessages(
        fromChatId: Long,
        toChatId: Long,
        messageIds: List<Long>,
    ): Result<Int> = callResult {
        it.telegramForwardMessages(fromChatId, toChatId, messageIds)
    }

    suspend fun sendPhoto(chatId: Long, path: String, caption: String = ""): Result<Message> =
        callResult {
            it.telegramSendPhoto(chatId, path, caption)
        }

    /**
     * Uploads 2..10 photos and sends them as one Telegram album. The rows are
     * returned in display order and share one grouped id.
     */
    suspend fun sendAlbum(
        chatId: Long,
        paths: List<String>,
        caption: String = "",
    ): Result<List<Message>> = callResult {
        it.telegramSendAlbum(chatId, paths, caption)
    }

    suspend fun sendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): Result<Message> = callResult {
        it.telegramSendFile(chatId, path, caption, isVideo, durationSecs, width, height, mimeType)
    }

    suspend fun sendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Result<Message> = callResult {
        it.telegramSendVideoNote(chatId, path, width, height, durationSecs)
    }

    /**
     * Sends a poll or quiz. [correct] is the zero-based index of the right
     * answer and is only used when [quiz] is true.
     */
    suspend fun sendPoll(
        chatId: Long,
        question: String,
        options: List<String>,
        multiple: Boolean = false,
        quiz: Boolean = false,
        correct: Int? = null,
    ): Result<Message> = callResult {
        it.telegramSendPoll(chatId, question, options, multiple, quiz, correct)
    }

    /** Votes for one answer and returns the message with fresh voter counts. */
    suspend fun votePoll(chatId: Long, messageId: Long, optionIndex: Int): Result<Message> =
        callResult {
            it.telegramVotePoll(chatId, messageId, optionIndex)
        }

    /** Shares a static location pin. */
    suspend fun sendLocation(
        chatId: Long,
        latitude: Double,
        longitude: Double,
    ): Result<Message> = callResult {
        it.telegramSendLocation(chatId, latitude, longitude)
    }

    /** Shares a phone contact card in [chatId]. */
    suspend fun sendContact(
        chatId: Long,
        phone: String,
        firstName: String,
        lastName: String,
    ): Result<Message> = callResult {
        it.telegramSendContact(chatId, phone, firstName, lastName)
    }

    private suspend fun call(
        block: suspend (com.ayurust.data.bridge.AyuBridge) -> TelegramAuthState,
    ): Result<TelegramAuthState> {
        val bridge = provider.bridge
            ?: return Result.failure(IllegalStateException("Rust core is not available"))
        return try {
            val result = withContext(dispatcher) { block(bridge) }
            _state.value = result
            Result.success(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private suspend fun <T> callResult(
        block: suspend (com.ayurust.data.bridge.AyuBridge) -> T,
    ): Result<T> {
        val bridge = provider.bridge
            ?: return Result.failure(IllegalStateException("Rust core is not available"))
        return try {
            Result.success(withContext(dispatcher) { block(bridge) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    val isSignedIn: Boolean
        get() = _state.value.step == TelegramLoginStep.AUTHORIZED
}
