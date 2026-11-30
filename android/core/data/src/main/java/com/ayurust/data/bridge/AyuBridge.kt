package com.ayurust.data.bridge

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatStats
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.CustomEmojiFile
import com.ayurust.data.model.DialogSyncPage
import com.ayurust.data.model.GhostAction
import com.ayurust.data.model.GhostAuditEntry
import com.ayurust.data.model.GhostDecision
import com.ayurust.data.model.GhostSettings
import com.ayurust.data.model.GhostSettingsPatch
import com.ayurust.data.model.GroupPermissions
import com.ayurust.data.model.LifecycleEffect
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessagePage
import com.ayurust.data.model.MessageSearchHit
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.model.ProfilePhoto
import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.TelegramAuthState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Boundary between Kotlin and the Rust core.
 *
 * Implementations must never block the main thread: the production
 * implementation dispatches every native call to `Dispatchers.IO`. Keeping this
 * an interface allows repository logic and UI state to be tested on the JVM
 * without loading a `.so`.
 */
interface AyuBridge {
    val version: String

    /** Read-history events emitted after SQLite has been updated. */
    val readUpdates: Flow<Long> get() = emptyFlow()
    /** New/edited/deleted message events, keyed by dialog id. */
    val messageUpdates: Flow<Long> get() = emptyFlow()

    suspend fun listDialogs(archived: Boolean = false, offset: Int = 0, limit: Int = 50): List<Chat>
    /**
     * Keyset page below the stable (lastMessageTs, lastMessageId, id) position.
     * Bridges that only implement OFFSET paging return an empty list; the
     * repository falls back to its legacy offset path for those fakes.
     */
    suspend fun listDialogsAfter(
        archived: Boolean,
        lastMessageTs: Long,
        lastMessageId: Long,
        id: Long,
        limit: Int = 50,
    ): List<Chat> = emptyList()
    suspend fun listDialogsInFolder(
        folderId: Long,
        archived: Boolean = false,
        offset: Int = 0,
        limit: Int = 50,
    ): List<Chat>
    suspend fun folders(): List<com.ayurust.data.model.Folder>
    /**
     * Folder rules straight from the server (title, emoticon, include/exclude
     * peers). Bridges without Telegram data throw so the editor can show an
     * error instead of an empty account.
     */
    suspend fun telegramDialogFolders(): List<com.ayurust.data.model.DialogFolder> =
        throw UnsupportedOperationException("dialog folders are not available")
    /** Creates a folder when [id] is 0, updates it otherwise; returns the id. */
    suspend fun telegramSaveFolder(
        id: Long,
        title: String,
        emoticon: String?,
        includeIds: List<Long>,
        excludeIds: List<Long>,
    ): Long = throw UnsupportedOperationException("dialog folders are not available")
    /** Deletes a dialog folder. Folder 0 and the archive are rejected. */
    suspend fun telegramDeleteFolder(id: Long) {
        throw UnsupportedOperationException("dialog folders are not available")
    }
    suspend fun chat(id: Long): Chat?
    suspend fun upsertChat(chat: Chat, updatedAt: Long)
    suspend fun setUnread(chatId: Long, unread: Int): Boolean
    suspend fun markLocallyRead(chatId: Long): Boolean
    suspend fun setPinned(chatId: Long, pinned: Boolean): Boolean
    suspend fun deleteChat(chatId: Long): Boolean

    suspend fun loadMessages(chatId: Long, beforeId: Long?, limit: Int = 50): MessagePage
    suspend fun insertMessage(message: Message): Boolean
    suspend fun recordIncoming(message: Message, incrementUnread: Boolean): Boolean
    suspend fun deleteMessage(chatId: Long, messageId: Long): Boolean
    suspend fun messageCount(chatId: Long): Long
    suspend fun deletedMessages(limit: Int = 200): List<com.ayurust.data.model.DeletedMessage>
    suspend fun messageEdits(chatId: Long, messageId: Long): List<com.ayurust.data.model.MessageEdit>

