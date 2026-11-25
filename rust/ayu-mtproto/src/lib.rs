//! Telegram MTProto client owned by Rust.
//!
//! One [`TelegramSession`] owns one Tokio runtime, one `grammers` client and a
//! single file-backed session. Android never creates a runtime per request: it
//! calls the blocking methods from `Dispatchers.IO` and the actor keeps the
//! connections warm.
//!
//! The crate deliberately does not depend on Android. Login and dialog mapping
//! are testable on the host; the FFI facade decides where the session file and
//! the cache database live.

pub mod folders;
pub mod login;
pub mod session;

use std::collections::{BTreeMap, VecDeque};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use crate::session::FileSession;
use ayu_core::model::{
    EntityKind, InlineButton, InlineButtonKind, MediaKind, MediaRef, MessageEntity, Reaction,
    ReplyButton, ReplyButtonKind,
};
use grammers_client::client::PasswordToken;
use grammers_client::media::Media;
use grammers_client::message::InputMessage;
use grammers_client::peer::Peer;
use grammers_client::tl;
use grammers_client::{Client, InvocationError, SignInError};
use grammers_session::types::{PeerAuth, PeerId, PeerRef};
use grammers_session::Session as SessionStorage;
use serde::{Deserialize, Serialize};
use thiserror::Error;
use tokio::runtime::Runtime;
use tokio::sync::Notify;
use tokio::task::JoinHandle;

pub use folders::{folder_ids_for, RemoteFolder};
pub use login::{LoginFlow, LoginStep};
/// Developer credentials from <https://my.telegram.org>. `api_hash` is a
/// secret: it lives in the encrypted app config, never in the cache database
/// or in a plugin-visible setting.
#[derive(Clone, Debug)]
pub struct TelegramConfig {
    pub api_id: i32,
    pub api_hash: String,
    pub session_path: PathBuf,
}

impl TelegramConfig {
    pub fn new(api_id: i32, api_hash: impl Into<String>, session_path: impl Into<PathBuf>) -> Self {
        Self {
            api_id,
            api_hash: api_hash.into(),
            session_path: session_path.into(),
        }
    }

    fn validate(&self) -> Result<(), MtError> {
        if self.api_id <= 0 {
            return Err(MtError::Config("api_id must be positive".into()));
        }
        if self.api_hash.trim().len() < 16 {
            return Err(MtError::Config("api_hash looks invalid".into()));
        }
        Ok(())
    }
}

#[derive(Debug, Error)]
pub enum MtError {
    #[error("config: {0}")]
    Config(String),
    #[error("session: {0}")]
    Session(String),
    #[error("network: {0}")]
    Network(String),
    #[error("login: {0}")]
    Login(String),
    #[error("not authorized")]
    NotAuthorized,
    #[error("unknown chat {0}")]
    UnknownChat(i64),
}

impl From<crate::session::SessionError> for MtError {
    fn from(value: crate::session::SessionError) -> Self {
        MtError::Session(value.to_string())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RemoteChatKind {
    Private,
    Group,
    Channel,
    SavedMessages,
}

/// One answer of a Telegram poll with its current voter count.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemotePollOption {
    pub text: String,
    pub voters: i64,
}

/// Answer to a pressed inline keyboard button.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BotCallbackAnswer {
    /// Toast text, or the body of an alert dialog when `alert` is set.
    pub message: Option<String>,
    /// URL the bot wants the client to open.
    pub url: Option<String>,
    pub alert: bool,
}

/// Poll or quiz attached to a message. `chosen` is the index of the answer the
/// signed-in account voted for, if any.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemotePoll {
    pub id: i64,
    pub question: String,
    pub options: Vec<RemotePollOption>,
    pub total_voters: i64,
    pub chosen: Option<i64>,
    pub closed: bool,
    pub quiz: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteMessage {
    pub id: i64,
    pub chat_id: i64,
    pub sender_id: Option<i64>,
    pub sent_at: i64,
    pub text: String,
    pub outgoing: bool,
    pub reply_to: Option<i64>,
    pub media: Option<MediaRef>,
    pub reactions: Vec<Reaction>,
    pub poll: Option<RemotePoll>,
    /// Album this message belongs to. Telegram assigns one id to every photo
    /// sent in a single `messages.sendMultiMedia` request.
    pub grouped_id: Option<i64>,
    /// Inline keyboard rows attached to a bot message; empty for normal chats.
    pub markup: Vec<Vec<InlineButton>>,
    /// Server-side formatting of `text`.
    pub entities: Vec<MessageEntity>,
    /// Persistent bot keyboard carried by the message; `Some(empty)` hides it.
    pub reply_keyboard: Option<Vec<Vec<ReplyButton>>>,
    /// "Forwarded from" display name, when the server supplies one.
    pub forward_from_name: Option<String>,
    /// Source user/chat id of a forwarded message.
    pub forward_from_id: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteDialog {
    pub chat_id: i64,
    pub kind: RemoteChatKind,
    pub title: String,
    pub unread_count: u32,
    pub pinned: bool,
    pub archived: bool,
    pub muted: bool,
    /// Account is a bot (bots are users).
    pub is_bot: bool,
    /// The account is in the user's contact list.
    pub is_contact: bool,
    /// Small group or megagroup.
    pub is_group: bool,
    /// Broadcast channel (not a megagroup).
    pub is_broadcast: bool,
    pub last_message: Option<RemoteMessage>,
}

/// Basic profile of the signed-in account.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSelfProfile {
    pub id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    pub premium: bool,
}

/// Value of an account privacy rule as the settings screen understands it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RemotePrivacy {
    Everybody,
    Contacts,
    Nobody,
    /// Allow/deny lists that the three presets cannot express.
    Custom,
}

fn privacy_key(name: &str) -> Result<grammers_client::tl::enums::InputPrivacyKey, MtError> {
    use grammers_client::tl;
    Ok(match name {
        "status" => tl::enums::InputPrivacyKey::StatusTimestamp,
        "photo" => tl::enums::InputPrivacyKey::ProfilePhoto,
        "calls" => tl::enums::InputPrivacyKey::PhoneCall,
        "forwards" => tl::enums::InputPrivacyKey::Forwards,
        "phone" => tl::enums::InputPrivacyKey::PhoneNumber,
        "voice" => tl::enums::InputPrivacyKey::VoiceMessages,
        "birthday" => tl::enums::InputPrivacyKey::Birthday,
        other => return Err(MtError::Config(format!("unknown privacy key {other:?}"))),
    })
}

fn privacy_from_rules(rules: &[grammers_client::tl::enums::PrivacyRule]) -> RemotePrivacy {
    use grammers_client::tl;
    if rules
        .iter()
        .any(|rule| matches!(rule, tl::enums::PrivacyRule::PrivacyValueAllowAll))
    {
        RemotePrivacy::Everybody
    } else if rules
        .iter()
        .any(|rule| matches!(rule, tl::enums::PrivacyRule::PrivacyValueAllowContacts))
    {
        RemotePrivacy::Contacts
    } else if rules
        .iter()
        .any(|rule| matches!(rule, tl::enums::PrivacyRule::PrivacyValueDisallowAll))
    {
        RemotePrivacy::Nobody
    } else {
        RemotePrivacy::Custom
    }
}

/// What a peer is currently doing in a chat.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TypingKind {
    Typing,
    Recording,
    Uploading,
    Choosing,
    Other,
}

/// Presence of another account as shown on the profile screen.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RemotePresence {
    Online,
    /// Last seen at this Unix timestamp.
    Offline(i64),
    /// Telegram hides the exact time beyond these buckets.
    Recently,
    LastWeek,
    LastMonth,
    Unknown,
}

/// One entry of the account's block list.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteBlockedUser {
    pub user_id: i64,
    pub name: String,
}

/// One `/command` a bot advertises.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteBotCommand {
    pub command: String,
    pub description: String,
}

/// One active Telegram session (device) of the signed-in account.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSession {
    pub hash: i64,
    pub device: String,
    pub platform: String,
    pub app_name: String,
    pub ip: String,
    pub country: String,
    pub created_at: i64,
    pub active_at: i64,
    pub current: bool,
}

/// Full profile of another account, shown when a private chat title is
/// tapped. `bio` is empty when the account has no `about` text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteUserProfile {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    pub bio: String,
    pub premium: bool,
    /// The signed-in account has blocked this user.
    pub blocked: bool,
    /// The user is in the account's contact list.
    pub is_contact: bool,
    /// Online / last seen state.
    pub presence: RemotePresence,
}

/// One story item, flattened for the UI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStory {
    pub id: i64,
    pub peer_id: i64,
    pub date: i64,
    pub expires: i64,
    pub caption: String,
    pub viewed: bool,
    /// The account's own reaction, when it reacted to this story.
    pub sent_reaction: Option<String>,
    pub media: Option<MediaRef>,
}

/// All active stories of one peer, oldest first.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStoryPeer {
    pub peer_id: i64,
    /// Display name from the stories response, used when the chat cache has no
    /// row yet (e.g. a story from a user the account has not opened).
    pub name: String,
    pub max_read_id: i64,
    pub stories: Vec<RemoteStory>,
}

/// One viewer of a story, with an optional reaction.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStoryViewer {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub date: i64,
    pub reaction: Option<String>,
}

/// Options for [`TelegramSession::send_file`].
pub struct OutgoingFile<'a> {
    pub is_video: bool,
    pub duration_secs: u32,
    pub width: u32,
    pub height: u32,
    pub mime_type: &'a str,
}

/// One recent sticker, flattened for the picker.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSticker {
    pub id: i64,
    /// Emoji the sticker is bound to (shown when a preview cannot be loaded).
    pub emoji: String,
    pub mime_type: String,
    pub animated: bool,
}

/// Cached sticker document: needed to send and to preview it.
#[derive(Clone)]
struct StickerEntry {
    input: grammers_client::tl::enums::InputDocument,
    thumbs: Vec<grammers_client::media::PhotoSize>,
}

/// One saved contact.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteContact {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
}

/// One member of a group, megagroup or channel.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteParticipant {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub bot: bool,
    /// Creator or administrator of the group/channel.
    pub admin: bool,
}

/// One participant who reacted to a message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteReactionActor {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub emoticon: String,
    pub date: i64,
}

/// A peer resolved from a public username.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResolvedChat {
    pub chat_id: i64,
    pub title: String,
    pub kind: RemoteChatKind,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RemoteUpdate {
    NewMessage(RemoteMessage),
    MessageEdited(RemoteMessage),
    MessageDeleted {
        chat_id: Option<i64>,
        ids: Vec<i64>,
    },
    /// Ephemeral typing state; stored separately and never persisted.
    Typing {
        chat_id: i64,
        user_id: Option<i64>,
        kind: TypingKind,
    },
}

/// One poll of Telegram's QR login, see [`TelegramSession::qr_login`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QrLogin {
    pub url: Option<String>,
    pub expires_at: i64,
    pub step: LoginStep,
}

/// Payload encoded into the QR code: `tg://login?token=<base64url>`.
pub fn qr_login_url(token: &[u8]) -> String {
    use base64::Engine;
    let encoded = base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(token);
    format!("tg://login?token={encoded}")
}

/// A connected Telegram session. Not `Sync` by itself because grammers owns
/// non-Sync internals, so the FFI wraps it in a mutex and calls it from one IO
/// thread at a time.
/// Latest typing hint of a chat: peer id, kind and when it arrived.
type TypingEntry = (Option<i64>, TypingKind, std::time::Instant);
type TypingMap = std::sync::Mutex<BTreeMap<i64, TypingEntry>>;

pub struct TelegramSession {
    runtime: Runtime,
    client: Client,
    flow: LoginFlow,
    api_id: i32,
    api_hash: String,
    session: Arc<FileSession>,
    login_token: Option<grammers_client::client::LoginToken>,
    password_token: Option<grammers_client::client::PasswordToken>,
    peers: BTreeMap<i64, PeerRef>,
    /// Resolved peer objects, kept only for profile-photo download.
    peer_objects: BTreeMap<i64, Peer>,
    /// Raw `InputUser` values for saved contacts, required to invite them to a
    /// new group. Filled by [`TelegramSession::fetch_contacts`].
    contact_inputs: BTreeMap<i64, grammers_client::tl::enums::InputUser>,
    /// Recent stickers with everything needed to send and preview them.
    stickers: BTreeMap<i64, StickerEntry>,
    me: Option<String>,
    updates: Arc<Mutex<VecDeque<RemoteUpdate>>>,
    updates_start: Arc<Notify>,
    /// Latest typing state per chat (peer id, kind, received at).
    typing: Arc<TypingMap>,
    _pool: JoinHandle<()>,
    _updates: JoinHandle<()>,
}

impl TelegramSession {
    /// Opens the session file and starts the sender pool. Network connections
    /// are opened lazily by grammers on the first request.
    pub fn connect(
        config: TelegramConfig,
        session_key: Option<crate::session::SessionKey>,
    ) -> Result<Self, MtError> {
        config.validate()?;
        if let Some(parent) = config.session_path.parent() {
            std::fs::create_dir_all(parent).map_err(|error| MtError::Session(error.to_string()))?;
        }
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .thread_name("ayu-mtproto")
            .build()
            .map_err(|error| MtError::Session(error.to_string()))?;

        let session = Arc::new(FileSession::open(&config.session_path, session_key)?);
        let pool = grammers_client::SenderPool::new(Arc::clone(&session), config.api_id);
        let client = Client::new(pool.handle.clone());
        let runner = runtime.spawn(pool.runner.run());
        // Process updates in order through grammers' stream. The FFI layer
        // drains this bounded queue when the app is in the foreground; if the
        // consumer is slow the oldest events are dropped rather than stalling
        // the network connection.
        let updates = Arc::new(Mutex::new(VecDeque::new()));
        let queue = Arc::clone(&updates);
        let client_for_updates = client.clone();
        let receiver = pool.updates;
        let start = Arc::new(Notify::new());
        let start_for_task = Arc::clone(&start);
        let updates_task = runtime.spawn(async move {
            // The update stream must not be created before login: grammers
            // resolves gaps against the session, which has no user until then.
            start_for_task.notified().await;
            let mut stream = match client_for_updates
                .stream_updates(
                    receiver,
                    grammers_client::sender::UpdatesConfiguration { catch_up: true },
                )
                .await
            {
                Ok(stream) => stream,
                Err(_) => return,
            };
            while let Ok(update) = stream.next().await {
                if let Some(item) = remote_update(&update) {
                    let mut queue = queue
                        .lock()
                        .unwrap_or_else(|poisoned| poisoned.into_inner());
                    if queue.len() >= 512 {
                        queue.pop_front();
                    }
                    queue.push_back(item);
                }
            }
        });

        Ok(Self {
            runtime,
            client,
            flow: LoginFlow::new(),
            api_id: config.api_id,
            api_hash: config.api_hash,
            session,
            login_token: None,
            password_token: None,
            peers: BTreeMap::new(),
            peer_objects: BTreeMap::new(),
            contact_inputs: BTreeMap::new(),
            stickers: BTreeMap::new(),
            me: None,
            updates,
            updates_start: start,
            typing: Arc::new(Mutex::new(BTreeMap::new())),
            _pool: runner,
            _updates: updates_task,
        })
    }

    pub fn is_authorized(&mut self) -> Result<bool, MtError> {
        let authorized = self
            .runtime
            .block_on(self.client.is_authorized())
            .map_err(|error| MtError::Network(error.to_string()))?;
        if authorized {
            self.flow.mark_authorized();
            self.updates_start.notify_one();
            if self.me.is_none() {
                if let Ok(user) = self.runtime.block_on(self.client.get_me()) {
                    self.me = Some(user.full_name());
                }
            }
        }
        Ok(authorized)
    }

    pub fn login_step(&self) -> &LoginStep {
        self.flow.step()
    }

    pub fn me(&self) -> Option<&str> {
        self.me.as_deref()
    }

    /// Drains updates received while the app was connected. Called from the
    /// foreground; never blocks the network task.
    pub fn take_updates(&self) -> Vec<RemoteUpdate> {
        let mut queue = self
            .updates
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let drained: Vec<RemoteUpdate> = queue.drain(..).collect();
        drop(queue);
        let mut result = Vec::with_capacity(drained.len());
        for update in drained {
            match update {
                RemoteUpdate::Typing {
                    chat_id,
                    user_id,
                    kind,
                } => {
                    let mut typing = self
                        .typing
                        .lock()
                        .unwrap_or_else(|poisoned| poisoned.into_inner());
                    if kind == TypingKind::Other {
                        // Cancel/unsupported actions clear the hint.
                        typing.remove(&chat_id);
                    } else {
                        typing.insert(chat_id, (user_id, kind, std::time::Instant::now()));
                    }
                }
                other => result.push(other),
            }
        }
        result
    }

    /// Current typing state of a chat; hints expire after six seconds because
    /// Telegram sends no "stopped" update when the app closes.
    pub fn typing(&self, chat_id: i64) -> Option<TypingKind> {
        let mut typing = self
            .typing
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        match typing.get(&chat_id) {
            Some((_, kind, at)) if at.elapsed() < std::time::Duration::from_secs(6) => Some(*kind),
            Some(_) => {
                typing.remove(&chat_id);
                None
            }
            None => None,
        }
    }

    /// Requests a login code. The returned step is always `AwaitingCode`.
    pub fn request_login_code(&mut self, phone: &str) -> Result<LoginStep, MtError> {
        if self.is_authorized()? {
            self.flow.mark_authorized();
            return Ok(self.flow.step().clone());
        }
        self.flow.begin(phone).map_err(MtError::Config)?;
        let token = self
            .runtime
            .block_on(self.client.request_login_code(phone, &self.api_hash))
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.login_token = Some(token);
        self.password_token = None;
        Ok(self.flow.step().clone())
    }

