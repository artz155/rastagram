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

pub mod login;
pub mod session;

use std::collections::{BTreeMap, VecDeque};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use crate::session::FileSession;
use ayu_core::model::{MediaKind, MediaRef};
use grammers_client::media::Media;
use grammers_client::message::InputMessage;
use grammers_client::peer::Peer;
use grammers_client::{Client, SignInError};
use grammers_session::types::{PeerId, PeerRef};
use serde::{Deserialize, Serialize};
use thiserror::Error;
use tokio::runtime::Runtime;
use tokio::sync::Notify;
use tokio::task::JoinHandle;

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
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteDialog {
    pub chat_id: i64,
    pub kind: RemoteChatKind,
    pub title: String,
    pub unread_count: u32,
    pub pinned: bool,
    pub archived: bool,
    pub last_message: Option<RemoteMessage>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RemoteUpdate {
    NewMessage(RemoteMessage),
    MessageEdited(RemoteMessage),
    MessageDeleted { chat_id: Option<i64>, ids: Vec<i64> },
}

/// A connected Telegram session. Not `Sync` by itself because grammers owns
/// non-Sync internals, so the FFI wraps it in a mutex and calls it from one IO
/// thread at a time.
pub struct TelegramSession {
    runtime: Runtime,
    client: Client,
    flow: LoginFlow,
    api_hash: String,
    login_token: Option<grammers_client::client::LoginToken>,
    password_token: Option<grammers_client::client::PasswordToken>,
    peers: BTreeMap<i64, PeerRef>,
    me: Option<String>,
    updates: Arc<Mutex<VecDeque<RemoteUpdate>>>,
    updates_start: Arc<Notify>,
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
            api_hash: config.api_hash,
            login_token: None,
            password_token: None,
            peers: BTreeMap::new(),
            me: None,
            updates,
            updates_start: start,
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
        queue.drain(..).collect()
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

    pub fn logout(&mut self) -> Result<(), MtError> {
        self.runtime
            .block_on(self.client.sign_out())
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.flow.reset();
        self.login_token = None;
        self.password_token = None;
        self.peers.clear();
        self.me = None;
        Ok(())
    }

    /// Fetches dialogs and remembers peer references so later calls can send
    /// messages without another username lookup.
    pub fn fetch_dialogs(&mut self, limit: usize) -> Result<Vec<RemoteDialog>, MtError> {
        let mut result = Vec::new();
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
            let kind = match dialog.peer() {
                Peer::User(user) if user.is_self() => RemoteChatKind::SavedMessages,
                Peer::User(_) => RemoteChatKind::Private,
                Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
                Peer::Channel(_) => RemoteChatKind::Channel,
            };
            let (unread_count, pinned) = raw_dialog_flags(&dialog);
            let last_message = dialog.last_message.as_ref().map(|message| RemoteMessage {
                id: i64::from(message.id()),
                chat_id,
                sender_id: message
                    .sender()
                    .and_then(|peer| peer.id().bot_api_dialog_id()),
                sent_at: message.date().as_second(),
                text: message.text().to_string(),
                outgoing: message.outgoing(),
                reply_to: message.reply_to_message_id().map(i64::from),
                media: remote_media(message),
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
            result.push(RemoteMessage {
                id: i64::from(message.id()),
                chat_id,
                sender_id: message
                    .sender()
                    .and_then(|peer| peer.id().bot_api_dialog_id()),
                sent_at: message.date().as_second(),
                text: message.text().to_string(),
                outgoing: message.outgoing(),
                reply_to: message.reply_to_message_id().map(i64::from),
                media: remote_media(&message),
            });
        }
        Ok(result)
    }

    pub fn send_text(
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
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32));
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
        })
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
        let media = message
            .media()
            .ok_or_else(|| MtError::Config("message has no media".into()))?;
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&media, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let size = std::fs::metadata(destination)
            .map_err(|error| MtError::Session(error.to_string()))?
            .len();
        Ok(size)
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

fn raw_dialog_flags(dialog: &grammers_client::peer::Dialog) -> (u32, bool) {
    use grammers_client::tl;
    match &dialog.raw {
        tl::enums::Dialog::Dialog(value) => (value.unread_count.max(0) as u32, value.pinned),
        tl::enums::Dialog::Folder(value) => (0, value.pinned),
        tl::enums::Dialog::Community(_) => (0, false),
    }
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
        _ => None,
    }
}

fn remote_media(message: &grammers_client::message::Message) -> Option<MediaRef> {
    match message.media()? {
        Media::Photo(photo) => Some(MediaRef {
            id: photo.id().to_string(),
            kind: MediaKind::Photo,
            size_bytes: photo.size().unwrap_or(0) as u64,
            mime_type: "image/jpeg".into(),
        }),
        Media::Document(document) => {
            let mime = document.mime_type().unwrap_or_default().to_string();
            let kind = if mime.starts_with("video/") {
                MediaKind::Video
            } else if mime.starts_with("audio/") {
                MediaKind::Audio
            } else {
                MediaKind::Document
            };
            Some(MediaRef {
                id: document.id().to_string(),
                kind,
                size_bytes: document.size().unwrap_or(0) as u64,
                mime_type: mime,
            })
        }
        Media::Sticker(sticker) => Some(MediaRef {
            id: sticker.document.id().to_string(),
            kind: MediaKind::Sticker,
            size_bytes: sticker.document.size().unwrap_or(0) as u64,
            mime_type: sticker
                .document
                .mime_type()
                .unwrap_or("application/x-tgsticker")
                .to_string(),
        }),
        _ => None,
    }
}

fn remote_message(message: &grammers_client::message::Message) -> Option<RemoteMessage> {
    let chat_id = message.peer_id().bot_api_dialog_id()?;
    Some(RemoteMessage {
        id: i64::from(message.id()),
        chat_id,
        sender_id: message
            .sender()
            .and_then(|peer| peer.id().bot_api_dialog_id()),
        sent_at: message.date().as_second(),
        text: message.text().to_string(),
        outgoing: message.outgoing(),
        reply_to: message.reply_to_message_id().map(i64::from),
        media: remote_media(message),
    })
}