    suspend fun getSetting(key: String): String?
    suspend fun setSetting(key: String, value: String, nowUnixMs: Long)

    suspend fun stats(): CoreStats
    suspend fun quickCheck(): Boolean
    suspend fun maintenance()

    suspend fun ghostSettings(): GhostSettings
    suspend fun updateGhostSettings(patch: GhostSettingsPatch, nowUnixMs: Long): GhostSettings
    suspend fun ghostDecide(action: GhostAction, nowUnixMs: Long): GhostDecision
    suspend fun ghostAudit(limit: Int = 64): List<GhostAuditEntry>
    suspend fun clearGhostAudit()
    suspend fun antiRecallEnabled(): Boolean
    suspend fun setAntiRecall(enabled: Boolean, nowUnixMs: Long): Boolean
    /** Retention window for recalled messages in days; 0 means unlimited. */
    suspend fun antiRecallRetentionDays(): Int = 0
    suspend fun setAntiRecallRetention(days: Int, nowUnixMs: Long): Int = days
    /** Deletes recalled rows older than the window; returns the removed count. */
    suspend fun pruneAntiRecall(nowUnixMs: Long): Int = 0

    suspend fun lifecycleState(): CoreLifecycleState
    suspend fun onVisible(nowMs: Long): List<LifecycleEffect>
    suspend fun onHidden(nowMs: Long): List<LifecycleEffect>
    suspend fun tick(nowMs: Long): List<LifecycleEffect>
    suspend fun onNetworkLost(nowMs: Long): List<LifecycleEffect>
    suspend fun onNetworkRestored(): List<LifecycleEffect>
    suspend fun onTerminate(): List<LifecycleEffect>

    suspend fun telegramOpen(
        sessionPath: String,
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): TelegramAuthState
    suspend fun telegramState(): TelegramAuthState
    suspend fun telegramIsAuthorized(): TelegramAuthState
    suspend fun telegramRequestCode(phone: String): TelegramAuthState
    suspend fun telegramSubmitCode(code: String): TelegramAuthState
    suspend fun telegramSubmitPassword(password: String): TelegramAuthState
    /** Exports a `tg://login?token=...` code for the QR login. */
    suspend fun telegramQrStart(): QrLoginCode =
        throw UnsupportedOperationException("QR login is not available")

    /**
     * One poll of the QR login: `"waiting"`, `"success"`, `"migrate:<dc>"`,
     * `"password"` or `"expired"`.
     */
    suspend fun telegramQrPoll(token: ByteArray): String =
        throw UnsupportedOperationException("QR login is not available")

    /** Accepts a code on the signed-in device (`auth.acceptLoginToken`). */
    suspend fun telegramQrAccept(token: ByteArray): Boolean =
        throw UnsupportedOperationException("QR login is not available")
    suspend fun telegramLogout(): TelegramAuthState
    suspend fun telegramSyncDialogs(limit: Int = 200): Int

    /**
     * Continues the cursor-based server dialog sync by one page. Rust applies
     * the page to SQLite in one transaction. Implementations that do not
     * support paging fall back to the legacy one-shot sync.
     */
    suspend fun telegramSyncDialogPage(limit: Int = 200): DialogSyncPage =
        DialogSyncPage(
            applied = telegramSyncDialogs(limit),
            total = null,
            exhausted = true,
            page = 1,
        )

    /** One-off newest page for the periodic reconcile pass. */
    suspend fun telegramReconcileDialogPage(limit: Int = 200): DialogSyncPage =
        DialogSyncPage(
            applied = telegramSyncDialogs(limit),
            total = null,
            exhausted = true,
            page = 1,
        )

    /** Drops the server cursor so the next page starts a fresh full traversal. */
    suspend fun telegramResetDialogSync() = Unit

    /** Cursor progress without a network request. */
    suspend fun telegramDialogSyncState(): DialogSyncPage =
        DialogSyncPage(applied = 0, total = null, exhausted = false, page = 0)