    /// Submits the SMS/app code. Returns `AwaitingPassword` when the account
    /// has 2FA enabled, otherwise `Authorized`.
    pub fn submit_code(&mut self, code: &str) -> Result<LoginStep, MtError> {
        let token = self
            .login_token
            .take()
            .ok_or_else(|| MtError::Login("request a login code first".into()))?;
        match self
            .runtime
            .block_on(self.client.sign_in(&token, code.trim()))
        {
            Ok(user) => {
                self.me = Some(user.full_name());
                self.flow.mark_authorized();
                self.updates_start.notify_one();
                Ok(self.flow.step().clone())
            }
            Err(SignInError::PasswordRequired(password)) => {
                let hint = password.hint().map(str::to_string);
                self.password_token = Some(password);
                self.login_token = Some(token);
                self.flow
                    .request_password(hint.as_deref())
                    .map_err(MtError::Login)?;
                Ok(self.flow.step().clone())
            }
            Err(SignInError::InvalidCode) => {
                // Keep the token: Telegram allows retrying the same code hash.
                self.login_token = Some(token);
                Err(MtError::Login("invalid login code".into()))
            }
            Err(SignInError::SignUpRequired) => Err(MtError::Login(
                "account does not exist; sign up in an official client first".into(),
            )),
            Err(SignInError::Other(error)) => {
                self.login_token = Some(token);
                Err(MtError::Network(error.to_string()))
            }
            Err(SignInError::InvalidPassword(_)) => Err(MtError::Login("invalid password".into())),
        }
    }

    pub fn submit_password(&mut self, password: &str) -> Result<LoginStep, MtError> {
        let token = self
            .password_token
            .take()
            .ok_or_else(|| MtError::Login("no password was requested".into()))?;
        match self
            .runtime
            .block_on(self.client.check_password(token, password))
        {
            Ok(user) => {
                self.me = Some(user.full_name());
                self.flow.mark_authorized();
                self.updates_start.notify_one();
                Ok(self.flow.step().clone())
            }
            Err(SignInError::InvalidPassword(password)) => {
                self.password_token = Some(password);
                Err(MtError::Login("invalid password".into()))
            }
            Err(error) => Err(MtError::Login(error.to_string())),
        }
    }

    /// One poll of Telegram's QR ("link a desktop device") login.
    ///
    /// `url` is the `tg://login?token=...` payload to encode into a QR image; it
    /// is only present while Telegram hands out a fresh token. `expires_at` is a
    /// Unix timestamp. When the account has 2FA the step becomes
    /// [`LoginStep::AwaitingPassword`] and [`Self::submit_password`] finishes it.
    pub fn qr_login(&mut self, except_ids: Vec<i64>) -> Result<QrLogin, MtError> {
        if self.is_authorized()? {
            return Ok(self.qr_result(None));
        }
        let request = tl::functions::auth::ExportLoginToken {
            api_id: self.api_id,
            api_hash: self.api_hash.clone(),
            except_ids,
        };
        match self.runtime.block_on(self.client.invoke(&request)) {
            Ok(tl::enums::auth::LoginToken::Token(token)) => Ok(QrLogin {
                url: Some(qr_login_url(&token.token)),
                expires_at: i64::from(token.expires),
                step: self.flow.step().clone(),
            }),
            Ok(tl::enums::auth::LoginToken::Success(_)) => {
                self.finish_qr_login()?;
                Ok(self.qr_result(None))
            }
            Ok(tl::enums::auth::LoginToken::MigrateTo(migrate)) => {
                self.import_qr_token(migrate.dc_id, migrate.token)?;
                Ok(self.qr_result(None))
            }
            Err(InvocationError::Rpc(error)) if error.name == "SESSION_PASSWORD_NEEDED" => {
                self.request_qr_password()?;
                Ok(self.qr_result(None))
            }
            Err(error) => Err(MtError::Network(error.to_string())),
        }
    }

    fn qr_result(&self, url: Option<String>) -> QrLogin {
        QrLogin {
            url,
            expires_at: 0,
            step: self.flow.step().clone(),
        }
    }

    fn finish_qr_login(&mut self) -> Result<(), MtError> {
        if let Ok(user) = self.runtime.block_on(self.client.get_me()) {
            self.me = Some(user.full_name());
        }
        self.flow.mark_authorized();
        self.updates_start.notify_one();
        Ok(())
    }

    /// Telegram answered `loginTokenMigrateTo`: the account lives on another DC,
    /// so the token has to be imported there and that DC becomes the home one.
    fn import_qr_token(&mut self, dc_id: i32, token: Vec<u8>) -> Result<(), MtError> {
        let request = tl::functions::auth::ImportLoginToken { token };
        let imported = self
            .runtime
            .block_on(self.client.invoke_in_dc(dc_id, &request));
        match imported {
            Ok(tl::enums::auth::LoginToken::Success(_)) => {
                self.runtime
                    .block_on(self.session.set_home_dc_id(dc_id))
                    .map_err(|error| MtError::Session(error.to_string()))?;
                self.finish_qr_login()
            }
            Ok(_) => Err(MtError::Login("unexpected QR login token state".into())),
            Err(InvocationError::Rpc(error)) if error.name == "SESSION_PASSWORD_NEEDED" => {
                self.runtime
                    .block_on(self.session.set_home_dc_id(dc_id))
                    .map_err(|error| MtError::Session(error.to_string()))?;
                self.request_qr_password()
            }
            Err(error) => Err(MtError::Network(error.to_string())),
        }
    }