    /**
     * Dialog search over the whole SQLite cache, not only the loaded chat-list
     * page. Bridges without local search return an empty list and callers fall
     * back to filtering the loaded rows.
     */
    suspend fun searchDialogs(
        query: String,
        archived: Boolean = false,
        limit: Int = 50,
    ): List<Chat> = emptyList()

    suspend fun telegramSyncWarnings(): List<String>
    suspend fun telegramPollUpdates(): Int
    /** Monotonic read-event counter for one chat; 0 when no session exists. */
    suspend fun telegramReadSequence(chatId: Long): Long = 0
    suspend fun telegramMarkRead(chatId: Long): Boolean
    /** Moves a chat into the archive (folder 1) or back on the server. */
    suspend fun telegramSetArchived(chatId: Long, archived: Boolean): Boolean = false
    /**
     * Sets Telegram's server-side "mark as unread" flag (and clears it with
     * [unread] = `false`). Saved messages have no dialog peer and are rejected
     * by the server, so callers check the chat kind first.
     */
    suspend fun telegramSetDialogUnread(peerId: Long, unread: Boolean): Boolean = false
    /** Marks the chat read up to a message, ignoring Ghost read suppression. */
    suspend fun telegramReadUntil(chatId: Long, messageId: Long): Boolean = false
    suspend fun telegramSendTyping(chatId: Long): Boolean
    /**
     * Saves (or, with an empty [text], removes) the chat's cloud draft through
     * `messages.saveDraft`. The core mirrors a successful save into the local
     * draft setting; the result is the server verdict.
     */
    suspend fun telegramSaveDraft(chatId: Long, text: String): Boolean = false
    /** Cloud drafts (`messages.getAllDrafts`) as chat id to composer text. */
    suspend fun telegramDrafts(): List<uniffi.ayu_ffi.FfiDraft> = emptyList()
    suspend fun telegramSetOnline(online: Boolean): Boolean
    suspend fun telegramFetchHistory(chatId: Long, beforeId: Long? = null, limit: Int = 50): List<Message>
    suspend fun telegramSendText(
        chatId: Long,
        text: String,
        replyTo: Long? = null,
        silent: Boolean = false,
    ): Message

    /**
     * Sends Markdown text after the core converts the markers into Telegram
     * entities. Bridges that do not implement formatting fall back to plain
     * text so older fakes and builds keep working.
     */
    suspend fun telegramSendTextFormatted(
        chatId: Long,
        text: String,
        replyTo: Long? = null,
        silent: Boolean = false,
    ): Message = telegramSendText(chatId, text, replyTo, silent)
    suspend fun telegramDeleteMessage(chatId: Long, messageId: Long)
    suspend fun telegramDownloadMedia(chatId: Long, messageId: Long, path: String): Long
    /**
     * Read-only saved music of a profile. `userId = 0` asks about the
     * signed-in account. Bridges without Telegram data return an empty page.
     */
    suspend fun telegramSavedMusic(
        userId: Long,
        offset: Int = 0,
        limit: Int = 50,
    ): com.ayurust.data.model.SavedMusic = com.ayurust.data.model.SavedMusic(count = 0)
    /** Downloads one track returned by [telegramSavedMusic]. */
    suspend fun telegramDownloadSavedMusic(documentId: Long, path: String): Long =
        throw UnsupportedOperationException("saved music is not available")
    /**
     * Adds, removes or reorders a song on the signed-in account's profile.
     * Bridges without Telegram data throw so the UI can roll back its
     * optimistic update.
     */
    suspend fun telegramSaveMusic(
        reference: com.ayurust.data.model.SavedMusicRef,
        unsave: Boolean,
    ): Unit = throw UnsupportedOperationException("saved music is not available")
    suspend fun telegramDownloadAvatar(chatId: Long, path: String): Boolean
    suspend fun telegramSendVoice(chatId: Long, path: String, durationSecs: Int): Message
    suspend fun telegramEditMessage(chatId: Long, messageId: Long, text: String): Message
    suspend fun telegramScheduleMessage(
        chatId: Long,
        text: String,
        replyTo: Long?,
        sendAtUnixSeconds: Long,
    ): Message
    /** Lists the messages scheduled in [chatId], soonest first. */
    suspend fun telegramScheduledMessages(chatId: Long): List<Message>
    /** Cancels scheduled messages by id and drops their local copies. */
    suspend fun telegramDeleteScheduled(chatId: Long, messageIds: List<Long>)
    suspend fun telegramSetMuted(chatId: Long, muted: Boolean): Boolean
    suspend fun telegramSetMuteUntil(chatId: Long, untilUnixSeconds: Long?): Boolean
    suspend fun telegramSelfProfile(): com.ayurust.data.model.SelfProfile
    suspend fun telegramUserProfile(chatId: Long): com.ayurust.data.model.UserProfile
    /**
     * Historical profile pictures of [userId], downloaded into
     * [destinationDir]. Bridges without Telegram data keep the default failure.
     */
    suspend fun telegramUserPhotos(
        userId: Long,
        offset: Int,
        limit: Int,
        destinationDir: String,
    ): List<ProfilePhoto> =
        throw UnsupportedOperationException("profile photos are not available")
    suspend fun telegramUpdateProfile(firstName: String, lastName: String, about: String)
    /**
     * Uploads a JPEG/PNG/WebP file as the account's profile photo. Bridges
     * without Telegram data keep the default failure.
     */
    suspend fun telegramSetOwnPhoto(path: String): Boolean =
        throw UnsupportedOperationException("profile photo upload is not available")
    /** Uploads a JPEG/PNG/WebP file as a group's or channel's photo (admin only). */
    suspend fun telegramSetChatPhoto(chatId: Long, path: String): Boolean =
        throw UnsupportedOperationException("chat photo upload is not available")
    /**
     * Changes the public username; `null` or a blank value clears it. Returns
     * the username that is now set (`null` when cleared).
     */
    suspend fun telegramUpdateUsername(username: String?): String? =
        throw UnsupportedOperationException("username change is not available")
    suspend fun telegramSearchMessages(chatId: Long, query: String, limit: Int = 50): List<Message>
    suspend fun telegramSearchMedia(
        chatId: Long,
        kind: String,
        query: String,
        limit: Int = 50,
    ): List<Message>
    suspend fun telegramSearchGlobal(query: String, limit: Int = 50): List<Message>
    suspend fun telegramPinnedMessage(chatId: Long): Message?
    suspend fun telegramFetchMessage(chatId: Long, messageId: Long): Message
    suspend fun telegramClearHistory(chatId: Long)
    /** Deletes every message up to and including [maxId] on the server and locally. */
    suspend fun telegramDeleteHistory(chatId: Long, maxId: Long) {
        throw UnsupportedOperationException("history deletion is not available")
    }
    suspend fun telegramReportSpam(chatId: Long)
    suspend fun telegramSendTextWhenOnline(chatId: Long, text: String, replyTo: Long? = null): Message
    suspend fun telegramAddContact(chatId: Long, firstName: String, lastName: String, phone: String)
    /** Imports a phone number; `imported` is false when Telegram has no such user. */
    suspend fun telegramImportContact(
        phone: String,
        firstName: String,
        lastName: String,
    ): com.ayurust.data.model.Contact
    suspend fun telegramDeleteContact(userId: Long, accessHash: Long): Boolean
    /** Contacts matching a name or username; an empty query returns the whole saved list. */
    suspend fun telegramSearchContacts(query: String): List<com.ayurust.data.model.Contact>
    suspend fun telegramPinMessage(chatId: Long, messageId: Long, pinned: Boolean): Message?
    suspend fun telegramTranslateMessage(chatId: Long, messageId: Long, toLang: String): String
    suspend fun telegramTranscribeAudio(chatId: Long, messageId: Long): String
    suspend fun telegramStartChat(username: String): Chat
    suspend fun telegramJoinChat(link: String): Chat
    suspend fun telegramBotCallback(chatId: Long, messageId: Long, data: ByteArray): com.ayurust.data.model.CallbackAnswer
    suspend fun telegramSetBlocked(chatId: Long, blocked: Boolean)
    suspend fun telegramChatTtl(chatId: Long): Long
    /**
     * Channel or megagroup statistics for the last reporting period. Bridges
     * without statistics keep the default failure so the UI can hide the entry
     * instead of inventing values.
     */
    suspend fun telegramChatStats(chatId: Long): ChatStats =
        throw UnsupportedOperationException("chat statistics are not available")
    suspend fun telegramSetChatTtl(chatId: Long, periodSecs: Long)
    suspend fun telegramSessions(): List<com.ayurust.data.model.Session>
    suspend fun telegramTerminateSession(hash: Long)
    suspend fun telegramPrivacy(key: String): uniffi.ayu_ffi.FfiPrivacy
    suspend fun telegramSetPrivacy(key: String, value: uniffi.ayu_ffi.FfiPrivacy)
    suspend fun telegramBotCommands(chatId: Long): List<com.ayurust.data.model.BotCommand>
    suspend fun telegramBlockedUsers(limit: Int = 100): List<com.ayurust.data.model.BlockedUser>
    suspend fun telegramTyping(chatId: Long): uniffi.ayu_ffi.FfiTypingKind?
    suspend fun telegramCommonChats(chatId: Long, limit: Int = 50): List<com.ayurust.data.model.CommonChat>
    suspend fun telegramCreateGroup(title: String, memberIds: List<Long>): Chat
    suspend fun telegramCreateChannel(title: String, about: String): Chat
    suspend fun telegramContacts(): List<com.ayurust.data.model.Contact>
    /** Recent members of a group, megagroup or channel. */
    suspend fun telegramParticipants(chatId: Long, limit: Int = 200): List<com.ayurust.data.model.Participant>
    /** Whether the account may post a new message to the chat. */
    suspend fun telegramCanPost(chatId: Long): Boolean = true
    /**
     * Default member rights of a group plus the account's own admin flag.
     * Bridges without Telegram data leave the default failure so callers hide
     * the section instead of inventing values.
     */
    suspend fun telegramGroupPermissions(chatId: Long): GroupPermissions =
        throw UnsupportedOperationException("group permissions are not available")
    /** Invites a public username and returns the new member. */
    suspend fun telegramInviteToGroup(chatId: Long, username: String): com.ayurust.data.model.Participant
    /** Leaves a group or channel and drops its local chat row. */
    suspend fun telegramLeaveChat(chatId: Long)
    suspend fun telegramKickParticipant(chatId: Long, userId: Long)
    suspend fun telegramSetAdmin(chatId: Long, userId: Long, admin: Boolean)
    suspend fun telegramExportInviteLink(chatId: Long): String
    suspend fun telegramEditChatTitle(chatId: Long, title: String)
    /**
     * Renames a group or channel and, when [about] is not blank, replaces its
     * description. Returns true on success; a permission failure surfaces as an
     * exception so the dialog can keep the input and show the error. Bridges
     * without Telegram data keep the default failure.
     */
    suspend fun telegramUpdateChatInfo(chatId: Long, title: String, about: String): Boolean =
        throw UnsupportedOperationException("chat info editing is not available")
    suspend fun telegramSetSlowMode(chatId: Long, seconds: Long)
    /**
     * Pending join requests of a channel or megagroup. Only administrators get
     * a list: bridges without Telegram data throw, and a server-side permission
     * failure surfaces as an exception so the UI hides the section instead of
     * inventing "no requests".
     */
    suspend fun telegramJoinRequests(chatId: Long): List<com.ayurust.data.model.JoinRequest> =
        throw UnsupportedOperationException("join requests are not available")
    /** Approves or declines one pending join request; false when it is gone. */
    suspend fun telegramResolveJoinRequest(
        chatId: Long,
        userId: Long,
        approve: Boolean,
    ): Boolean = throw UnsupportedOperationException("join requests are not available")
    /** Last 50 administrator actions, newest first; fails for non-admins. */
    suspend fun telegramAdminLog(chatId: Long): List<com.ayurust.data.model.AdminLogEntry> =
        throw UnsupportedOperationException("the admin log is not available")
    /**
     * All invite links of a group or channel: active rows first, revoked rows
     * after them. Fails for accounts that cannot manage invites, so the UI hides
     * the section instead of claiming the chat has no links.
     */
    suspend fun telegramExportedInvites(chatId: Long): List<com.ayurust.data.model.InviteLink> =
        throw UnsupportedOperationException("invite links are not available")
    /** Creates an invite link with an optional name, lifetime and usage cap. */
    suspend fun telegramCreateInviteLink(
        chatId: Long,
        title: String,
        expireSeconds: Long?,
        usageLimit: Long?,
    ): com.ayurust.data.model.InviteLink =
        throw UnsupportedOperationException("invite links are not available")
    /** Revokes one link and returns it in its revoked state. */
    suspend fun telegramRevokeInviteLink(
        chatId: Long,
        link: String,
    ): com.ayurust.data.model.InviteLink =
        throw UnsupportedOperationException("invite links are not available")
    /** Removes a revoked link from the chat's list. */
    suspend fun telegramDeleteRevokedInvite(chatId: Long, link: String): Unit =
        throw UnsupportedOperationException("invite links are not available")
    suspend fun telegramStories(): List<com.ayurust.data.model.StoryPeer>
    suspend fun telegramDownloadStoryMedia(peerId: Long, storyId: Long, path: String): Long
    suspend fun telegramReadStories(peerId: Long, maxId: Long): Boolean
    suspend fun telegramStoryViewers(
        peerId: Long,
        storyId: Long,
        limit: Int = 100,
    ): List<com.ayurust.data.model.StoryViewer>
    suspend fun telegramReactStory(peerId: Long, storyId: Long, emoticon: String?)
    /** Replies to a story with a text message; false when the core refused it. */
    suspend fun telegramReplyToStory(peerId: Long, storyId: Long, text: String): Boolean =
        throw UnsupportedOperationException("story replies are not available")
    suspend fun telegramRecentStickers(): List<com.ayurust.data.model.Sticker>
    suspend fun telegramDownloadStickerThumb(stickerId: Long, path: String): Long