    fn request_qr_password(&mut self) -> Result<(), MtError> {
        let password = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::account::GetPassword {}))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::account::Password::Password(password) = password;
        let token = PasswordToken::new(password);
        let hint = token.hint().map(str::to_string);
        self.password_token = Some(token);
        self.flow.qr_password(hint.as_deref());
        Ok(())
    }

    pub fn logout(&mut self) -> Result<(), MtError> {
        self.runtime
            .block_on(self.client.sign_out())
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.flow.reset();
        self.login_token = None;
        self.password_token = None;
        self.peers.clear();
        self.peer_objects.clear();
        self.contact_inputs.clear();
        self.me = None;
        Ok(())
    }

    /// Fetches the archive (folder 1) through the raw TL call, because
    /// `grammers`' dialog iterator is hard-wired to folder 0. Only the fields
    /// the chat list needs are mapped: titles, unread/pin/mute flags and the
    /// last message text.
    pub fn fetch_archived_dialogs(&mut self, limit: usize) -> Result<Vec<RemoteDialog>, MtError> {
        use grammers_client::tl;
        use std::collections::HashMap;

        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::messages::GetDialogs {
                exclude_pinned: false,
                folder_id: Some(1),
                offset_date: 0,
                offset_id: 0,
                offset_peer: tl::enums::InputPeer::Empty,
                limit: limit.clamp(1, 200) as i32,
                hash: 0,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;

        let (raw_dialogs, raw_messages, raw_users, raw_chats) = match response {
            tl::enums::messages::Dialogs::Dialogs(dialogs) => (
                dialogs.dialogs,
                dialogs.messages,
                dialogs.users,
                dialogs.chats,
            ),
            tl::enums::messages::Dialogs::Slice(dialogs) => (
                dialogs.dialogs,
                dialogs.messages,
                dialogs.users,
                dialogs.chats,
            ),
            tl::enums::messages::Dialogs::NotModified(_) => return Ok(Vec::new()),
        };

        let mut users: HashMap<i64, (String, bool, bool)> = HashMap::new();
        for user in raw_users {
            if let tl::enums::User::User(user) = user {
                let name = [
                    user.first_name.unwrap_or_default(),
                    user.last_name.unwrap_or_default(),
                ]
                .join(" ");
                users.insert(user.id, (name.trim().to_string(), user.bot, user.contact));
            }
        }
        let mut chats: HashMap<i64, (String, bool, bool)> = HashMap::new();
        for chat in raw_chats {
            match chat {
                tl::enums::Chat::Chat(chat) => {
                    chats.insert(chat.id, (chat.title.clone(), true, false));
                }
                tl::enums::Chat::Channel(channel) => {
                    chats.insert(
                        channel.id,
                        (channel.title.clone(), channel.megagroup, channel.broadcast),
                    );
                }
                tl::enums::Chat::Forbidden(chat) => {
                    chats.insert(chat.id, (chat.title.clone(), false, false));
                }
                _ => {}
            }
        }
        let mut messages: HashMap<i32, RemoteMessage> = HashMap::new();
        for message in raw_messages {
            if let tl::enums::Message::Message(message) = message {
                let chat_id = match raw_peer_id(&message.peer_id) {
                    Some(chat_id) => chat_id,
                    None => continue,
                };
                messages.insert(
                    message.id,
                    RemoteMessage {
                        id: i64::from(message.id),
                        chat_id,
                        sender_id: message.from_id.as_ref().and_then(raw_peer_id),
                        sent_at: i64::from(message.date),
                        text: message.message.clone(),
                        outgoing: message.out,
                        reply_to: None,
                        media: None,
                        reactions: Vec::new(),
                        poll: None,
                        grouped_id: message.grouped_id,
                        markup: Vec::new(),
                        entities: Vec::new(),
                        reply_keyboard: None,
                        forward_from_name: None,
                        forward_from_id: None,
                    },
                );
            }
        }

        let now_secs = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|elapsed| elapsed.as_secs() as i64)
            .unwrap_or(0);
        let mut result = Vec::new();
        for dialog in raw_dialogs {
            let tl::enums::Dialog::Dialog(dialog) = dialog else {
                // `Dialog::Folder` is the archive pseudo-entry itself.
                continue;
            };
            let Some(chat_id) = raw_peer_id(&dialog.peer) else {
                continue;
            };
            let (title, is_group, is_broadcast, is_bot, is_contact) = match &dialog.peer {
                tl::enums::Peer::User(peer) => {
                    let entry = users.get(&peer.user_id);
                    (
                        entry.map(|value| value.0.clone()).unwrap_or_default(),
                        false,
                        false,
                        entry.map(|value| value.1).unwrap_or(false),
                        entry.map(|value| value.2).unwrap_or(false),
                    )
                }
                tl::enums::Peer::Chat(peer) => (
                    chats
                        .get(&peer.chat_id)
                        .map(|value| value.0.clone())
                        .unwrap_or_default(),
                    true,
                    false,
                    false,
                    false,
                ),
                tl::enums::Peer::Channel(peer) => {
                    let entry = chats.get(&peer.channel_id);
                    (
                        entry.map(|value| value.0.clone()).unwrap_or_default(),
                        entry.map(|value| value.1).unwrap_or(false),
                        entry.map(|value| value.2).unwrap_or(false),
                        false,
                        false,
                    )
                }
            };
            let muted = match &dialog.notify_settings {
                tl::enums::PeerNotifySettings::Settings(settings) => settings
                    .mute_until
                    .is_some_and(|until| i64::from(until) > now_secs),
            };
            let last_message = messages.get(&dialog.top_message).cloned();
            result.push(RemoteDialog {
                chat_id,
                kind: if is_group {
                    RemoteChatKind::Group
                } else if is_broadcast {
                    RemoteChatKind::Channel
                } else {
                    RemoteChatKind::Private
                },
                title,
                unread_count: dialog.unread_count.max(0) as u32,
                pinned: dialog.pinned,
                archived: true,
                muted,
                is_bot,
                is_contact,
                is_group,
                is_broadcast,
                last_message,
            });
        }
        Ok(result)
    }

    /// Folder definitions in the account's tab order. `chatlist`-style folders
    /// (shared chat folders) are skipped: they need a separate peer context and
    /// do not appear in the normal tab strip.
    pub fn fetch_folders(&mut self) -> Result<Vec<RemoteFolder>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetDialogFilters {}),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::DialogFilters::Filters(filters) = response;
        let mut result = Vec::new();
        for (index, filter) in filters.filters.iter().enumerate() {
            let tl::enums::DialogFilter::Filter(filter) = filter else {
                continue;
            };
            let peers = |list: &[tl::enums::InputPeer]| -> Vec<i64> {
                list.iter().filter_map(input_peer_dialog_id).collect()
            };
            let title = match &filter.title {
                tl::enums::TextWithEntities::Entities(text) => text.text.clone(),
            };
            result.push(RemoteFolder {
                id: i64::from(filter.id),
                title,
                emoticon: filter.emoticon.clone(),
                sort_order: index as i64,
                pinned_peers: peers(&filter.pinned_peers),
                include_peers: peers(&filter.include_peers),
                exclude_peers: peers(&filter.exclude_peers),
                contacts: filter.contacts,
                non_contacts: filter.non_contacts,
                groups: filter.groups,
                broadcasts: filter.broadcasts,
                bots: filter.bots,
                exclude_muted: filter.exclude_muted,
                exclude_read: filter.exclude_read,
                exclude_archived: filter.exclude_archived,
            });
        }
        Ok(result)
    }

    /// Returns peer ids in the server's pinned order (most recently pinned
    /// first) for the main folder.
    pub fn fetch_pinned_order(&mut self) -> Result<Vec<i64>, MtError> {
        use grammers_client::tl::enums::Peer as RawPeer;
        let response = self
            .runtime
            .block_on(self.client.invoke(
                &grammers_client::tl::functions::messages::GetPinnedDialogs { folder_id: 0 },
            ))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let grammers_client::tl::enums::messages::PeerDialogs::Dialogs(peers) = response;
        let mut result = Vec::with_capacity(peers.dialogs.len());
        for dialog in peers.dialogs {
            let grammers_client::tl::enums::Dialog::Dialog(dialog) = dialog else {
                continue;
            };
            let chat_id = match dialog.peer {
                RawPeer::User(peer) => peer.user_id,
                RawPeer::Chat(peer) => -peer.chat_id,
                RawPeer::Channel(peer) => -(1_000_000_000_000 + peer.channel_id),
            };
            result.push(chat_id);
        }
        Ok(result)
    }

    /// Fetches dialogs and remembers peer references so later calls can send
    /// messages without another username lookup.
    pub fn fetch_dialogs(&mut self, limit: usize) -> Result<Vec<RemoteDialog>, MtError> {
        let mut result = Vec::new();
        let now_secs = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|elapsed| elapsed.as_secs() as i64)
            .unwrap_or(0);
        let mut dialogs = self.client.iter_dialogs();
        while result.len() < limit {
            let Some(dialog) = self
                .runtime
                .block_on(dialogs.next())
                .map_err(|error| MtError::Network(error.to_string()))?
            else {
                break;
            };
            let chat_id = dialog
                .peer_id()
                .bot_api_dialog_id()
                .ok_or_else(|| MtError::Session("dialog without a stable id".into()))?;
            let peer_ref = dialog.peer_ref();
            self.peers.insert(chat_id, peer_ref);
            self.peer_objects.insert(chat_id, dialog.peer().clone());
            let kind = match dialog.peer() {
                Peer::User(user) if user.is_self() => RemoteChatKind::SavedMessages,
                Peer::User(_) => RemoteChatKind::Private,
                Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
                Peer::Channel(_) => RemoteChatKind::Channel,
            };
            let (unread_count, pinned) = raw_dialog_flags(&dialog);
            let (is_bot, is_contact, is_group, is_broadcast) = dialog_flags(&dialog);
            let last_message = dialog.last_message.as_ref().map(|message| {
                let media = message.media();
                RemoteMessage {
                    id: i64::from(message.id()),
                    chat_id,
                    sender_id: message
                        .sender()
                        .and_then(|peer| peer.id().bot_api_dialog_id()),
                    sent_at: message.date().as_second(),
                    text: location_fallback(message.text(), media.as_ref()),
                    outgoing: message.outgoing(),
                    reply_to: message.reply_to_message_id().map(i64::from),
                    media: media.as_ref().and_then(media_metadata).map(|mut media| {
                        media.spoiler = message_spoiler(message);
                        media
                    }),
                    reactions: remote_reactions(message),
                    poll: media.as_ref().and_then(media_poll),
                    grouped_id: message.grouped_id(),
                    markup: message_markup(message),
                    entities: message_entities(message),
                    reply_keyboard: message_reply_keyboard(message),
                    forward_from_name: message_forward(message).0,
                    forward_from_id: message_forward(message).1,
                }
            });
            result.push(RemoteDialog {
                chat_id,
                kind,
                title: dialog
                    .peer()
                    .name()
                    .unwrap_or("Deleted account")
                    .to_string(),
                unread_count,
                pinned,
                archived: false,
                muted: raw_dialog_muted(&dialog, now_secs),
                is_bot,
                is_contact,
                is_group,
                is_broadcast,
                last_message,
            });
        }
        Ok(result)
    }

    pub fn fetch_history(
        &mut self,
        chat_id: i64,
        limit: usize,
        before_id: Option<i64>,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let mut messages = self.client.iter_messages(peer).limit(limit);
        if let Some(before_id) = before_id {
            messages = messages.offset_id(before_id.min(i32::MAX as i64) as i32);
        }
        let mut result = Vec::new();
        while let Some(message) = self
            .runtime
            .block_on(messages.next())
            .map_err(|error| MtError::Network(error.to_string()))?
        {
            let media = message.media();
            result.push(RemoteMessage {
                id: i64::from(message.id()),
                chat_id,
                sender_id: message
                    .sender()
                    .and_then(|peer| peer.id().bot_api_dialog_id()),
                sent_at: message.date().as_second(),
                text: location_fallback(message.text(), media.as_ref()),
                outgoing: message.outgoing(),
                reply_to: message.reply_to_message_id().map(i64::from),
                media: media.as_ref().and_then(media_metadata).map(|mut media| {
                    media.spoiler = message_spoiler(&message);
                    media
                }),
                reactions: remote_reactions(&message),
                poll: media.as_ref().and_then(media_poll),
                grouped_id: message.grouped_id(),
                markup: message_markup(&message),
                entities: message_entities(&message),
                reply_keyboard: message_reply_keyboard(&message),
                forward_from_name: message_forward(&message).0,
                forward_from_id: message_forward(&message).1,
            });
        }
        Ok(result)
    }

    /// Sends a text message as soon as the peer comes online.
    pub fn send_text_when_online(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
    ) -> Result<RemoteMessage, MtError> {
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let peer = self.peer_ref(chat_id)?;
        let input = InputMessage::new()
            .text(text)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .schedule_once_online();
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("sent message has no peer".into()))
    }

    pub fn send_text(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
        silent: bool,
    ) -> Result<RemoteMessage, MtError> {
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let peer = self.peer_ref(chat_id)?;
        let input = InputMessage::new()
            .text(text)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .silent(silent);
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(RemoteMessage {
            id: i64::from(message.id()),
            chat_id,
            sender_id: message
                .sender()
                .and_then(|peer| peer.id().bot_api_dialog_id()),
            sent_at: message.date().as_second(),
            text: message.text().to_string(),
            outgoing: message.outgoing(),
            reply_to,
            media: None,
            reactions: Vec::new(),
            poll: None,
            grouped_id: None,
            markup: Vec::new(),
            entities: Vec::new(),
            reply_keyboard: None,
            forward_from_name: None,
            forward_from_id: None,
        })
    }

    /// Sends a poll or a quiz. `options` must contain 2..10 non-empty answers;
    /// `correct` is the zero-based index of the right answer of a quiz.
    pub fn send_poll(
        &mut self,
        chat_id: i64,
        question: &str,
        options: Vec<String>,
        multiple: bool,
        quiz: bool,
        correct: Option<i64>,
    ) -> Result<RemoteMessage, MtError> {
        let media = input_poll_media(question, &options, multiple, quiz, correct)?;
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Votes for one answer of a poll and returns the message with the fresh
    /// voter counts. Telegram replaces the whole vote, so one option is sent.
    pub fn vote_poll(
        &mut self,
        chat_id: i64,
        message_id: i64,
        option_index: u32,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::messages::SendVote {
                peer: input,
                msg_id: id,
                options: vec![option_index.to_string().into_bytes()],
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.fetch_message(chat_id, message_id)
    }

    /// Shares a static location pin. Live locations are intentionally not
    /// supported; the app only needs "send my current position".
    pub fn send_location(
        &mut self,
        chat_id: i64,
        latitude: f64,
        longitude: f64,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::tl;
        if !latitude.is_finite()
            || !longitude.is_finite()
            || !(-90.0..=90.0).contains(&latitude)
            || !(-180.0..=180.0).contains(&longitude)
        {
            return Err(MtError::Config(
                "latitude or longitude is out of range".into(),
            ));
        }
        let media = tl::enums::InputMedia::GeoPoint(tl::types::InputMediaGeoPoint {
            geo_point: tl::enums::InputGeoPoint::Point(tl::types::InputGeoPoint {
                lat: latitude,
                long: longitude,
                accuracy_radius: None,
            }),
        });
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Sends a local file as a document; videos get the `InputVideo` attributes
    /// so Telegram streams them inline instead of showing a generic file.
    pub fn send_file(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        caption: &str,
        file: OutgoingFile<'_>,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::media::InputVideo;
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let input = if file.is_video {
            let video = InputVideo::new(uploaded)
                .size(
                    file.width.min(i32::MAX as u32) as i32,
                    file.height.min(i32::MAX as u32) as i32,
                )
                .duration(std::time::Duration::from_secs(u64::from(
                    file.duration_secs.max(1),
                )))
                .mime_type(if file.mime_type.is_empty() {
                    "video/mp4"
                } else {
                    file.mime_type
                });
            let media: grammers_client::tl::enums::InputMedia = video.into();
            InputMessage::new().media(media)
        } else {
            InputMessage::new().document(uploaded)
        };
        let input = if caption.trim().is_empty() {
            input
        } else {
            input.text(caption.trim())
        };
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Uploads a local file as a photo message.
    pub fn send_photo(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        caption: &str,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let mut input = InputMessage::new();
        let caption = caption.trim();
        if !caption.is_empty() {
            input = input.text(caption);
        }
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input.photo(uploaded)))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Uploads 2..10 local images and sends them as one album.
    ///
    /// The caption, when non-empty, is attached to the first photo. The raw
    /// `messages.sendMultiMedia` call is used instead of a helper because the
    /// app needs the server rows (with their shared `grouped_id`) back.
    pub fn send_album(
        &mut self,
        chat_id: i64,
        paths: Vec<PathBuf>,
        caption: Option<String>,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        use grammers_client::tl;

        validate_album(&paths)?;
        let peer = self.peer_ref(chat_id)?;
        let caption = caption.unwrap_or_default();
        let caption = caption.trim();

        let mut uploaded = Vec::with_capacity(paths.len());
        for path in &paths {
            uploaded.push(self.upload(path)?);
        }

        let mut multi_media = Vec::with_capacity(uploaded.len());
        for (index, file) in uploaded.into_iter().enumerate() {
            let media = tl::enums::InputMedia::UploadedPhoto(tl::types::InputMediaUploadedPhoto {
                spoiler: false,
                live_photo: false,
                file: file.raw,
                stickers: None,
                ttl_seconds: None,
                video: None,
            });
            multi_media.push(tl::enums::InputSingleMedia::Media(
                tl::types::InputSingleMedia {
                    media,
                    random_id: rand::random(),
                    // Telegram shows the caption under the album; the server
                    // accepts it on any item and clients render it once.
                    message: if index == 0 {
                        caption.to_string()
                    } else {
                        String::new()
                    },
                    entities: None,
                },
            ));
        }

        let updates = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::SendMultiMedia {
                        silent: false,
                        background: false,
                        clear_draft: false,
                        peer: peer.into(),
                        reply_to: None,
                        schedule_date: None,
                        multi_media,
                        send_as: None,
                        noforwards: false,
                        update_stickersets_order: false,
                        invert_media: false,
                        quick_reply_shortcut: None,
                        effect: None,
                        allow_paid_floodskip: false,
                        allow_paid_stars: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;

        let mut result = album_messages(&updates, chat_id);
        if result.is_empty() {
            return Err(MtError::Session(
                "album messages were not returned by Telegram".into(),
            ));
        }
        result.sort_by_key(|message| message.id);
        Ok(result)
    }

    /// Uploads a local square video as a round video message ("video note").
    pub fn send_video_note(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        width: u32,
        height: u32,
        duration_secs: u32,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let video = grammers_client::media::InputVideo::new(uploaded)
            .round_message(true)
            .mime_type("video/mp4")
            .size(
                width.min(i32::MAX as u32) as i32,
                height.min(i32::MAX as u32) as i32,
            )
            .duration(std::time::Duration::from_secs(u64::from(
                duration_secs.max(1),
            )));
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(video)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Uploads a recorded voice message. `duration_secs` comes from the
    /// recorder and is what the bubble shows before playback metadata loads.
    pub fn send_voice(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        duration_secs: u32,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let audio = grammers_client::media::InputAudio::new(uploaded)
            .voice(true)
            .mime_type("audio/mp4")
            .duration(std::time::Duration::from_secs(u64::from(
                duration_secs.max(1),
            )));
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(audio)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Edits the text of an outgoing message and returns the server row.
    pub fn edit_message(
        &mut self,
        chat_id: i64,
        message_id: i64,
        text: &str,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        self.runtime
            .block_on(
                self.client
                    .edit_message(peer, id, InputMessage::new().text(text)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let messages = self
            .runtime
            .block_on(self.client.get_messages_by_id(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        messages
            .into_iter()
            .flatten()
            .next()
            .and_then(|message| remote_message(&message))
            .ok_or_else(|| MtError::Session("edited message was not returned".into()))
    }

    /// Forwards messages with the server's copy semantics (no "forwarded from"
    /// spoofing: the header is added by Telegram itself).
    pub fn forward_messages(
        &mut self,
        from_chat_id: i64,
        message_ids: &[i64],
        to_chat_id: i64,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let source = self.peer_ref(from_chat_id)?;
        let destination = self.peer_ref(to_chat_id)?;
        let ids: Vec<i32> = message_ids
            .iter()
            .map(|id| (*id).clamp(1, i32::MAX as i64) as i32)
            .collect();
        if ids.is_empty() {
            return Err(MtError::Config("no messages to forward".into()));
        }
        let forwarded = self
            .runtime
            .block_on(self.client.forward_messages(destination, &ids, source))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(forwarded
            .into_iter()
            .flatten()
            .filter_map(|message| remote_message(&message))
            .collect())
    }

    /// Sets or clears the account's reaction on a message. `None` removes it.
    pub fn send_reaction(
        &mut self,
        chat_id: i64,
        message_id: i64,
        emoticon: Option<&str>,
    ) -> Result<(), MtError> {
        use grammers_client::message::InputReactions;
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        let reactions = match emoticon {
            Some(emoticon) => InputReactions::emoticon(emoticon),
            None => InputReactions::remove(),
        };
        self.runtime
            .block_on(self.client.send_reactions(peer, id, reactions))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Re-reads one message from the server (after a reaction or edit).
    /// Who reacted to a message, with the emoji each account left.
    pub fn message_reactions(
        &mut self,
        chat_id: i64,
        message_id: i64,
        limit: u32,
    ) -> Result<Vec<RemoteReactionActor>, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetMessageReactionsList {
                        peer: peer.into(),
                        id: message_id.clamp(1, i32::MAX as i64) as i32,
                        reaction: None,
                        offset: None,
                        limit: limit.clamp(1, 100) as i32,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::MessageReactionsList::List(list) = response;
        let users = participant_users(list.users);
        Ok(list
            .reactions
            .into_iter()
            .map(|entry| match entry {
                tl::enums::MessagePeerReaction::Reaction(reaction) => reaction,
            })
            .filter_map(|reaction| {
                let tl::enums::Peer::User(peer_user) = reaction.peer_id else {
                    return None;
                };
                let tl::enums::Reaction::Emoji(emoji) = reaction.reaction else {
                    return None;
                };
                let participant = remote_participant(users.get(&peer_user.user_id)?);
                Some(RemoteReactionActor {
                    user_id: peer_user.user_id,
                    name: participant.name,
                    username: participant.username,
                    emoticon: emoji.emoticon,
                    date: i64::from(reaction.date),
                })
            })
            .collect())
    }

    pub fn fetch_message(
        &mut self,
        chat_id: i64,
        message_id: i64,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        let messages = self
            .runtime
            .block_on(self.client.get_messages_by_id(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        messages
            .into_iter()
            .flatten()
            .next()
            .and_then(|message| remote_message(&message))
            .ok_or_else(|| MtError::Session(format!("message {message_id} not found")))
    }

    /// Saved contacts with names, usernames and phone numbers.
    /// Slash commands advertised by a bot. Non-bot chats and bots with no
    /// command list return an empty vector; failures are not fatal for the UI.
    pub fn bot_commands(&mut self, chat_id: i64) -> Result<Vec<RemoteBotCommand>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        if let Ok(peer) = self.peer_ref(chat_id) {
            if peer.id.kind() != PeerKind::User {
                return Ok(Vec::new());
            }
            let Some(user_id) = peer.id.bare_id() else {
                return Ok(Vec::new());
            };
            let bot = tl::enums::InputUser::User(tl::types::InputUser {
                user_id,
                access_hash: peer.auth.hash(),
            });
            let response = self.runtime.block_on(
                self.client
                    .invoke(&tl::functions::users::GetFullUser { id: bot }),
            );
            let Ok(tl::enums::users::UserFull::Full(full)) = response else {
                return Ok(Vec::new());
            };
            let tl::enums::UserFull::Full(user) = full.full_user;
            let Some(tl::enums::BotInfo::Info(info)) = user.bot_info else {
                return Ok(Vec::new());
            };
            return Ok(info
                .commands
                .unwrap_or_default()
                .into_iter()
                .map(|command| {
                    let tl::enums::BotCommand::Command(command) = command;
                    RemoteBotCommand {
                        command: command.command,
                        description: command.description,
                    }
                })
                .collect());
        }
        Ok(Vec::new())
    }

    /// Reports a peer for spam. The server may show the account a review notice.
    pub fn report_spam(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::ReportPeer {
                peer: input,
                reason: tl::enums::ReportReason::InputReportReasonSpam,
                message: String::new(),
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Deletes the whole conversation on the server and in the local cache.
    pub fn clear_history(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() == PeerKind::Channel {
            let bare = peer
                .id
                .bare_id()
                .ok_or_else(|| MtError::Config("channel has no id".into()))?;
            let channel = input_channel(peer, bare);
            self.runtime
                .block_on(self.client.invoke(&tl::functions::channels::DeleteHistory {
                    for_everyone: true,
                    channel,
                    max_id: 0,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
        } else {
            let input: tl::enums::InputPeer = peer.into();
            self.runtime
                .block_on(self.client.invoke(&tl::functions::messages::DeleteHistory {
                    just_clear: false,
                    revoke: true,
                    peer: input,
                    max_id: 0,
                    min_date: None,
                    max_date: None,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
        }
        Ok(())
    }

    /// Adds a user to the account's contacts. `phone` must be in international
    /// format; Telegram matches the contact by it.
    pub fn add_contact(
        &mut self,
        user_id: i64,
        first_name: &str,
        last_name: &str,
        phone: &str,
    ) -> Result<(), MtError> {
        use grammers_client::tl;

        let user = self.input_user(user_id)?;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::contacts::AddContact {
                add_phone_privacy_exception: false,
                id: user,
                first_name: first_name.trim().to_string(),
                last_name: last_name.trim().to_string(),
                phone: phone.trim().to_string(),
                note: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Removes a user from the contact list (the account itself is untouched).
    pub fn delete_contact(&mut self, user_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let user = self.input_user(user_id)?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::contacts::DeleteContacts { id: vec![user] }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// `InputUser` with the cached access hash of `chat_id`.
    fn input_user(
        &mut self,
        chat_id: i64,
    ) -> Result<grammers_client::tl::enums::InputUser, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let user_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Config("not a user".into()))?;
        Ok(tl::enums::InputUser::User(tl::types::InputUser {
            user_id,
            access_hash: peer.auth.hash(),
        }))
    }

    /// Users blocked by the signed-in account.
    pub fn blocked_users(&mut self, limit: u32) -> Result<Vec<RemoteBlockedUser>, MtError> {
        use grammers_client::tl;

        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::contacts::GetBlocked {
                my_stories_from: false,
                offset: 0,
                limit: limit.clamp(1, 100) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let users = response.users();
        Ok(response
            .blocked()
            .into_iter()
            .filter_map(|entry| {
                let tl::enums::PeerBlocked::Blocked(entry) = entry;
                let user_id = raw_peer_id(&entry.peer_id)?;
                let name: String = users
                    .iter()
                    .find_map(|user| match user {
                        tl::enums::User::User(user) if user.id == user_id => {
                            let name = format!(
                                "{} {}",
                                user.first_name.clone().unwrap_or_default(),
                                user.last_name.clone().unwrap_or_default()
                            );
                            Some(name.trim().to_string())
                        }
                        _ => None,
                    })
                    .filter(|name| !name.is_empty())
                    .unwrap_or_else(|| format!("User {user_id}"));
                Some(RemoteBlockedUser { user_id, name })
            })
            .collect())
    }

    /// Server-side speech-to-text of a voice message. Returns an empty string
    /// while Telegram is still processing it (the caller may retry later).
    pub fn transcribe_audio(&mut self, chat_id: i64, message_id: i64) -> Result<String, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::TranscribeAudio {
                        peer: input,
                        msg_id: message_id as i32,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::TranscribedAudio::Audio(audio) = response;
        Ok(if audio.pending {
            String::new()
        } else {
            audio.text
        })
    }

    /// Current value of one account privacy rule.
    pub fn privacy(&mut self, key: &str) -> Result<RemotePrivacy, MtError> {
        use grammers_client::tl;

        let key = privacy_key(key)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::GetPrivacy { key }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::account::PrivacyRules::Rules(rules) = response;
        Ok(privacy_from_rules(&rules.rules))
    }

    /// Rewrites one account privacy rule. Custom user lists are replaced, which
    /// matches the three presets the settings screen offers.
    pub fn set_privacy(&mut self, key: &str, value: RemotePrivacy) -> Result<(), MtError> {
        use grammers_client::tl;

        let key = privacy_key(key)?;
        let rule = match value {
            RemotePrivacy::Everybody => tl::enums::InputPrivacyRule::InputPrivacyValueAllowAll,
            RemotePrivacy::Contacts => tl::enums::InputPrivacyRule::InputPrivacyValueAllowContacts,
            RemotePrivacy::Nobody => tl::enums::InputPrivacyRule::InputPrivacyValueDisallowAll,
            RemotePrivacy::Custom => {
                return Err(MtError::Config(
                    "custom privacy lists cannot be set from this screen".into(),
                ))
            }
        };
        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::SetPrivacy {
                key,
                rules: vec![rule],
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Devices currently signed into this account.
    pub fn sessions(&mut self) -> Result<Vec<RemoteSession>, MtError> {
        use grammers_client::tl;

        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::GetAuthorizations {}),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::account::Authorizations::Authorizations(list) = response;
        Ok(list
            .authorizations
            .into_iter()
            .map(|session| {
                let tl::enums::Authorization::Authorization(raw) = session;
                RemoteSession {
                    hash: raw.hash,
                    device: raw.device_model,
                    platform: raw.platform,
                    app_name: raw.app_name,
                    ip: raw.ip,
                    country: raw.country,
                    created_at: i64::from(raw.date_created),
                    active_at: i64::from(raw.date_active),
                    current: raw.current,
                }
            })
            .collect())
    }

    /// Signs another device out by its session hash.
    pub fn terminate_session(&mut self, hash: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let confirmed = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::ResetAuthorization { hash }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        if !confirmed {
            return Err(MtError::Session("session termination was refused".into()));
        }
        Ok(())
    }

    pub fn fetch_contacts(&mut self) -> Result<Vec<RemoteContact>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::contacts::GetContacts { hash: 0 }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let contacts = match response {
            tl::enums::contacts::Contacts::Contacts(contacts) => contacts,
            _ => return Ok(Vec::new()),
        };
        let saved: std::collections::HashSet<i64> = contacts
            .contacts
            .iter()
            .map(|contact| match contact {
                tl::enums::Contact::Contact(contact) => contact.user_id,
            })
            .collect();
        let mut result = Vec::new();
        for user in contacts.users {
            let tl::enums::User::User(user) = user else {
                continue;
            };
            if !saved.contains(&user.id) {
                continue;
            }
            // A contact always carries an access hash; it is what lets
            // `messages.createChat` invite this account later.
            if let Some(access_hash) = user.access_hash {
                self.contact_inputs.insert(
                    user.id,
                    tl::enums::InputUser::User(tl::types::InputUser {
                        user_id: user.id,
                        access_hash,
                    }),
                );
            }
            let first = user.first_name.clone().unwrap_or_default();
            let last = user.last_name.clone().unwrap_or_default();
            let name = format!("{first} {last}").trim().to_string();
            result.push(RemoteContact {
                user_id: user.id,
                name: if name.is_empty() {
                    format!("User {}", user.id)
                } else {
                    name
                },
                username: user.username.clone(),
                phone: user.phone.clone(),
            });
        }
        result.sort_by_key(|contact| contact.name.to_lowercase());
        Ok(result)
    }

    /// Joins a public `t.me/name` chat or a private `t.me/+hash` invite and
    /// returns the joined peer, ready to be opened in the conversation screen.
    ///
    /// Public chats are joined with `channels.joinChannel`; "already a
    /// participant" is treated as success so pasting an old link still opens the
    /// chat. Private links go through `messages.importChatInvite`.
    pub fn join_chat(&mut self, link: &str) -> Result<ResolvedChat, MtError> {
        let text = link.trim();
        if text.is_empty() {
            return Err(MtError::Config("invite link is empty".into()));
        }
        let lower = text.to_lowercase();
        let private = lower.contains("t.me/+")
            || lower.contains("t.me/joinchat/")
            || lower.contains("telegram.me/+")
            || lower.contains("telegram.dog/+")
            || lower.contains("joinchat/");
        if private {
            let url = if lower.starts_with("http") {
                text.to_string()
            } else {
                format!("https://{text}")
            };
            let peer = self
                .runtime
                .block_on(self.client.accept_invite_link(&url))
                .map_err(|error| MtError::Network(error.to_string()))?
                .ok_or_else(|| MtError::Login("invite accepted but no chat was returned".into()))?;
            return self.resolved_chat_from_peer(peer);
        }

        let username = text
            .trim_start_matches("https://")
            .trim_start_matches("http://")
            .trim_start_matches("t.me/")
            .trim_start_matches("telegram.me/")
            .trim_start_matches('@')
            .trim_end_matches('/');
        let resolved = self.resolve_username(username)?;
        if matches!(
            resolved.kind,
            RemoteChatKind::Group | RemoteChatKind::Channel
        ) {
            if let Some(reference) = self.peers.get(&resolved.chat_id).copied() {
                match self.runtime.block_on(self.client.join_chat(reference)) {
                    Ok(_) => {}
                    // Already a member: the link still has to open the chat.
                    Err(error) if error.to_string().contains("USER_ALREADY_PARTICIPANT") => {}
                    Err(error) if error.to_string().contains("CHANNELS_TOO_MUCH") => {}
                    Err(error) => return Err(MtError::Network(error.to_string())),
                }
            }
        }
        Ok(resolved)
    }

    /// Auto-delete period of a chat in seconds; `0` means the timer is off.
    pub fn chat_ttl(&mut self, chat_id: i64) -> Result<i64, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        let period = match peer.id.kind() {
            PeerKind::User => {
                let user_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Config("not a user profile".into()))?;
                let input = tl::enums::InputUser::User(tl::types::InputUser {
                    user_id,
                    access_hash: peer.auth.hash(),
                });
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::users::GetFullUser { id: input }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::users::UserFull::Full(full) = response;
                match full.full_user {
                    tl::enums::UserFull::Full(user) => user.ttl_period,
                }
            }
            PeerKind::Chat => {
                let chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Config("chat has no id".into()))?;
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::messages::GetFullChat { chat_id }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                full_chat_ttl(response)
            }
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Config("channel has no id".into()))?;
                let channel = tl::enums::InputChannel::Channel(tl::types::InputChannel {
                    channel_id,
                    access_hash: peer.auth.hash(),
                });
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::GetFullChannel { channel }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                full_chat_ttl(response)
            }
        };
        Ok(i64::from(period.unwrap_or(0)))
    }

    /// Turns the auto-delete timer of a chat on or off. The server answers with
    /// a service message, so the UI only needs to reload the chat.
    pub fn set_history_ttl(&mut self, chat_id: i64, period_secs: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::messages::SetHistoryTtl {
                peer: input,
                period: period_secs.clamp(0, i32::MAX as i64) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Blocks or unblocks another account. Both calls are idempotent on the
    /// server, so the UI can toggle without re-reading the current state.
    pub fn set_blocked(&mut self, chat_id: i64, blocked: bool) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let result = if blocked {
            self.runtime
                .block_on(self.client.invoke(&tl::functions::contacts::Block {
                    my_stories_from: false,
                    id: input,
                }))
        } else {
            self.runtime
                .block_on(self.client.invoke(&tl::functions::contacts::Unblock {
                    my_stories_from: false,
                    id: input,
                }))
        };
        result.map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Groups and channels shared with another account, newest activity first.
    pub fn common_chats(&mut self, chat_id: i64, limit: u32) -> Result<Vec<ResolvedChat>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::{PeerId, PeerKind};

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::User {
            return Err(MtError::Config("common chats need a user".into()));
        }
        let user_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Config("common chats need a user".into()))?;
        let input = tl::enums::InputUser::User(tl::types::InputUser {
            user_id,
            access_hash: peer.auth.hash(),
        });
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetCommonChats {
                        user_id: input,
                        max_id: 0,
                        limit: limit.clamp(1, 100) as i32,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let chats = match response {
            tl::enums::messages::Chats::Chats(list) => list.chats,
            tl::enums::messages::Chats::Slice(slice) => slice.chats,
        };
        let mut result = Vec::new();
        for chat in chats {
            let (peer_id, kind) = match &chat {
                tl::enums::Chat::Chat(raw) => (PeerId::chat(raw.id), RemoteChatKind::Group),
                tl::enums::Chat::Channel(raw) => (
                    PeerId::channel(raw.id),
                    if raw.megagroup {
                        RemoteChatKind::Group
                    } else {
                        RemoteChatKind::Channel
                    },
                ),
                _ => continue,
            };
            let Some(id) = peer_id.and_then(|id| id.bot_api_dialog_id()) else {
                continue;
            };
            let title = match &chat {
                tl::enums::Chat::Chat(raw) => raw.title.clone(),
                tl::enums::Chat::Channel(raw) => raw.title.clone(),
                _ => String::new(),
            };
            result.push(ResolvedChat {
                chat_id: id,
                title,
                kind,
            });
        }
        Ok(result)
    }

    /// Caches a freshly joined peer and maps it to the UI model.
    fn resolved_chat_from_peer(&mut self, peer: Peer) -> Result<ResolvedChat, MtError> {
        let chat_id = peer
            .id()
            .bot_api_dialog_id()
            .ok_or_else(|| MtError::Session("peer has no stable id".into()))?;
        let reference = self
            .runtime
            .block_on(peer.to_ref())
            .map_err(|error| MtError::Session(error.to_string()))?
            .ok_or_else(|| MtError::Session("peer has no cached authority".into()))?;
        self.peers.insert(chat_id, reference);
        let kind = match &peer {
            Peer::User(_) => RemoteChatKind::Private,
            Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
            Peer::Channel(_) => RemoteChatKind::Channel,
        };
        let title = peer
            .name()
            .map(str::to_string)
            .unwrap_or_else(|| format!("Chat {chat_id}"));
        self.peer_objects.insert(chat_id, peer);
        Ok(ResolvedChat {
            chat_id,
            title,
            kind,
        })
    }

    /// Resolves `@username` to a peer that can be opened and written to.
    pub fn resolve_username(&mut self, username: &str) -> Result<ResolvedChat, MtError> {
        let username = username.trim().trim_start_matches('@');
        if username.is_empty() {
            return Err(MtError::Config("username is empty".into()));
        }
        let peer = self
            .runtime
            .block_on(self.client.resolve_username(username))
            .map_err(|error| MtError::Network(error.to_string()))?
            .ok_or_else(|| MtError::Config("username not found".into()))?;
        let chat_id = peer
            .id()
            .bot_api_dialog_id()
            .ok_or_else(|| MtError::Session("peer has no stable id".into()))?;
        let reference = self
            .runtime
            .block_on(peer.to_ref())
            .map_err(|error| MtError::Session(error.to_string()))?
            .ok_or_else(|| MtError::Session("peer has no cached authority".into()))?;
        self.peers.insert(chat_id, reference);
        let kind = match &peer {
            Peer::User(user) if user.is_self() => RemoteChatKind::SavedMessages,
            Peer::User(_) => RemoteChatKind::Private,
            Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
            Peer::Channel(_) => RemoteChatKind::Channel,
        };
        let title = peer.name().unwrap_or(username).to_string();
        self.peer_objects.insert(chat_id, peer);
        Ok(ResolvedChat {
            chat_id,
            title,
            kind,
        })
    }

    /// Creates a basic group with saved contacts and caches the resulting peer
    /// so a message can be sent immediately.
    ///
    /// `member_ids` are Telegram user ids from [`TelegramSession::fetch_contacts`].
    /// Duplicates and non-positive ids are ignored; the title and at least one
    /// member are required. Contacts not cached yet are refreshed once.
    pub fn create_group(
        &mut self,
        title: &str,
        member_ids: &[i64],
    ) -> Result<ResolvedChat, MtError> {
        use grammers_client::tl;

        let title = title.trim();
        if title.is_empty() {
            return Err(MtError::Config("group title is empty".into()));
        }
        let mut members = Vec::new();
        let mut seen = std::collections::BTreeSet::new();
        for member_id in member_ids {
            if *member_id > 0 && seen.insert(*member_id) {
                members.push(*member_id);
            }
        }
        if members.is_empty() {
            return Err(MtError::Config("group needs at least one member".into()));
        }
        if members
            .iter()
            .any(|member_id| !self.contact_inputs.contains_key(member_id))
        {
            // The UI loads contacts before showing the picker; refreshing here
            // keeps the Rust API usable when called on its own.
            self.fetch_contacts()?;
        }
        let mut users = Vec::with_capacity(members.len());
        for member_id in &members {
            let input = self.contact_inputs.get(member_id).cloned().ok_or_else(|| {
                MtError::Config(format!("member {member_id} is not a saved contact"))
            })?;
            users.push(input);
        }

        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::messages::CreateChat {
                users,
                title: title.to_string(),
                ttl_period: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::InvitedUsers::Users(invited) = response;
        let Some((raw_chat_id, raw_chat)) = locate_created_group(&invited.updates, title) else {
            return Err(MtError::Session(
                "created group was not returned in updates".into(),
            ));
        };
        let chat_id = -raw_chat_id;
        let reference = PeerId::chat(raw_chat_id)
            .ok_or_else(|| MtError::Session("created group has no valid id".into()))?
            .to_ambient_ref();
        self.peers.insert(chat_id, reference);
        let created_title = raw_chat
            .as_ref()
            .map(|chat| chat.title.clone())
            .filter(|value| !value.is_empty())
            .unwrap_or_else(|| title.to_string());
        if let Some(chat) = raw_chat {
            self.peer_objects.insert(
                chat_id,
                Peer::from_raw(&self.client, tl::enums::Chat::Chat(chat)),
            );
        }
        Ok(ResolvedChat {
            chat_id,
            title: created_title,
            kind: RemoteChatKind::Group,
        })
    }

    /// Creates a broadcast channel and caches the resulting peer so the owner
    /// can post immediately.
    ///
    /// Only a title is required; `about` may be empty. The channel starts
    /// without subscribers, which is how Telegram creates broadcast channels.
    pub fn create_channel(&mut self, title: &str, about: &str) -> Result<ResolvedChat, MtError> {
        use grammers_client::tl;

        let title = title.trim();
        if title.is_empty() {
            return Err(MtError::Config("channel title is empty".into()));
        }
        let updates = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::channels::CreateChannel {
                broadcast: true,
                megagroup: false,
                for_import: false,
                forum: false,
                title: title.to_string(),
                about: about.trim().to_string(),
                geo_point: None,
                address: None,
                ttl_period: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let channel = locate_created_channel(&updates, title).ok_or_else(|| {
            MtError::Session("created channel was not returned in updates".into())
        })?;
        let chat_id = -(1_000_000_000_000 + channel.id);
        let peer_id = PeerId::channel(channel.id)
            .ok_or_else(|| MtError::Session("created channel has no valid id".into()))?;
        let peer = Peer::from_raw(&self.client, tl::enums::Chat::Channel(channel.clone()));
        let reference = match channel.access_hash {
            Some(hash) => PeerRef {
                id: peer_id,
                auth: PeerAuth::from_hash(hash),
            },
            None => self
                .runtime
                .block_on(peer.to_ref())
                .map_err(|error| MtError::Network(error.to_string()))?
                .ok_or_else(|| MtError::Session("created channel has no authority".into()))?,
        };
        self.peers.insert(chat_id, reference);
        self.peer_objects.insert(chat_id, peer);
        let created_title = if channel.title.is_empty() {
            title.to_string()
        } else {
            channel.title
        };
        Ok(ResolvedChat {
            chat_id,
            title: created_title,
            kind: RemoteChatKind::Channel,
        })
    }

    /// Recent members of a group, megagroup or channel.
    ///
    /// Megagroups and channels use `channels.getParticipants` with the
    /// `ChannelParticipantsRecent` filter; basic groups read
    /// `messages.getFullChat`, whose `ChatFull.participants` carries the member
    /// list. Deleted and empty accounts are skipped.
    pub fn fetch_participants(
        &mut self,
        chat_id: i64,
        limit: u32,
    ) -> Result<Vec<RemoteParticipant>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        let limit = limit.clamp(1, 200) as usize;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::GetParticipants {
                                channel: input_channel(peer, channel_id),
                                filter:
                                    tl::enums::ChannelParticipantsFilter::ChannelParticipantsRecent,
                                offset: 0,
                                limit: limit as i32,
                                hash: 0,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::channels::ChannelParticipants::Participants(result) = response
                else {
                    return Ok(Vec::new());
                };
                let admins: std::collections::BTreeSet<i64> = result
                    .participants
                    .iter()
                    .filter(|participant| {
                        matches!(
                            participant,
                            tl::enums::ChannelParticipant::Creator(_)
                                | tl::enums::ChannelParticipant::Admin(_)
                        )
                    })
                    .filter_map(channel_participant_user_id)
                    .collect();
                let users = participant_users(result.users);
                Ok(result
                    .participants
                    .iter()
                    .filter_map(channel_participant_user_id)
                    .filter_map(|user_id| {
                        let mut participant = remote_participant(users.get(&user_id)?);
                        participant.admin = admins.contains(&user_id);
                        Some(participant)
                    })
                    .take(limit)
                    .collect())
            }
            PeerKind::Chat => {
                let raw_chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("chat has no id".into()))?;
                let response = self
                    .runtime
                    .block_on(self.client.invoke(&tl::functions::messages::GetFullChat {
                        chat_id: raw_chat_id,
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::messages::ChatFull::Full(full) = response;
                let users = participant_users(full.users);
                let participants = match full.full_chat {
                    tl::enums::ChatFull::Full(full) => match full.participants {
                        tl::enums::ChatParticipants::Participants(participants) => {
                            participants.participants
                        }
                        tl::enums::ChatParticipants::Forbidden(_) => Vec::new(),
                    },
                    // A basic-group lookup only returns `chatFull`; other
                    // variants carry counts but no member list.
                    _ => Vec::new(),
                };
                Ok(participants
                    .iter()
                    .map(tl::enums::ChatParticipant::user_id)
                    .filter_map(|user_id| users.get(&user_id))
                    .map(remote_participant)
                    .take(limit)
                    .collect())
            }
            PeerKind::User => Err(MtError::Config(
                "participants are only available for groups and channels".into(),
            )),
        }
    }

    /// Invites a public username to a group, megagroup or channel.
    ///
    /// The username is resolved to a user first; a channel or a group handle is
    /// rejected with [`MtError::Config`]. Inviting the signed-in account itself
    /// is rejected as well.
    pub fn invite_to_group(
        &mut self,
        chat_id: i64,
        username: &str,
    ) -> Result<RemoteParticipant, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let username = username.trim().trim_start_matches('@');
        if username.is_empty() {
            return Err(MtError::Config("username is empty".into()));
        }
        let resolved = self.resolve_username(username)?;
        let me = self
            .runtime
            .block_on(self.client.get_me())
            .map_err(|error| MtError::Network(error.to_string()))?;
        if me.id().bare_id() == Some(resolved.chat_id) {
            return Err(MtError::Config("cannot invite yourself".into()));
        }
        if resolved.kind != RemoteChatKind::Private {
            return Err(MtError::Config("username does not belong to a user".into()));
        }
        let user_peer = self
            .peers
            .get(&resolved.chat_id)
            .copied()
            .ok_or_else(|| MtError::Session("resolved user has no authority".into()))?;
        let input_user = tl::enums::InputUser::User(tl::types::InputUser {
            user_id: resolved.chat_id,
            access_hash: user_peer.auth.hash(),
        });
        let peer = self.peer_ref(chat_id)?;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                self.runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::InviteToChannel {
                                channel: input_channel(peer, channel_id),
                                users: vec![input_user],
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::Chat => {
                let raw_chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("chat has no id".into()))?;
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::messages::AddChatUser {
                        chat_id: raw_chat_id,
                        user_id: input_user,
                        fwd_limit: 0,
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::User => {
                return Err(MtError::Config(
                    "can only invite to groups and channels".into(),
                ))
            }
        }
        let participant = self
            .peer_objects
            .get(&resolved.chat_id)
            .and_then(|peer| match peer {
                Peer::User(user) => remote_participant_from_peer(&user.raw),
                _ => None,
            })
            .unwrap_or_else(|| RemoteParticipant {
                user_id: resolved.chat_id,
                name: resolved.title,
                username: Some(username.to_string()),
                bot: false,
                admin: false,
            });
        Ok(participant)
    }

    /// Leaves a group or channel and drops its cached peer.
    pub fn leave_chat(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::channels::LeaveChannel {
                        channel: input_channel(peer, channel_id),
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::Chat => {
                let raw_chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("chat has no id".into()))?;
                self.runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::messages::DeleteChatUser {
                                revoke_history: false,
                                chat_id: raw_chat_id,
                                // `inputUserSelf`: the server resolves the signed-in
                                // account without exposing its access hash here.
                                user_id: tl::enums::InputUser::UserSelf,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::User => {
                return Err(MtError::Config("can only leave groups and channels".into()))
            }
        }
        self.peers.remove(&chat_id);
        self.peer_objects.remove(&chat_id);
        Ok(())
    }

    /// Removes a member from a group, megagroup or channel.
    ///
    /// The account needs the "ban users" right; the server rejects the call
    /// otherwise and the error reaches the caller unchanged.
    pub fn kick_participant(&mut self, chat_id: i64, user_id: i64) -> Result<(), MtError> {
        let chat = self.peer_ref(chat_id)?;
        let user = self.peer_ref(user_id)?;
        self.runtime
            .block_on(self.client.kick_participant(chat, user))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Grants or revokes a standard moderator role.
    ///
    /// Promotion grants change-info, delete-messages, ban-users, invite-users
    /// and pin-messages; demotion clears every right, which turns the user back
    /// into a regular member.
    pub fn set_admin(&mut self, chat_id: i64, user_id: i64, admin: bool) -> Result<(), MtError> {
        let chat = self.peer_ref(chat_id)?;
        let user = self.peer_ref(user_id)?;
        let result = if admin {
            self.runtime.block_on(
                self.client
                    .set_admin_rights(chat, user)
                    .change_info(true)
                    .delete_messages(true)
                    .ban_users(true)
                    .invite_users(true)
                    .pin_messages(true),
            )
        } else {
            self.runtime
                .block_on(self.client.set_admin_rights(chat, user))
        };
        result.map_err(|error| MtError::Network(error.to_string()))
    }

    /// Renames a group or channel. Basic groups use `messages.editChatTitle`,
    /// megagroups and channels use `channels.editTitle`.
    pub fn edit_chat_title(&mut self, chat_id: i64, title: &str) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let title = title.trim();
        if title.is_empty() {
            return Err(MtError::Config("title cannot be empty".into()));
        }
        let peer = self.peer_ref(chat_id)?;
        let raw_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("chat has no id".into()))?;
        match peer.id.kind() {
            PeerKind::Channel => self
                .runtime
                .block_on(self.client.invoke(&tl::functions::channels::EditTitle {
                    channel: input_channel(peer, raw_id),
                    title: title.to_string(),
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string())),
            PeerKind::Chat => self
                .runtime
                .block_on(self.client.invoke(&tl::functions::messages::EditChatTitle {
                    chat_id: raw_id,
                    title: title.to_string(),
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string())),
            PeerKind::User => Err(MtError::Config(
                "only groups and channels have titles".into(),
            )),
        }
    }

    /// Sets the slow-mode interval of a megagroup or channel, in seconds
    /// (`0` turns it off). Basic groups reject the call.
    pub fn set_slow_mode(&mut self, chat_id: i64, seconds: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::Channel {
            return Err(MtError::Config(
                "slow mode is only available in megagroups and channels".into(),
            ));
        }
        let channel_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("channel has no id".into()))?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::channels::ToggleSlowMode {
                        channel: input_channel(peer, channel_id),
                        seconds: seconds.clamp(0, 86_400) as i32,
                    }),
            )
            .map(drop)
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Returns the primary invite link for a group or channel, creating one on
    /// the server if the chat has none yet.
    pub fn export_invite_link(&mut self, chat_id: i64) -> Result<String, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::ExportChatInvite {
                        legacy_revoke_permanent: false,
                        request_needed: false,
                        peer: peer.into(),
                        expire_date: None,
                        usage_limit: None,
                        title: None,
                        subscription_pricing: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        match response {
            tl::enums::ExportedChatInvite::ChatInviteExported(invite) => Ok(invite.link),
            tl::enums::ExportedChatInvite::ChatInvitePublicJoinRequests => {
                Err(MtError::Config("chat only accepts join requests".into()))
            }
        }
    }

    /// Updates the signed-in account's name and bio.
    pub fn update_profile(
        &mut self,
        first_name: &str,
        last_name: &str,
        about: &str,
    ) -> Result<(), MtError> {
        use grammers_client::tl;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::UpdateProfile {
                first_name: Some(first_name.trim().to_string()).filter(|value| !value.is_empty()),
                last_name: Some(last_name.trim().to_string()).filter(|value| !value.is_empty()),
                about: Some(about.trim().to_string()).filter(|value| !value.is_empty()),
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Identity of the signed-in account (name, username, phone).
    pub fn fetch_self_profile(&mut self) -> Result<RemoteSelfProfile, MtError> {
        let user = self
            .runtime
            .block_on(self.client.get_me())
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(RemoteSelfProfile {
            id: user.id().bot_api_dialog_id().unwrap_or(0),
            name: user.full_name(),
            username: user.username().map(str::to_string),
            phone: user.phone().map(str::to_string),
            premium: match &user.raw {
                grammers_client::tl::enums::User::User(raw) => raw.premium,
                grammers_client::tl::enums::User::Empty(_) => false,
            },
        })
    }

    /// Full profile of another account. Only user peers have one: asking for a
    /// group or channel returns `MtError::Config` so the caller can keep the
    /// generic chat-info screen.
    pub fn fetch_user_profile(&mut self, chat_id: i64) -> Result<RemoteUserProfile, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::User {
            return Err(MtError::Config("not a user profile".into()));
        }
        let user_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Config("not a user profile".into()))?;
        // `InputUser` needs the user's own access hash; `PeerRef` carries the
        // one resolved for this chat, including contacts (ambient authority).
        let input = tl::enums::InputUser::User(tl::types::InputUser {
            user_id,
            access_hash: peer.auth.hash(),
        });
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::users::GetFullUser { id: input.clone() }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::users::UserFull::Full(full) = response;
        let tl::enums::UserFull::Full(full_user) = &full.full_user;
        let about = full_user.about.clone().unwrap_or_default();
        let mut user = full.users.iter().find_map(|user| match user {
            tl::enums::User::User(user) if user.id == user_id => Some(user.clone()),
            _ => None,
        });
        // `users.getFullUser` usually carries the user object, but min/empty
        // entries have no name or flags, and an account without a bio has no
        // `about`. A cheap `users.getUsers` fills in whichever part is missing.
        if user.is_none() || about.is_empty() {
            let users = self
                .runtime
                .block_on(
                    self.client
                        .invoke(&tl::functions::users::GetUsers { id: vec![input] }),
                )
                .map_err(|error| MtError::Network(error.to_string()))?;
            if let Some(found) = users.into_iter().find_map(|user| match user {
                tl::enums::User::User(user) if user.id == user_id => Some(user),
                _ => None,
            }) {
                user = Some(found);
            }
        }
        let user =
            user.ok_or_else(|| MtError::Session(format!("user {user_id} has no profile")))?;
        // Keep the resolved peer object so `download_chat_avatar` can fetch the
        // photo without another resolve round-trip.
        self.peer_objects.insert(
            chat_id,
            Peer::User(grammers_client::peer::User::from_raw(
                &self.client,
                tl::enums::User::User(user.clone()),
            )),
        );
        let first = user.first_name.clone().unwrap_or_default();
        let last = user.last_name.clone().unwrap_or_default();
        let name = format!("{first} {last}").trim().to_string();
        Ok(RemoteUserProfile {
            user_id,
            name: if name.is_empty() {
                format!("User {user_id}")
            } else {
                name
            },
            username: user.username.clone(),
            phone: user.phone.clone(),
            bio: about,
            premium: user.premium,
            blocked: full_user.blocked,
            is_contact: user.contact,
            presence: remote_presence(user.status.as_ref()),
        })
    }

    /// Recent stickers of the account, with cached send information.
    pub fn fetch_recent_stickers(&mut self) -> Result<Vec<RemoteSticker>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetRecentStickers {
                        attached: false,
                        hash: 0,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::RecentStickers::Stickers(recent) = response else {
            return Ok(Vec::new());
        };
        let mut result = Vec::new();
        for document in recent.stickers {
            let tl::enums::Document::Document(document) = document else {
                continue;
            };
            let emoji = document
                .attributes
                .iter()
                .find_map(|attribute| match attribute {
                    tl::enums::DocumentAttribute::Sticker(sticker) => Some(sticker.alt.clone()),
                    _ => None,
                })
                .unwrap_or_else(|| "\u{1F642}".to_string());
            let animated = document
                .attributes
                .iter()
                .any(|attribute| matches!(attribute, tl::enums::DocumentAttribute::Animated));
            let mime_type = document.mime_type.clone();
            let input = tl::enums::InputDocument::Document(tl::types::InputDocument {
                id: document.id,
                access_hash: document.access_hash,
                file_reference: document.file_reference.clone(),
            });
            let thumbs = grammers_client::media::Document {
                raw: tl::types::MessageMediaDocument {
                    nopremium: false,
                    spoiler: false,
                    video: false,
                    round: false,
                    voice: false,
                    document: Some(tl::enums::Document::Document(document.clone())),
                    alt_documents: None,
                    video_cover: None,
                    video_timestamp: None,
                    ttl_seconds: None,
                },
            }
            .thumbs();
            self.stickers
                .insert(document.id, StickerEntry { input, thumbs });
            result.push(RemoteSticker {
                id: document.id,
                emoji,
                mime_type,
                animated,
            });
        }
        Ok(result)
    }

    /// Downloads a static preview of a recent sticker.
    pub fn download_sticker_thumb(
        &mut self,
        sticker_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        let thumb = {
            let entry = self
                .stickers
                .get(&sticker_id)
                .ok_or_else(|| MtError::Config("sticker is not loaded".into()))?;
            entry
                .thumbs
                .iter()
                .rev()
                .find(|thumb| thumb.size() > 0)
                .cloned()
                .ok_or_else(|| MtError::Config("sticker has no preview".into()))?
        };
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&thumb, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// Sends a sticker that was previously loaded by [`Self::fetch_recent_stickers`].
    pub fn send_sticker(
        &mut self,
        chat_id: i64,
        sticker_id: i64,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::tl;
        let input = self
            .stickers
            .get(&sticker_id)
            .map(|entry| entry.input.clone())
            .ok_or_else(|| MtError::Config("sticker is not loaded".into()))?;
        let peer = self.peer_ref(chat_id)?;
        let media = tl::enums::InputMedia::Document(tl::types::InputMediaDocument {
            spoiler: false,
            id: input,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
            query: None,
        });
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Publishes a photo or video story to the account's own profile. Privacy is
    /// `allow all` and the story expires after 24 hours, matching the app's UI.
    pub fn send_story(
        &mut self,
        path: &std::path::Path,
        is_video: bool,
        caption: &str,
        duration_secs: u32,
        width: u32,
        height: u32,
    ) -> Result<(), MtError> {
        use grammers_client::media::InputVideo;
        use grammers_client::tl;
        let uploaded = self.upload(path)?;
        let media = if is_video {
            let video = InputVideo::new(uploaded)
                .size(
                    width.min(i32::MAX as u32) as i32,
                    height.min(i32::MAX as u32) as i32,
                )
                .duration(std::time::Duration::from_secs(u64::from(
                    duration_secs.max(1),
                )))
                .mime_type("video/mp4");
            let media: tl::enums::InputMedia = video.into();
            media
        } else {
            tl::enums::InputMedia::UploadedPhoto(tl::types::InputMediaUploadedPhoto {
                spoiler: false,
                live_photo: false,
                file: uploaded.raw,
                stickers: None,
                ttl_seconds: None,
                video: None,
            })
        };
        let random_id: i64 = rand::random();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::stories::SendStory {
                pinned: false,
                noforwards: false,
                fwd_modified: false,
                peer: tl::enums::InputPeer::PeerSelf,
                media,
                media_areas: None,
                caption: Some(caption.trim().to_string()).filter(|text| !text.is_empty()),
                entities: None,
                privacy_rules: vec![tl::enums::InputPrivacyRule::InputPrivacyValueAllowAll],
                random_id,
                period: Some(86_400),
                fwd_from_id: None,
                fwd_from_story: None,
                albums: None,
                music: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Active stories of every peer the account follows, oldest item first.
    pub fn fetch_stories(&mut self) -> Result<Vec<RemoteStoryPeer>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::stories::GetAllStories {
                next: false,
                hidden: false,
                state: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::stories::AllStories::Stories(all) = response else {
            return Ok(Vec::new());
        };
        let mut names: std::collections::HashMap<i64, String> = std::collections::HashMap::new();
        for user in &all.users {
            if let tl::enums::User::User(user) = user {
                let first = user.first_name.clone().unwrap_or_default();
                let last = user.last_name.clone().unwrap_or_default();
                let name = format!("{first} {last}");
                let name = name.trim();
                if !name.is_empty() {
                    names.insert(user.id, name.to_string());
                }
            }
        }
        for chat in &all.chats {
            match chat {
                tl::enums::Chat::Chat(chat) => {
                    names.insert(-chat.id, chat.title.clone());
                }
                tl::enums::Chat::Channel(channel) => {
                    names.insert(-(1_000_000_000_000 + channel.id), channel.title.clone());
                }
                _ => {}
            }
        }
        let mut result = Vec::new();
        for peer in all.peer_stories {
            let tl::enums::PeerStories::Stories(peer) = peer;
            let peer_id = match &peer.peer {
                tl::enums::Peer::User(user) => user.user_id,
                tl::enums::Peer::Chat(chat) => -chat.chat_id,
                tl::enums::Peer::Channel(channel) => -(1_000_000_000_000 + channel.channel_id),
            };
            let max_read_id = i64::from(peer.max_read_id.unwrap_or(0));
            let mut stories = Vec::new();
            for item in peer.stories {
                let tl::enums::StoryItem::Item(item) = item else {
                    continue;
                };
                let (media, _) = story_media(&item.media);
                stories.push(RemoteStory {
                    id: i64::from(item.id),
                    peer_id,
                    date: i64::from(item.date),
                    expires: i64::from(item.expire_date),
                    caption: item.caption.clone().unwrap_or_default(),
                    viewed: i64::from(item.id) <= max_read_id,
                    sent_reaction: item.sent_reaction.as_ref().and_then(
                        |reaction| match reaction {
                            grammers_client::tl::enums::Reaction::Emoji(emoji) => {
                                Some(emoji.emoticon.clone())
                            }
                            _ => None,
                        },
                    ),
                    media,
                });
            }
            if !stories.is_empty() {
                result.push(RemoteStoryPeer {
                    peer_id,
                    name: names.get(&peer_id).cloned().unwrap_or_default(),
                    max_read_id,
                    stories,
                });
            }
        }
        Ok(result)
    }

    /// Downloads the full media of one story into `destination`.
    pub fn download_story_media(
        &mut self,
        peer_id: i64,
        story_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::stories::GetStoriesById {
                peer: input,
                id: vec![story_id.clamp(1, i32::MAX as i64) as i32],
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::stories::Stories::Stories(stories) = response;
        let media = stories
            .stories
            .into_iter()
            .find_map(|item| {
                let tl::enums::StoryItem::Item(item) = item else {
                    return None;
                };
                story_media(&item.media).1
            })
            .ok_or_else(|| MtError::Config("story has no downloadable media".into()))?;
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&media, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// Sets or clears the account's reaction to a story.
    pub fn react_to_story(
        &mut self,
        peer_id: i64,
        story_id: i64,
        emoticon: Option<&str>,
    ) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let reaction = match emoticon {
            Some(emoticon) => tl::enums::Reaction::Emoji(tl::types::ReactionEmoji {
                emoticon: emoticon.to_string(),
            }),
            None => tl::enums::Reaction::Empty,
        };
        self.runtime
            .block_on(self.client.invoke(&tl::functions::stories::SendReaction {
                add_to_recent: true,
                peer: input,
                story_id: story_id.clamp(1, i32::MAX as i64) as i32,
                reaction,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Marks stories up to `max_id` as read on the server. The Ghost policy is
    /// applied by the FFI facade before this is called.
    pub fn read_stories(&mut self, peer_id: i64, max_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::stories::ReadStories {
                peer: input,
                max_id: max_id.clamp(1, i32::MAX as i64) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Viewers of a story with the reaction each one left. Blocked accounts are
    /// filtered out client-side, matching what Telegram shows.
    pub fn story_viewers(
        &mut self,
        peer_id: i64,
        story_id: i64,
        limit: u32,
    ) -> Result<Vec<RemoteStoryViewer>, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let limit = limit.clamp(1, 100) as i32;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::stories::GetStoryViewsList {
                        just_contacts: false,
                        reactions_first: false,
                        forwards_first: false,
                        peer: peer.into(),
                        q: None,
                        id: story_id.clamp(1, i32::MAX as i64) as i32,
                        offset: String::new(),
                        limit,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::stories::StoryViewsList::List(list) = response;
        let users = participant_users(list.users);
        Ok(list
            .views
            .into_iter()
            .filter_map(|entry| match entry {
                tl::enums::StoryView::View(view) => {
                    if view.blocked || view.blocked_my_stories_from {
                        return None;
                    }
                    let participant = remote_participant(users.get(&view.user_id)?);
                    Some(RemoteStoryViewer {
                        user_id: view.user_id,
                        name: participant.name,
                        username: participant.username,
                        date: i64::from(view.date),
                        reaction: match view.reaction {
                            Some(tl::enums::Reaction::Emoji(reaction)) => Some(reaction.emoticon),
                            _ => None,
                        },
                    })
                }
                _ => None,
            })
            .collect())
    }

    /// Translates one message through Telegram's server-side translator.
    pub fn translate_message(
        &mut self,
        chat_id: i64,
        message_id: i64,
        to_lang: &str,
    ) -> Result<String, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::messages::TranslateText {
                peer: Some(input_peer),
                id: Some(vec![message_id.clamp(1, i32::MAX as i64) as i32]),
                text: None,
                to_lang: to_lang.to_string(),
                tone: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::TranslatedText::TranslateResult(result) = response;
        let mut translated = String::new();
        for part in result.result {
            let tl::enums::TextWithEntities::Entities(text) = part;
            if !translated.is_empty() {
                translated.push('\n');
            }
            translated.push_str(&text.text);
        }
        Ok(translated)
    }

    /// Server-wide message search across all chats.
    pub fn search_global(
        &mut self,
        query: &str,
        limit: usize,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let mut iter = self
            .client
            .search_all_messages()
            .query(query)
            .limit(limit.clamp(1, 100));
        let mut result = Vec::new();
        while result.len() < limit {
            let next = self
                .runtime
                .block_on(iter.next())
                .map_err(|error| MtError::Network(error.to_string()))?;
            let Some(message) = next else { break };
            if let Some(remote) = remote_message(&message) {
                result.push(remote);
            }
        }
        Ok(result)
    }

    /// Server-side text search inside one chat, newest first.
    pub fn search_messages(
        &mut self,
        chat_id: i64,
        query: &str,
        limit: usize,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let mut iter = self
            .client
            .search_messages(peer)
            .query(query)
            .limit(limit.clamp(1, 100));
        let mut result = Vec::new();
        while result.len() < limit {
            let next = self
                .runtime
                .block_on(iter.next())
                .map_err(|error| MtError::Network(error.to_string()))?;
            let Some(message) = next else { break };
            if let Some(remote) = remote_message(&message) {
                result.push(remote);
            }
        }
        Ok(result)
    }

    /// Search restricted to one media kind; `query` filters captions/names.
    pub fn search_media(
        &mut self,
        chat_id: i64,
        kind: &str,
        query: &str,
        limit: usize,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        use grammers_client::tl;

        let filter = match kind {
            "photo" => tl::enums::MessagesFilter::InputMessagesFilterPhotos,
            "video" => tl::enums::MessagesFilter::InputMessagesFilterVideo,
            "photo_video" => tl::enums::MessagesFilter::InputMessagesFilterPhotoVideo,
            "file" => tl::enums::MessagesFilter::InputMessagesFilterDocument,
            "link" => tl::enums::MessagesFilter::InputMessagesFilterUrl,
            "voice" => tl::enums::MessagesFilter::InputMessagesFilterVoice,
            "music" => tl::enums::MessagesFilter::InputMessagesFilterMusic,
            other => return Err(MtError::Config(format!("unknown media filter {other:?}"))),
        };
        let peer = self.peer_ref(chat_id)?;
        let mut iter = self
            .client
            .search_messages(peer)
            .query(query)
            .filter(filter)
            .limit(limit.clamp(1, 100));
        let mut result = Vec::new();
        while result.len() < limit {
            let next = self
                .runtime
                .block_on(iter.next())
                .map_err(|error| MtError::Network(error.to_string()))?;
            let Some(message) = next else { break };
            if let Some(remote) = remote_message(&message) {
                result.push(remote);
            }
        }
        Ok(result)
    }

    /// Pins or unpins one message in a chat.
    pub fn set_message_pinned(
        &mut self,
        chat_id: i64,
        message_id: i64,
        pinned: bool,
    ) -> Result<(), MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        let result = if pinned {
            self.runtime.block_on(self.client.pin_message(peer, id))
        } else {
            self.runtime.block_on(self.client.unpin_message(peer, id))
        };
        result.map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// The currently pinned message of a chat, if any.
    pub fn pinned_message(&mut self, chat_id: i64) -> Result<Option<RemoteMessage>, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(self.client.get_pinned_message(peer))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(message.and_then(|message| remote_message(&message)))
    }

    /// Sends a one-shot typing action. The Ghost policy is applied by the FFI
    /// facade before this method is called.
    /// Presses an inline keyboard button on a bot message. The bot responds
    /// with a toast/alert text, a URL to open, or nothing at all.
    pub fn press_callback(
        &mut self,
        chat_id: i64,
        message_id: i64,
        data: &[u8],
    ) -> Result<BotCallbackAnswer, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let answer = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetBotCallbackAnswer {
                        game: false,
                        peer: peer.into(),
                        msg_id: message_id as i32,
                        data: Some(data.to_vec()),
                        password: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::BotCallbackAnswer::Answer(answer) = answer;
        Ok(BotCallbackAnswer {
            message: answer.message,
            url: answer.url,
            alert: answer.alert,
        })
    }

    pub fn set_typing(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl::enums::SendMessageAction;
        let peer = self.peer_ref(chat_id)?;
        self.runtime
            .block_on(
                self.client
                    .action(peer)
                    .oneshot(SendMessageAction::SendMessageTypingAction),
            )
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Publishes the account's online/offline state to Telegram.
    pub fn set_online(&mut self, online: bool) -> Result<(), MtError> {
        use grammers_client::tl;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::UpdateStatus { offline: !online }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Sends a text message scheduled for `send_at` (unix seconds). Telegram
    /// returns the stored scheduled message; it is not delivered until then.
    pub fn send_text_scheduled(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
        send_at: i64,
    ) -> Result<RemoteMessage, MtError> {
        use std::time::{Duration, UNIX_EPOCH};
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let now = std::time::SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|elapsed| elapsed.as_secs() as i64)
            .unwrap_or(0);
        if send_at <= now + 5 {
            return Err(MtError::Config(
                "scheduled time must be in the future".into(),
            ));
        }
        let when = UNIX_EPOCH + Duration::from_secs(send_at.min(i32::MAX as i64) as u64);
        let peer = self.peer_ref(chat_id)?;
        let input = InputMessage::new()
            .text(text)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .schedule_date(Some(when));
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Lists the messages scheduled in a chat, soonest first. Uses the raw
    /// `messages.getScheduledHistory` call because grammers has no high-level
    /// iterator for the scheduled folder.
    pub fn fetch_scheduled(&mut self, chat_id: i64) -> Result<Vec<RemoteMessage>, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetScheduledHistory {
                        peer: input_peer,
                        hash: 0,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let messages = match response {
            tl::enums::messages::Messages::Messages(list) => list.messages,
            tl::enums::messages::Messages::Slice(list) => list.messages,
            tl::enums::messages::Messages::ChannelMessages(list) => list.messages,
            tl::enums::messages::Messages::NotModified(_) => Vec::new(),
        };
        let mut result = messages
            .iter()
            .filter_map(|message| raw_remote_message(message, chat_id))
            .collect::<Vec<_>>();
        result.sort_by_key(|message| message.sent_at);
        Ok(result)
    }

    /// Cancels scheduled messages in a chat by their server-side ids.
    pub fn delete_scheduled(&mut self, chat_id: i64, ids: &[i64]) -> Result<(), MtError> {
        use grammers_client::tl;
        if ids.is_empty() {
            return Ok(());
        }
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let ids = ids
            .iter()
            .map(|id| (*id).clamp(1, i32::MAX as i64) as i32)
            .collect();
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::DeleteScheduledMessages {
                        peer: input_peer,
                        id: ids,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Mutes or unmutes a dialog on the server ("forever" when muting).
    pub fn set_muted(&mut self, chat_id: i64, muted: bool) -> Result<(), MtError> {
        self.set_mute_until(chat_id, if muted { Some(i32::MAX as i64) } else { None })
    }

    /// Mutes a chat until `until` (unix seconds); `None` unmutes it. Telegram
    /// stores one absolute timestamp, so "8 hours" is `now + 28800`.
    pub fn set_mute_until(&mut self, chat_id: i64, until: Option<i64>) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let mute_until = until
            .map(|value| value.clamp(0, i32::MAX as i64) as i32)
            .unwrap_or(0);
        let settings =
            tl::enums::InputPeerNotifySettings::Settings(tl::types::InputPeerNotifySettings {
                show_previews: None,
                silent: None,
                mute_until: Some(mute_until),
                sound: None,
                stories_muted: None,
                stories_hide_sender: None,
                stories_sound: None,
            });
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::UpdateNotifySettings {
                        peer: tl::enums::InputNotifyPeer::Peer(tl::types::InputNotifyPeer {
                            peer: input_peer,
                        }),
                        settings,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    fn upload(
        &mut self,
        path: &std::path::Path,
    ) -> Result<grammers_client::media::Uploaded, MtError> {
        if !path.is_file() {
            return Err(MtError::Config(format!(
                "file does not exist: {}",
                path.display()
            )));
        }
        self.runtime
            .block_on(self.client.upload_file(path))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Deletes one message for the current account. Chat history is local-only
    /// for participants who did not request deletion.
    pub fn delete_message(&mut self, chat_id: i64, message_id: i64) -> Result<(), MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.min(i32::MAX as i64).max(1) as i32;
        self.runtime
            .block_on(self.client.delete_messages(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Downloads the media attached to one message into `destination`. The
    /// caller owns the path (app-private cache) and file type.
    pub fn download_media(
        &mut self,
        chat_id: i64,
        message_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        let media = self.message_media(chat_id, message_id)?;
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&media, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// Downloads the chat's profile photo (the big variant) to `destination`.
    /// Returns `false` when the peer has no photo, so the UI keeps its initials
    /// avatar instead of creating an empty file.
    pub fn download_chat_avatar(
        &mut self,
        chat_id: i64,
        destination: &std::path::Path,
    ) -> Result<bool, MtError> {
        let peer = self
            .peer_objects
            .get(&chat_id)
            .cloned()
            .ok_or(MtError::UnknownChat(chat_id))?;
        let photo = self
            .runtime
            .block_on(peer.photo(true))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let Some(photo) = photo else {
            return Ok(false);
        };
        if let Some(parent) = destination.parent() {
            std::fs::create_dir_all(parent).map_err(|error| MtError::Session(error.to_string()))?;
        }
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&photo, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(true)
    }

    /// Downloads the largest thumbnail no wider than `max_width` pixels. Photos
    /// and video/sticker documents both expose thumbnails, so list rendering
    /// never needs the full file.
    pub fn download_thumbnail(
        &mut self,
        chat_id: i64,
        message_id: i64,
        destination: &std::path::Path,
        max_width: u32,
    ) -> Result<u64, MtError> {
        let media = self.message_media(chat_id, message_id)?;
        let thumbs = match &media {
            Media::Photo(photo) => photo.thumbs(),
            Media::Document(document) => document.thumbs(),
            Media::Sticker(sticker) => sticker.document.thumbs(),
            _ => Vec::new(),
        };
        // Document thumbnails (videos, stickers, GIFs) often carry `size = 0`
        // even though the bytes are downloadable, so only unusable variants are
        // filtered out here. Candidates are then tried largest-first: a video
        // thumb that fails must not hide the next one.
        let mut candidates: Vec<_> = thumbs
            .into_iter()
            .filter(|thumb| {
                !matches!(
                    thumb,
                    grammers_client::media::PhotoSize::Empty(_)
                        | grammers_client::media::PhotoSize::Path(_)
                )
            })
            .collect();
        candidates.sort_by_key(|thumb| {
            let width = thumb_width(thumb).unwrap_or(0);
            (width < max_width, width.abs_diff(max_width))
        });
        if candidates.is_empty() {
            return Err(MtError::Config("media has no thumbnail".into()));
        }
        let mut last_error = None;
        for thumb in candidates {
            if destination.exists() {
                if let Err(error) = std::fs::remove_file(destination) {
                    last_error = Some(error.to_string());
                    continue;
                }
            }
            match self
                .runtime
                .block_on(self.client.download_media(&thumb, destination))
            {
                Ok(()) => match file_size(destination) {
                    Ok(size) if size > 0 => return Ok(size),
                    Ok(_) => last_error = Some("empty thumbnail".into()),
                    Err(error) => last_error = Some(error.to_string()),
                },
                Err(error) => last_error = Some(error.to_string()),
            }
        }
        Err(MtError::Network(
            last_error.unwrap_or_else(|| "thumbnail download failed".into()),
        ))
    }

    fn message_media(&mut self, chat_id: i64, message_id: i64) -> Result<Media, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.min(i32::MAX as i64).max(1) as i32;
        let messages = self
            .runtime
            .block_on(self.client.get_messages_by_id(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let message = messages
            .into_iter()
            .flatten()
            .next()
            .ok_or_else(|| MtError::Session(format!("message {message_id} not found")))?;
        message
            .media()
            .ok_or_else(|| MtError::Config("message has no media".into()))
    }

    /// Marks the dialog as read on the server. The caller must already have
    /// checked the Ghost policy; this method performs no policy decisions.
    pub fn mark_read(&mut self, chat_id: i64) -> Result<(), MtError> {
        let peer = self.peer_ref(chat_id)?;
        self.runtime
            .block_on(self.client.mark_as_read(peer))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    fn peer_ref(&mut self, chat_id: i64) -> Result<PeerRef, MtError> {
        if let Some(peer) = self.peers.get(&chat_id) {
            return Ok(*peer);
        }
        let id = PeerId::from_bot_api_dialog_id(chat_id).ok_or(MtError::UnknownChat(chat_id))?;
        let peer = self
            .runtime
            .block_on(self.client.resolve_peer(id.to_ambient_ref()))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let reference = self
            .runtime
            .block_on(peer.to_ref())
            .map_err(|error| MtError::Network(error.to_string()))?
            .ok_or_else(|| MtError::Session("peer has no cached authority".into()))?;
        self.peers.insert(chat_id, reference);
        Ok(reference)
    }
}

impl Drop for TelegramSession {
    fn drop(&mut self) {
        self._pool.abort();
        self._updates.abort();
    }
}

/// Classifies a dialog for folder rules: `(is_bot, is_contact, is_group,
/// is_broadcast)`.
fn dialog_flags(dialog: &grammers_client::peer::Dialog) -> (bool, bool, bool, bool) {
    use grammers_client::tl;
    match dialog.peer() {
        Peer::User(user) => {
            let (bot, contact) = match &user.raw {
                tl::enums::User::User(raw) => (raw.bot, raw.contact),
                tl::enums::User::Empty(_) => (false, false),
            };
            (bot, contact, false, false)
        }
        Peer::Group(_) | Peer::Community(_) => (false, false, true, false),
        Peer::Channel(channel) => (false, false, channel.raw.megagroup, channel.raw.broadcast),
    }
}

/// Maps an MTProto peer to the Bot API dialog id.
fn raw_peer_id(peer: &grammers_client::tl::enums::Peer) -> Option<i64> {
    use grammers_client::tl::enums::Peer as RawPeer;
    match peer {
        RawPeer::User(peer) => Some(peer.user_id),
        RawPeer::Chat(peer) => Some(-peer.chat_id),
        RawPeer::Channel(peer) => Some(-(1_000_000_000_000 + peer.channel_id)),
    }
}

/// Maps a folder peer reference to the Bot API dialog id used everywhere else.
fn input_peer_dialog_id(peer: &grammers_client::tl::enums::InputPeer) -> Option<i64> {
    use grammers_client::tl::enums::InputPeer;
    match peer {
        InputPeer::User(user) => Some(user.user_id),
        InputPeer::Chat(chat) => Some(-chat.chat_id),
        InputPeer::Channel(channel) => Some(-(1_000_000_000_000 + channel.channel_id)),
        _ => None,
    }
}

/// Builds the `InputChannel` used by `channels.*` methods from a cached peer.
fn input_channel(peer: PeerRef, channel_id: i64) -> grammers_client::tl::enums::InputChannel {
    use grammers_client::tl;
    tl::enums::InputChannel::Channel(tl::types::InputChannel {
        channel_id,
        access_hash: peer.auth.hash(),
    })
}

/// Indexes a participant response's users by id, dropping deleted accounts.
fn participant_users(
    users: Vec<grammers_client::tl::enums::User>,
) -> BTreeMap<i64, grammers_client::tl::types::User> {
    use grammers_client::tl;
    users
        .into_iter()
        .filter_map(|user| match user {
            tl::enums::User::User(user) if !user.deleted => Some((user.id, user)),
            _ => None,
        })
        .collect()
}

/// The bare user id carried by a `channels.channelParticipants` entry.
fn channel_participant_user_id(
    participant: &grammers_client::tl::enums::ChannelParticipant,
) -> Option<i64> {
    use grammers_client::tl;
    match participant {
        tl::enums::ChannelParticipant::Participant(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::ParticipantSelf(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::Creator(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::Admin(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::Banned(participant) => match &participant.peer {
            tl::enums::Peer::User(user) => Some(user.user_id),
            _ => None,
        },
        tl::enums::ChannelParticipant::Left(participant) => match &participant.peer {
            tl::enums::Peer::User(user) => Some(user.user_id),
            _ => None,
        },
    }
}

/// Maps a raw user into the membership record shown by the member list.
fn remote_participant(user: &grammers_client::tl::types::User) -> RemoteParticipant {
    let first = user.first_name.clone().unwrap_or_default();
    let last = user.last_name.clone().unwrap_or_default();
    let name = format!("{first} {last}").trim().to_string();
    RemoteParticipant {
        user_id: user.id,
        name: if name.is_empty() {
            format!("User {}", user.id)
        } else {
            name
        },
        username: user.username.clone(),
        bot: user.bot,
        admin: false,
    }
}

/// Same mapping for an enum raw user, skipping empty accounts.
fn remote_participant_from_peer(
    user: &grammers_client::tl::enums::User,
) -> Option<RemoteParticipant> {
    use grammers_client::tl;
    match user {
        tl::enums::User::User(user) if !user.deleted => Some(remote_participant(user)),
        _ => None,
    }
}

fn raw_dialog_flags(dialog: &grammers_client::peer::Dialog) -> (u32, bool) {
    use grammers_client::tl;
    match &dialog.raw {
        tl::enums::Dialog::Dialog(value) => (value.unread_count.max(0) as u32, value.pinned),
        tl::enums::Dialog::Folder(value) => (0, value.pinned),
        tl::enums::Dialog::Community(_) => (0, false),
    }
}

/// True when the dialog's notification settings silence it right now.
///
/// `mute_until` is unix seconds; zero means "not muted". Comparing against the
/// local clock is intentional: Telegram does not resend the dialog when a mute
/// expires.
fn raw_dialog_muted(dialog: &grammers_client::peer::Dialog, now_secs: i64) -> bool {
    use grammers_client::tl;
    let settings = match &dialog.raw {
        tl::enums::Dialog::Dialog(value) => &value.notify_settings,
        tl::enums::Dialog::Folder(_) | tl::enums::Dialog::Community(_) => return false,
    };
    match settings {
        tl::enums::PeerNotifySettings::Settings(settings) => settings
            .mute_until
            .is_some_and(|until| i64::from(until) > now_secs),
    }
}

/// Update list and sibling chat objects carried by a full `updates` container.
fn updates_payload(
    updates: &grammers_client::tl::enums::Updates,
) -> Option<(
    &[grammers_client::tl::enums::Update],
    &[grammers_client::tl::enums::Chat],
)> {
    use grammers_client::tl::enums::Updates;
    match updates {
        Updates::Updates(value) => Some((&value.updates, &value.chats)),
        Updates::Combined(value) => Some((&value.updates, &value.chats)),
        _ => None,
    }
}

/// Validates album inputs before any upload starts, so a rejected request
/// costs no bandwidth.
fn validate_album(paths: &[PathBuf]) -> Result<(), MtError> {
    if !(2..=10).contains(&paths.len()) {
        return Err(MtError::Config(
            "an album needs between 2 and 10 photos".into(),
        ));
    }
    Ok(())
}

/// Maps the message updates returned by `messages.sendMultiMedia`.
///
/// Private chats and small groups answer with `updateNewMessage`; channels and
/// megagroups use `updateNewChannelMessage`. Both carry the full message, so no
/// follow-up `getMessages` round trip is needed.
fn album_messages(
    updates: &grammers_client::tl::enums::Updates,
    chat_id: i64,
) -> Vec<RemoteMessage> {
    use grammers_client::tl;
    let Some((updates, _)) = updates_payload(updates) else {
        return Vec::new();
    };
    updates
        .iter()
        .filter_map(|update| match update {
            tl::enums::Update::NewMessage(update) => Some(&update.message),
            tl::enums::Update::NewChannelMessage(update) => Some(&update.message),
            _ => None,
        })
        .filter(|message| match message {
            tl::enums::Message::Message(message) => raw_peer_id(&message.peer_id) == Some(chat_id),
            _ => false,
        })
        .filter_map(|message| raw_remote_message(message, chat_id))
        .collect()
}

/// Telegram id of the small group referenced by a creation update.
fn created_group_id(update: &grammers_client::tl::enums::Update) -> Option<i64> {
    use grammers_client::tl::enums::{Message, Peer, Update};
    match update {
        Update::ChatParticipants(participants) => Some(participants.participants.chat_id()),
        Update::NewMessage(message) => {
            let Message::Message(message) = &message.message else {
                return None;
            };
            match &message.peer_id {
                Peer::Chat(peer) => Some(peer.chat_id),
                _ => None,
            }
        }
        _ => None,
    }
}

/// Extracts the new small group from the updates returned by
/// `messages.createChat`.
///
/// Modern layers do not send `updateNewChat`, so the chat object in
/// `updates.chats` is authoritative. Some server responses only carry the
/// service message or participant update; those still yield the id, which is
/// enough for a small group (it needs no access hash).
fn locate_created_group(
    updates: &grammers_client::tl::enums::Updates,
    expected_title: &str,
) -> Option<(i64, Option<grammers_client::tl::types::Chat>)> {
    use grammers_client::tl::enums::Updates;

    if let Some((list, chats)) = updates_payload(updates) {
        let mut fallback = None;
        let mut fallback_count = 0;
        for chat in chats {
            let grammers_client::tl::enums::Chat::Chat(chat) = chat else {
                continue;
            };
            if chat.title == expected_title {
                return Some((chat.id, Some(chat.clone())));
            }
            fallback_count += 1;
            fallback.get_or_insert(chat);
        }
        if fallback_count == 1 {
            if let Some(chat) = fallback {
                return Some((chat.id, Some(chat.clone())));
            }
        }
        if let Some(chat_id) = list.iter().find_map(created_group_id) {
            return Some((chat_id, None));
        }
    }
    if let Updates::UpdateShort(short) = updates {
        if let Some(chat_id) = created_group_id(&short.update) {
            return Some((chat_id, None));
        }
    }
    None
}

/// Extracts the new broadcast channel from the updates returned by
/// `channels.createChannel`.
fn locate_created_channel(
    updates: &grammers_client::tl::enums::Updates,
    expected_title: &str,
) -> Option<grammers_client::tl::types::Channel> {
    use grammers_client::tl::enums::Chat;

    let (_, chats) = updates_payload(updates)?;
    let mut fallback = None;
    let mut fallback_count = 0;
    for chat in chats {
        let Chat::Channel(channel) = chat else {
            continue;
        };
        if channel.title == expected_title {
            return Some(channel.clone());
        }
        fallback_count += 1;
        fallback.get_or_insert(channel);
    }
    if fallback_count == 1 {
        return fallback.cloned();
    }
    None
}

fn remote_update(update: &grammers_client::update::Update) -> Option<RemoteUpdate> {
    use grammers_client::update::Update;
    match update {
        Update::NewMessage(message) => remote_message(message).map(RemoteUpdate::NewMessage),
        Update::MessageEdited(message) => remote_message(message).map(RemoteUpdate::MessageEdited),
        Update::MessageDeleted(deletion) => {
            let chat_id = deletion
                .channel_id()
                .and_then(PeerId::channel)
                .and_then(PeerId::bot_api_dialog_id);
            Some(RemoteUpdate::MessageDeleted {
                chat_id,
                ids: deletion
                    .messages()
                    .iter()
                    .map(|id| i64::from(*id))
                    .collect(),
            })
        }
        _ => match update {
            Update::Raw(raw) => raw_typing_update(&raw.raw),
            _ => None,
        },
    }
}

fn raw_typing_update(update: &grammers_client::tl::enums::Update) -> Option<RemoteUpdate> {
    use grammers_client::tl;
    match update {
        tl::enums::Update::UserTyping(typing) => Some(RemoteUpdate::Typing {
            chat_id: typing.user_id,
            user_id: Some(typing.user_id),
            kind: typing_kind(&typing.action),
        }),
        // Group updates carry the bare chat id; basic groups map to `-id`.
        tl::enums::Update::ChatUserTyping(typing) => Some(RemoteUpdate::Typing {
            chat_id: -typing.chat_id,
            user_id: raw_peer_id(&typing.from_id),
            kind: typing_kind(&typing.action),
        }),
        _ => None,
    }
}

fn typing_kind(action: &grammers_client::tl::enums::SendMessageAction) -> TypingKind {
    use grammers_client::tl;
    match action {
        tl::enums::SendMessageAction::SendMessageTypingAction => TypingKind::Typing,
        tl::enums::SendMessageAction::SendMessageRecordAudioAction
        | tl::enums::SendMessageAction::SendMessageRecordVideoAction
        | tl::enums::SendMessageAction::SendMessageRecordRoundAction => TypingKind::Recording,
        tl::enums::SendMessageAction::SendMessageUploadAudioAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadDocumentAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadPhotoAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadRoundAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadVideoAction(_) => TypingKind::Uploading,
        tl::enums::SendMessageAction::SendMessageChooseStickerAction => TypingKind::Choosing,
        _ => TypingKind::Other,
    }
}

/// Builds the TL media for [`TelegramSession::send_poll`]. Kept separate so the
/// validation rules are testable without a network session.
fn input_poll_media(
    question: &str,
    options: &[String],
    multiple: bool,
    quiz: bool,
    correct: Option<i64>,
) -> Result<grammers_client::tl::enums::InputMedia, MtError> {
    use grammers_client::tl;
    let question = question.trim();
    if question.is_empty() {
        return Err(MtError::Config("poll question is empty".into()));
    }
    if question.chars().count() > 300 {
        return Err(MtError::Config("poll question is too long".into()));
    }
    if !(2..=10).contains(&options.len()) {
        return Err(MtError::Config(
            "a poll needs between 2 and 10 options".into(),
        ));
    }
    if quiz && multiple {
        return Err(MtError::Config(
            "a quiz cannot allow multiple answers".into(),
        ));
    }
    let answers: Vec<tl::enums::PollAnswer> = options
        .iter()
        .enumerate()
        .map(|(index, option)| {
            let option = option.trim();
            if option.is_empty() {
                return Err(MtError::Config("poll option is empty".into()));
            }
            if option.chars().count() > 300 {
                return Err(MtError::Config("poll option is too long".into()));
            }
            Ok(tl::enums::PollAnswer::Answer(tl::types::PollAnswer {
                text: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
                    text: option.to_string(),
                    entities: Vec::new(),
                }),
                // Telegram addresses answers by their decimal index as bytes.
                option: index.to_string().into_bytes(),
                media: None,
                added_by: None,
                date: None,
            }))
        })
        .collect::<Result<_, MtError>>()?;
    let correct_answers = match correct {
        Some(index) => {
            if index < 0 || index as usize >= options.len() {
                return Err(MtError::Config(
                    "the correct answer index is out of range".into(),
                ));
            }
            quiz.then(|| vec![index as i32])
        }
        None => None,
    };
    let poll = tl::types::Poll {
        id: 0,
        closed: false,
        public_voters: false,
        multiple_choice: multiple,
        quiz,
        open_answers: false,
        revoting_disabled: false,
        shuffle_answers: false,
        hide_results_until_close: false,
        creator: false,
        subscribers_only: false,
        question: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
            text: question.to_string(),
            entities: Vec::new(),
        }),
        answers,
        close_period: None,
        close_date: None,
        countries_iso2: None,
        hash: 0,
    };
    Ok(tl::enums::InputMedia::Poll(Box::new(
        tl::types::InputMediaPoll {
            poll: tl::enums::Poll::Poll(poll),
            correct_answers,
            attached_media: None,
            solution: None,
            solution_entities: None,
            solution_media: None,
        },
    )))
}

/// Poll metadata for any grammers media value. Polls have no downloadable
/// media, so they are mapped separately from [`media_metadata`].
fn media_poll(media: &Media) -> Option<RemotePoll> {
    match media {
        Media::Poll(poll) => Some(poll_metadata(poll)),
        _ => None,
    }
}

fn poll_metadata(poll: &grammers_client::media::Poll) -> RemotePoll {
    use grammers_client::tl;
    let mut summaries: std::collections::HashMap<&[u8], &tl::types::PollAnswerVoters> =
        std::collections::HashMap::new();
    if let Some(results) = poll.raw_results.results.as_deref() {
        for result in results {
            let tl::enums::PollAnswerVoters::Voters(voters) = result;
            summaries.insert(voters.option.as_slice(), voters);
        }
    }
    let mut chosen = None;
    let mut options = Vec::with_capacity(poll.raw.answers.len());
    for (index, answer) in poll.raw.answers.iter().enumerate() {
        let (text, option) = match answer {
            tl::enums::PollAnswer::Answer(answer) => (&answer.text, Some(answer.option.as_slice())),
            tl::enums::PollAnswer::InputPollAnswer(answer) => (&answer.text, None),
        };
        let summary = option.and_then(|option| summaries.get(option).copied());
        if summary.is_some_and(|voters| voters.chosen) {
            chosen = Some(index as i64);
        }
        options.push(RemotePollOption {
            text: poll_text(text),
            voters: i64::from(summary.and_then(|voters| voters.voters).unwrap_or(0)),
        });
    }
    RemotePoll {
        id: poll.raw.id,
        question: poll_text(&poll.raw.question),
        options,
        total_voters: i64::from(poll.raw_results.total_voters.unwrap_or(0)),
        chosen,
        closed: poll.raw.closed,
        quiz: poll.raw.quiz,
    }
}

fn poll_text(text: &grammers_client::tl::enums::TextWithEntities) -> String {
    let grammers_client::tl::enums::TextWithEntities::Entities(inner) = text;
    inner.text.clone()
}

/// Metadata for any grammers media value (messages and stories share it).
fn media_metadata(media: &Media) -> Option<MediaRef> {
    match media {
        Media::Photo(photo) => {
            let (width, height) = photo_dimensions(photo).unwrap_or((None, None));
            Some(MediaRef {
                id: photo.id().to_string(),
                kind: MediaKind::Photo,
                size_bytes: photo.size().unwrap_or(0) as u64,
                mime_type: "image/jpeg".into(),
                width,
                height,
                duration_secs: None,
                file_name: None,
                spoiler: false,
            })
        }
        Media::Document(document) => {
            let mime = document.mime_type().unwrap_or_default().to_string();
            let rounds = document_video_is_round(document);
            let kind = if rounds {
                MediaKind::VideoNote
            } else if document_is_voice(document) {
                MediaKind::Voice
            } else if document_is_animated(document) {
                MediaKind::Animation
            } else if mime.starts_with("video/") {
                MediaKind::Video
            } else if mime.starts_with("audio/") {
                MediaKind::Audio
            } else {
                MediaKind::Document
            };
            let (width, height) = document
                .resolution()
                .map(|(w, h)| (u32::try_from(w).ok(), u32::try_from(h).ok()))
                .unwrap_or((None, None));
            Some(MediaRef {
                id: document.id().to_string(),
                kind,
                size_bytes: document.size().unwrap_or(0) as u64,
                mime_type: mime,
                width,
                height,
                duration_secs: document.duration().map(|seconds| seconds.max(0.0) as u32),
                file_name: document.name().map(str::to_string),
                spoiler: false,
            })
        }
        Media::Sticker(sticker) => {
            let (width, height) = sticker
                .document
                .resolution()
                .map(|(w, h)| (u32::try_from(w).ok(), u32::try_from(h).ok()))
                .unwrap_or((None, None));
            Some(MediaRef {
                id: sticker.document.id().to_string(),
                kind: MediaKind::Sticker,
                size_bytes: sticker.document.size().unwrap_or(0) as u64,
                mime_type: sticker
                    .document
                    .mime_type()
                    .unwrap_or("application/x-tgsticker")
                    .to_string(),
                width,
                height,
                duration_secs: None,
                file_name: None,
                spoiler: false,
            })
        }
        _ => None,
    }
}

/// Width of a thumbnail in pixels, when known.
fn thumb_width(thumb: &grammers_client::media::PhotoSize) -> Option<u32> {
    use grammers_client::media::PhotoSize;
    match thumb {
        PhotoSize::Size(size) => u32::try_from(size.width).ok(),
        PhotoSize::Cached(size) => u32::try_from(size.width).ok(),
        PhotoSize::Progressive(size) => u32::try_from(size.width).ok(),
        PhotoSize::Stripped(_) | PhotoSize::Path(_) | PhotoSize::Empty(_) => None,
    }
}

fn file_size(path: &std::path::Path) -> Result<u64, MtError> {
    std::fs::metadata(path)
        .map(|metadata| metadata.len())
        .map_err(|error| MtError::Session(error.to_string()))
}

fn story_media(
    raw: &grammers_client::tl::enums::MessageMedia,
) -> (Option<MediaRef>, Option<Media>) {
    use grammers_client::tl;
    let media = match raw {
        tl::enums::MessageMedia::Photo(photo) => {
            Media::Photo(grammers_client::media::Photo { raw: photo.clone() })
        }
        tl::enums::MessageMedia::Document(document) => {
            Media::Document(grammers_client::media::Document {
                raw: document.clone(),
            })
        }
        _ => return (None, None),
    };
    (media_metadata(&media), Some(media))
}

/// Pixel dimensions of the largest thumbnail, when Telegram reports them.
fn photo_dimensions(photo: &grammers_client::media::Photo) -> Option<(Option<u32>, Option<u32>)> {
    photo.thumbs().iter().rev().find_map(|thumb| match thumb {
        grammers_client::media::PhotoSize::Size(size) => Some((
            u32::try_from(size.width).ok(),
            u32::try_from(size.height).ok(),
        )),
        grammers_client::media::PhotoSize::Cached(size) => Some((
            u32::try_from(size.width).ok(),
            u32::try_from(size.height).ok(),
        )),
        grammers_client::media::PhotoSize::Progressive(size) => Some((
            u32::try_from(size.width).ok(),
            u32::try_from(size.height).ok(),
        )),
        _ => None,
    })
}

/// Telegram marks round video messages with `DocumentAttributeVideo.round_message`.
fn document_video_is_round(document: &grammers_client::media::Document) -> bool {
    document
        .raw
        .document
        .as_ref()
        .map(|raw| match raw {
            grammers_client::tl::enums::Document::Document(inner) => inner
                .attributes
                .iter()
                .any(|attr| matches!(attr, grammers_client::tl::enums::DocumentAttribute::Video(video) if video.round_message)),
            grammers_client::tl::enums::Document::Empty(_) => false,
        })
        .unwrap_or(false)
}

fn document_is_voice(document: &grammers_client::media::Document) -> bool {
    document
        .raw
        .document
        .as_ref()
        .map(|raw| match raw {
            grammers_client::tl::enums::Document::Document(inner) => inner
                .attributes
                .iter()
                .any(|attr| matches!(attr, grammers_client::tl::enums::DocumentAttribute::Audio(audio) if audio.voice)),
            grammers_client::tl::enums::Document::Empty(_) => false,
        })
        .unwrap_or(false)
}

fn document_is_animated(document: &grammers_client::media::Document) -> bool {
    document
        .raw
        .document
        .as_ref()
        .map(|raw| match raw {
            grammers_client::tl::enums::Document::Document(inner) => {
                inner.attributes.iter().any(|attr| {
                    matches!(
                        attr,
                        grammers_client::tl::enums::DocumentAttribute::Animated
                    )
                })
            }
            grammers_client::tl::enums::Document::Empty(_) => false,
        })
        .unwrap_or(false)
}

/// Auto-delete period from a `messages.getFullChat`/`getFullChannel` answer.
fn full_chat_ttl(response: grammers_client::tl::enums::messages::ChatFull) -> Option<i32> {
    use grammers_client::tl;
    let tl::enums::messages::ChatFull::Full(full) = response;
    match full.full_chat {
        tl::enums::ChatFull::Full(chat) => chat.ttl_period,
        tl::enums::ChatFull::ChannelFull(channel) => channel.ttl_period,
        // Community (topic group) full info has no TTL field in this layer.
        tl::enums::ChatFull::CommunityFull(_) => None,
    }
}

fn remote_message(message: &grammers_client::message::Message) -> Option<RemoteMessage> {
    let chat_id = message.peer_id().bot_api_dialog_id()?;
    let media = message.media();
    Some(RemoteMessage {
        id: i64::from(message.id()),
        chat_id,
        sender_id: message
            .sender()
            .and_then(|peer| peer.id().bot_api_dialog_id()),
        sent_at: message.date().as_second(),
        text: location_fallback(message.text(), media.as_ref()),
        outgoing: message.outgoing(),
        reply_to: message.reply_to_message_id().map(i64::from),
        media: media.as_ref().and_then(media_metadata).map(|mut media| {
            media.spoiler = message_spoiler(message);
            media
        }),
        reactions: remote_reactions(message),
        poll: media.as_ref().and_then(media_poll),
        grouped_id: message.grouped_id(),
        markup: message_markup(message),
        entities: message_entities(message),
        reply_keyboard: message_reply_keyboard(message),
        forward_from_name: message_forward(message).0,
        forward_from_id: message_forward(message).1,
    })
}

/// Whether a grammers message carries a spoiler photo/video.
fn message_spoiler(message: &grammers_client::message::Message) -> bool {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => raw_media_spoiler(&raw.media),
        _ => false,
    }
}

fn raw_media_spoiler(media: &Option<grammers_client::tl::enums::MessageMedia>) -> bool {
    matches!(
        media,
        Some(grammers_client::tl::enums::MessageMedia::Photo(photo)) if photo.spoiler
    )
}

/// "Forwarded from" name/id of a grammers message.
fn message_forward(message: &grammers_client::message::Message) -> (Option<String>, Option<i64>) {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => forward_origin(raw),
        _ => (None, None),
    }
}

fn forward_origin(raw: &grammers_client::tl::types::Message) -> (Option<String>, Option<i64>) {
    use grammers_client::tl;
    match &raw.fwd_from {
        Some(tl::enums::MessageFwdHeader::Header(header)) => (
            header
                .from_name
                .clone()
                .or_else(|| header.post_author.clone()),
            header.from_id.as_ref().and_then(raw_peer_id),
        ),
        _ => (None, None),
    }
}

/// Persistent reply keyboard of a grammers message, if it carries one.
fn message_reply_keyboard(
    message: &grammers_client::message::Message,
) -> Option<Vec<Vec<ReplyButton>>> {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => {
            remote_reply_keyboard(raw.reply_markup.as_ref())
        }
        _ => None,
    }
}

fn remote_reply_keyboard(
    markup: Option<&grammers_client::tl::enums::ReplyMarkup>,
) -> Option<Vec<Vec<ReplyButton>>> {
    use grammers_client::tl;
    match markup {
        Some(tl::enums::ReplyMarkup::ReplyKeyboardMarkup(markup)) => Some(
            markup
                .rows
                .iter()
                .map(|row| {
                    let tl::enums::KeyboardButtonRow::Row(row) = row;
                    row.buttons
                        .iter()
                        .map(|button| {
                            let tl::enums::KeyboardButton::Button(button) = button;
                            ReplyButton {
                                text: button.text.clone(),
                                kind: match &button.r#type {
                                    tl::enums::ButtonType::Default => ReplyButtonKind::Text,
                                    tl::enums::ButtonType::RequestPhone => {
                                        ReplyButtonKind::RequestPhone
                                    }
                                    tl::enums::ButtonType::RequestGeoLocation => {
                                        ReplyButtonKind::RequestLocation
                                    }
                                    tl::enums::ButtonType::RequestPoll(_) => {
                                        ReplyButtonKind::RequestPoll
                                    }
                                    _ => ReplyButtonKind::Other,
                                },
                            }
                        })
                        .collect()
                })
                .collect(),
        ),
        Some(tl::enums::ReplyMarkup::ReplyKeyboardHide(_)) => Some(Vec::new()),
        _ => None,
    }
}

/// Formatting spans of a grammers message.
fn message_entities(message: &grammers_client::message::Message) -> Vec<MessageEntity> {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => remote_entities(raw.entities.as_ref()),
        _ => Vec::new(),
    }
}

/// Maps TL formatting entities into the storage/UI representation.
fn remote_entities(
    entities: Option<&Vec<grammers_client::tl::enums::MessageEntity>>,
) -> Vec<MessageEntity> {
    use grammers_client::tl;
    let Some(entities) = entities else {
        return Vec::new();
    };
    entities
        .iter()
        .map(|entity| {
            let (kind, url) = match entity {
                tl::enums::MessageEntity::Bold(_) => (EntityKind::Bold, None),
                tl::enums::MessageEntity::Italic(_) => (EntityKind::Italic, None),
                tl::enums::MessageEntity::Underline(_) => (EntityKind::Underline, None),
                tl::enums::MessageEntity::Strike(_) => (EntityKind::Strike, None),
                tl::enums::MessageEntity::Code(_) => (EntityKind::Code, None),
                tl::enums::MessageEntity::Pre(_) => (EntityKind::Pre, None),
                tl::enums::MessageEntity::Blockquote(_) => (EntityKind::Blockquote, None),
                tl::enums::MessageEntity::Spoiler(_) => (EntityKind::Spoiler, None),
                tl::enums::MessageEntity::TextUrl(link) => {
                    (EntityKind::TextUrl, Some(link.url.clone()))
                }
                tl::enums::MessageEntity::Url(_) => (EntityKind::Url, None),
                tl::enums::MessageEntity::Email(_) => (EntityKind::Email, None),
                tl::enums::MessageEntity::Phone(_) => (EntityKind::Phone, None),
                tl::enums::MessageEntity::Mention(_) => (EntityKind::Mention, None),
                tl::enums::MessageEntity::Hashtag(_) => (EntityKind::Hashtag, None),
                tl::enums::MessageEntity::BotCommand(_) => (EntityKind::BotCommand, None),
                tl::enums::MessageEntity::CustomEmoji(_) => (EntityKind::CustomEmoji, None),
                _ => (EntityKind::Other, None),
            };
            MessageEntity {
                kind,
                offset: entity.offset().max(0) as u32,
                length: entity.length().max(0) as u32,
                url,
            }
        })
        .collect()
}

/// Inline keyboard of a grammers message, if it carries one.
fn message_markup(message: &grammers_client::message::Message) -> Vec<Vec<InlineButton>> {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => {
            inline_markup(raw.reply_markup.as_ref())
        }
        _ => Vec::new(),
    }
}

/// Telegram stores no text for a location pin. A readable coordinate line keeps
/// the bubble and dialog preview meaningful until a map renderer exists.
fn location_fallback(text: &str, media: Option<&Media>) -> String {
    if !text.is_empty() {
        return text.to_string();
    }
    match media {
        Some(Media::Geo(geo)) => format!("📍 {:.5}, {:.5}", geo.raw.lat, geo.raw.long),
        _ => String::new(),
    }
}

/// Aggregated reactions from the raw message. Custom and paid reactions are
/// skipped: the UI can only render an emoticon chip.
fn remote_reactions(message: &grammers_client::message::Message) -> Vec<Reaction> {
    let grammers_client::tl::enums::Message::Message(raw) = &message.raw else {
        return Vec::new();
    };
    raw_reactions(raw)
}

/// Maps a raw TL message from a non-history response (scheduled messages)
/// into the shared remote representation. Replies and media use the same
/// rules as regular chat messages.
fn raw_remote_message(
    message: &grammers_client::tl::enums::Message,
    chat_id: i64,
) -> Option<RemoteMessage> {
    use grammers_client::tl;
    let tl::enums::Message::Message(raw) = message else {
        return None;
    };
    let media = raw.media.clone().and_then(Media::from_raw);
    Some(RemoteMessage {
        id: i64::from(raw.id),
        chat_id,
        sender_id: raw.from_id.as_ref().and_then(raw_peer_id),
        sent_at: i64::from(raw.date),
        text: location_fallback(&raw.message, media.as_ref()),
        outgoing: raw.out,
        reply_to: match &raw.reply_to {
            Some(tl::enums::MessageReplyHeader::Header(header)) => {
                header.reply_to_msg_id.map(i64::from)
            }
            _ => None,
        },
        media: media.as_ref().and_then(media_metadata).map(|mut media| {
            media.spoiler = raw_media_spoiler(&raw.media);
            media
        }),
        reactions: raw_reactions(raw),
        poll: media.as_ref().and_then(media_poll),
        grouped_id: raw.grouped_id,
        markup: inline_markup(raw.reply_markup.as_ref()),
        entities: remote_entities(raw.entities.as_ref()),
        reply_keyboard: remote_reply_keyboard(raw.reply_markup.as_ref()),
        forward_from_name: forward_origin(raw).0,
        forward_from_id: forward_origin(raw).1,
    })
}

/// Converts a TL inline keyboard into UI rows. Reply keyboards and
/// force-reply prompts are ignored: only inline buttons can be answered by a
/// user account without sending a message first.
fn inline_markup(
    markup: Option<&grammers_client::tl::enums::ReplyMarkup>,
) -> Vec<Vec<InlineButton>> {
    use grammers_client::tl;
    let Some(tl::enums::ReplyMarkup::ReplyInlineMarkup(markup)) = markup else {
        return Vec::new();
    };
    markup
        .rows
        .iter()
        .map(|row| {
            let tl::enums::KeyboardInlineButtonRow::Row(row) = row;
            row.buttons
                .iter()
                .map(|button| {
                    let tl::enums::KeyboardInlineButton::Button(button) = button;
                    InlineButton {
                        text: button.text.clone(),
                        kind: inline_button_kind(&button.r#type),
                    }
                })
                .collect()
        })
        .collect()
}

fn inline_button_kind(kind: &grammers_client::tl::enums::InlineButtonType) -> InlineButtonKind {
    use grammers_client::tl;
    match kind {
        tl::enums::InlineButtonType::Callback(callback) => InlineButtonKind::Callback {
            data: callback.data.clone(),
        },
        tl::enums::InlineButtonType::Url(url) => InlineButtonKind::Url(url.url.clone()),
        tl::enums::InlineButtonType::WebView(view) => InlineButtonKind::WebView(view.url.clone()),
        tl::enums::InlineButtonType::Copy(copy) => InlineButtonKind::Copy(copy.copy_text.clone()),
        tl::enums::InlineButtonType::SwitchInline(switch) => {
            InlineButtonKind::SwitchInline(switch.query.clone())
        }
        _ => InlineButtonKind::Other,
    }
}

/// Maps a TL user status into the profile presence line.
fn remote_presence(status: Option<&grammers_client::tl::enums::UserStatus>) -> RemotePresence {
    use grammers_client::tl;
    match status {
        Some(tl::enums::UserStatus::Online(_)) => RemotePresence::Online,
        Some(tl::enums::UserStatus::Offline(offline)) => {
            RemotePresence::Offline(i64::from(offline.was_online))
        }
        Some(tl::enums::UserStatus::Recently(_)) => RemotePresence::Recently,
        Some(tl::enums::UserStatus::LastWeek(_)) => RemotePresence::LastWeek,
        Some(tl::enums::UserStatus::LastMonth(_)) => RemotePresence::LastMonth,
        _ => RemotePresence::Unknown,
    }
}

/// Aggregated reactions from a raw message. Custom and paid reactions are
/// skipped: the UI can only render an emoticon chip.
fn raw_reactions(raw: &grammers_client::tl::types::Message) -> Vec<Reaction> {
    use grammers_client::tl;
    let Some(tl::enums::MessageReactions::Reactions(reactions)) = &raw.reactions else {
        return Vec::new();
    };
    reactions
        .results
        .iter()
        .filter_map(|count| {
            let tl::enums::ReactionCount::Count(count) = count;
            let tl::enums::Reaction::Emoji(emoji) = &count.reaction else {
                return None;
            };
            Some(Reaction {
                emoticon: emoji.emoticon.clone(),
                count: count.count.max(0) as u32,
                chosen: count.chosen_order.is_some(),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn options(values: &[&str]) -> Vec<String> {
        values.iter().map(|value| (*value).to_string()).collect()
    }

    #[test]
    fn poll_media_accepts_two_to_ten_options() {
        let media = input_poll_media(
            " Best option? ",
            &options(&[" One ", "Two"]),
            false,
            false,
            None,
        )
        .expect("valid poll");
        let grammers_client::tl::enums::InputMedia::Poll(poll) = media else {
            panic!("poll media expected");
        };
        let grammers_client::tl::enums::Poll::Poll(poll) = poll.poll;
        assert_eq!(poll.question, tl_text("Best option?"));
        assert_eq!(poll.answers.len(), 2);
        assert!(!poll.public_voters);
        assert!(!poll.multiple_choice);
        assert!(!poll.quiz);
    }

    #[test]
    fn quiz_records_the_correct_answer() {
        let media = input_poll_media("2 + 2?", &options(&["3", "4", "5"]), false, true, Some(1))
            .expect("valid quiz");
        let grammers_client::tl::enums::InputMedia::Poll(poll) = media else {
            panic!("poll media expected");
        };
        assert_eq!(poll.correct_answers, Some(vec![1]));
    }

    #[test]
    fn poll_metadata_maps_counts_and_the_chosen_answer() {
        use grammers_client::tl;
        let answer = |text: &str, option: &str| {
            tl::enums::PollAnswer::Answer(tl::types::PollAnswer {
                text: tl_text(text),
                option: option.as_bytes().to_vec(),
                media: None,
                added_by: None,
                date: None,
            })
        };
        let voters = |option: &str, count: i32, chosen: bool| {
            tl::enums::PollAnswerVoters::Voters(tl::types::PollAnswerVoters {
                chosen,
                correct: false,
                option: option.as_bytes().to_vec(),
                voters: Some(count),
                recent_voters: None,
            })
        };
        let poll = grammers_client::media::Poll {
            raw: tl::types::Poll {
                id: 9,
                closed: false,
                public_voters: false,
                multiple_choice: false,
                quiz: true,
                open_answers: false,
                revoting_disabled: false,
                shuffle_answers: false,
                hide_results_until_close: false,
                creator: false,
                subscribers_only: false,
                question: tl_text("2 + 2?"),
                answers: vec![answer("3", "0"), answer("4", "1")],
                close_period: None,
                close_date: None,
                countries_iso2: None,
                hash: 0,
            },
            raw_results: Box::new(tl::types::PollResults {
                min: false,
                has_unread_votes: false,
                can_view_stats: false,
                results: Some(vec![voters("0", 2, false), voters("1", 5, true)]),
                total_voters: Some(7),
                recent_voters: None,
                solution: None,
                solution_entities: None,
                solution_media: None,
            }),
        };
        let mapped = poll_metadata(&poll);
        assert_eq!(mapped.id, 9);
        assert_eq!(mapped.question, "2 + 2?");
        assert_eq!(mapped.options.len(), 2);
        assert_eq!(mapped.options[1].text, "4");
        assert_eq!(mapped.options[1].voters, 5);
        assert_eq!(mapped.total_voters, 7);
        assert_eq!(mapped.chosen, Some(1));
        assert!(mapped.quiz);
        assert!(!mapped.closed);
    }

    #[test]
    fn location_fallback_renders_coordinates_only_without_text() {
        use grammers_client::tl;
        let geo = Media::Geo(grammers_client::media::Geo {
            raw: tl::types::GeoPoint {
                long: 37.62,
                lat: 55.75,
                access_hash: 0,
                accuracy_radius: None,
            },
        });
        assert_eq!(location_fallback("", Some(&geo)), "📍 55.75000, 37.62000");
        assert_eq!(location_fallback("caption", Some(&geo)), "caption");
        assert_eq!(location_fallback("", None), "");
    }

    #[test]
    fn poll_validation_rejects_invalid_input() {
        assert!(input_poll_media("", &options(&["a", "b"]), false, false, None).is_err());
        assert!(input_poll_media("q", &options(&["a"]), false, false, None).is_err());
        assert!(input_poll_media(
            "q",
            &options(&["a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k"]),
            false,
            false,
            None,
        )
        .is_err());
        assert!(input_poll_media("q", &options(&["a", " "]), false, false, None).is_err());
        assert!(input_poll_media("q", &options(&["a", "b"]), true, true, None).is_err());
        assert!(input_poll_media("q", &options(&["a", "b"]), false, true, Some(2)).is_err());
    }

    #[test]
    fn album_validation_accepts_two_to_ten_files() {
        let paths = |count: usize| -> Vec<PathBuf> {
            (0..count)
                .map(|index| PathBuf::from(format!("photo-{index}.jpg")))
                .collect()
        };
        assert!(validate_album(&paths(2)).is_ok());
        assert!(validate_album(&paths(10)).is_ok());
        assert!(validate_album(&paths(1)).is_err());
        assert!(validate_album(&paths(11)).is_err());
    }

    #[test]
    fn channel_participant_user_ids_cover_member_variants() {
        use grammers_client::tl;
        let member = tl::enums::ChannelParticipant::Participant(tl::types::ChannelParticipant {
            user_id: 42,
            date: 0,
            subscription_until_date: None,
            rank: None,
        });
        assert_eq!(channel_participant_user_id(&member), Some(42));
        let left = tl::enums::ChannelParticipant::Left(tl::types::ChannelParticipantLeft {
            peer: tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
        });
        assert_eq!(channel_participant_user_id(&left), Some(7));
    }

    #[test]
    fn empty_users_never_reach_the_member_list() {
        use grammers_client::tl;
        let users = vec![tl::enums::User::Empty(tl::types::UserEmpty { id: 9 })];
        assert!(participant_users(users).is_empty());
        assert!(
            remote_participant_from_peer(&tl::enums::User::Empty(tl::types::UserEmpty { id: 9 }))
                .is_none()
        );
    }

    fn tl_text(value: &str) -> grammers_client::tl::enums::TextWithEntities {
        use grammers_client::tl;
        tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
            text: value.to_string(),
            entities: Vec::new(),
        })
    }

    #[test]
    fn qr_payload_is_url_safe_base64_without_padding() {
        assert_eq!(qr_login_url(&[0x01, 0x02, 0x03]), "tg://login?token=AQID");
        // 0xfb 0xff maps to '-' and '_' in the URL-safe alphabet, never '+' '/'.
        assert_eq!(qr_login_url(&[0xfb, 0xff]), "tg://login?token=-_8");
    }
}