    /**
     * Downloads the full sticker document (TGS/WebM or static image) into
     * [path]. Bridges without full-file support throw, and the caller falls
     * back to [telegramDownloadStickerThumb].
     */
    suspend fun telegramDownloadStickerFile(stickerId: Long, path: String): Long =
        throw UnsupportedOperationException("full sticker download is not available")

    suspend fun telegramSendSticker(chatId: Long, stickerId: Long): Message

    /** Installed regular sticker sets in display order. */
    suspend fun stickerSets(): List<com.ayurust.data.model.StickerSet> =
        throw UnsupportedOperationException("sticker sets are not available")

    /** Uninstalls one set. Repeating the call is harmless. */
    suspend fun uninstallStickerSet(id: ULong, accessHash: Long): Boolean =
        throw UnsupportedOperationException("sticker sets are not available")

    /** Stores the display order of the installed sets; [ids] is the full list. */
    suspend fun reorderStickerSets(ids: List<ULong>): Boolean =
        throw UnsupportedOperationException("sticker sets are not available")

    /** Loads one set for the preview grid; metadata only, no bytes. */
    suspend fun stickerSetPreview(id: ULong, accessHash: Long): com.ayurust.data.model.StickerPreview =
        throw UnsupportedOperationException("sticker set preview is not available")

    /** Previews a set by its `t.me/addstickers/<name>` short name. */
    suspend fun stickerSetPreviewByName(shortName: String): com.ayurust.data.model.StickerPreview =
        throw UnsupportedOperationException("sticker set link preview is not available")

    /** Installs one set, optionally into the archived list. */
    suspend fun installStickerSet(id: ULong, accessHash: Long, archived: Boolean = false): Boolean =
        throw UnsupportedOperationException("sticker sets are not available")
    suspend fun telegramSendStory(
        path: String,
        isVideo: Boolean,
        caption: String,
        durationSecs: Int,
        width: Int,
        height: Int,
    )

    /** Publishes a photo or video story and returns its server id. */
    suspend fun telegramPostStory(
        kind: String,
        path: String,
        caption: String,
        privacy: String,
    ): Long = throw UnsupportedOperationException("stories are not available")
    suspend fun telegramSendReaction(
        chatId: Long,
        messageId: Long,
        emoticon: String?,
    ): Message
    suspend fun telegramMessageReactions(
        chatId: Long,
        messageId: Long,
        limit: Int = 100,
    ): List<com.ayurust.data.model.ReactionActor>
    suspend fun telegramMessageIdAt(chatId: Long, unixSeconds: Long): Long?
    suspend fun telegramForwardMessages(        fromChatId: Long,
        toChatId: Long,
        messageIds: List<Long>,
    ): Int
    suspend fun telegramDownloadThumbnail(
        chatId: Long,
        messageId: Long,
        path: String,
        maxWidth: Int = 800,
    ): Long
    suspend fun telegramSendPhoto(chatId: Long, path: String, caption: String = ""): Message
    /** Uploads 2..10 images and sends them as one album; returns the stored rows. */
    suspend fun telegramSendAlbum(
        chatId: Long,
        paths: List<String>,
        caption: String = "",
    ): List<Message>
    suspend fun telegramSendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): Message
    suspend fun telegramSendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Message
    suspend fun telegramSendPoll(
        chatId: Long,
        question: String,
        options: List<String>,
        multiple: Boolean,
        quiz: Boolean,
        correct: Int?,
    ): Message
    suspend fun telegramVotePoll(chatId: Long, messageId: Long, optionIndex: Int): Message
    suspend fun telegramSendLocation(chatId: Long, latitude: Double, longitude: Double): Message

    /** Shares one phone contact card; bridges without contact support reject it. */
    suspend fun telegramSendContact(
        chatId: Long,
        phone: String,
        firstName: String,
        lastName: String,
    ): Message = throw UnsupportedOperationException("contact sharing is not supported")

    suspend fun plugins(): List<PluginInfo>
    suspend fun inspectPlugin(path: String): PluginInspection
    suspend fun installPlugin(path: String, approved: Boolean, grants: List<String>): PluginInfo
    suspend fun setPluginEnabled(id: String, enabled: Boolean): PluginInfo
    suspend fun setPluginGrant(id: String, permission: String, granted: Boolean): PluginInfo
    suspend fun uninstallPlugin(id: String)
    suspend fun pluginRun(id: String, eventJson: String): String
    suspend fun pluginSafeMode(): Boolean
    suspend fun pluginSetSafeMode(enabled: Boolean): Boolean
    suspend fun pluginReportFailure(id: String, error: String): PluginInfo
    suspend fun pluginReportSuccess(id: String): PluginInfo
    suspend fun pluginPythonScript(id: String): com.ayurust.data.model.PluginScript?
    suspend fun trustedSigners(): List<String>
    suspend fun trustSigner(key: String)
    suspend fun revokeSigner(key: String)

    suspend fun draft(chatId: Long): String? = null
    suspend fun setDraft(chatId: Long, text: String) = Unit
    suspend fun searchMessages(query: String, limit: Int = 50): List<MessageSearchHit>

    /**
     * Downloads the custom-emoji documents [documentIds] into [directory].
     *
     * Files that already exist are reused; failures of individual documents are
     * skipped. Bridges without custom-emoji support return an empty list so the
     * bubble keeps the plain emoji character.
     */
    suspend fun loadCustomEmoji(
        documentIds: List<Long>,
        directory: String,
    ): List<CustomEmojiFile> = emptyList()
}
