//! File-backed Telegram session storage.
//!
//! grammers' optional SQLite storage links a second bundled SQLite, which
//! collides with rusqlite's bundled build in the same binary. This storage keeps
//! the same session data in an atomically replaced JSON file instead. The file
//! contains authorization keys and must live in app-private storage; callers may
//! additionally encrypt it (the format is opaque bytes to this crate).
//!
//! Writes are synchronous and small (a few KiB). They happen on session-state
//! changes such as a new auth key or cached peer, not per message.

use std::collections::HashMap;
use std::fmt;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use grammers_session::types::{DcOption, PeerId, PeerInfo, UpdateState, UpdatesState};
use grammers_session::{BoxFuture, Session, SessionData};
use rand::RngCore;
use serde::{Deserialize, Serialize};

const MAGIC: &[u8; 5] = b"AYUS1";
const NONCE_LEN: usize = 12;
pub type SessionKey = [u8; 32];

#[derive(Debug)]
pub struct SessionError(String);

impl fmt::Display for SessionError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(&self.0)
    }
}

impl std::error::Error for SessionError {}

impl From<std::io::Error> for SessionError {
    fn from(value: std::io::Error) -> Self {
        Self(value.to_string())
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct Snapshot {
    home_dc: i32,
    dc_options: Vec<DcOption>,
    peers: Vec<(PeerId, PeerInfo)>,
    updates: UpdatesState,
}

impl Default for Snapshot {
    fn default() -> Self {
        let data = SessionData::default();
        Self {
            home_dc: data.home_dc,
            dc_options: data.dc_options.into_values().collect(),
            peers: Vec::new(),
            updates: data.updates_state,
        }
    }
}

struct State {
    home_dc: i32,
    dc_options: HashMap<i32, DcOption>,
    peers: HashMap<PeerId, PeerInfo>,
    updates: UpdatesState,
}

impl From<Snapshot> for State {
    fn from(snapshot: Snapshot) -> Self {
        Self {
            home_dc: snapshot.home_dc,
            dc_options: snapshot
                .dc_options
                .into_iter()
                .map(|option| (option.id, option))
                .collect(),
            peers: snapshot.peers.into_iter().collect(),
            updates: snapshot.updates,
        }
    }
}

impl State {
    fn snapshot(&self) -> Snapshot {
        Snapshot {
            home_dc: self.home_dc,
            dc_options: self.dc_options.values().cloned().collect(),
            peers: self
                .peers
                .iter()
                .map(|(id, info)| (*id, info.clone()))
                .collect(),
            updates: self.updates.clone(),
        }
    }
}

pub struct FileSession {
    path: PathBuf,
    state: Mutex<State>,
    key: Option<SessionKey>,
}

impl FileSession {
    pub fn open(path: impl AsRef<Path>, key: Option<SessionKey>) -> Result<Self, SessionError> {
        let path = path.as_ref().to_path_buf();
        let snapshot = match fs::read(&path) {
            Ok(bytes) => {
                let plaintext = match &key {
                    Some(key) if bytes.starts_with(MAGIC) => decrypt(&bytes, key)?,
                    Some(_) => bytes,
                    None if bytes.starts_with(MAGIC) => {
                        return Err(SessionError(
                            "session is encrypted but no key was supplied".into(),
                        ))
                    }
                    None => bytes,
                };
                serde_json::from_slice(&plaintext)
                    .map_err(|error| SessionError(format!("corrupt session file: {error}")))?
            }
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Snapshot::default(),
            Err(error) => return Err(error.into()),
        };
        Ok(Self {
            path,
            state: Mutex::new(snapshot.into()),
            key,
        })
    }

    fn with_state<T>(&self, mutate: impl FnOnce(&mut State) -> T) -> Result<T, SessionError> {
        let mut state = self
            .state
            .lock()
            .map_err(|_| SessionError("session lock poisoned".into()))?;
        let result = mutate(&mut state);
        self.persist(&state)?;
        Ok(result)
    }

    fn persist(&self, state: &State) -> Result<(), SessionError> {
        let mut bytes = serde_json::to_vec(&state.snapshot())
            .map_err(|error| SessionError(error.to_string()))?;
        if let Some(key) = &self.key {
            bytes = encrypt(&bytes, key)?;
        }
        let temporary = self.path.with_file_name(format!(
            ".{}.{}.tmp",
            self.path
                .file_name()
                .and_then(|name| name.to_str())
                .unwrap_or("session"),
            std::process::id(),
        ));
        fs::write(&temporary, bytes)?;
        // Unix/Android rename atomically replaces the destination. On Windows
        // rename does not replace an existing file, so keep the old fallback
        // only there; the unique temporary name above prevents two writers
        // from truncating each other's file.
        #[cfg(windows)]
        if self.path.exists() {
            fs::remove_file(&self.path)?;
        }
        fs::rename(temporary, &self.path)?;
        Ok(())
    }
}

fn encrypt(plaintext: &[u8], key: &SessionKey) -> Result<Vec<u8>, SessionError> {
    let cipher = Aes256Gcm::new_from_slice(key).map_err(|error| SessionError(error.to_string()))?;
    let mut nonce = [0u8; NONCE_LEN];
    rand::rngs::OsRng.fill_bytes(&mut nonce);
    let ciphertext = cipher
        .encrypt(Nonce::from_slice(&nonce), plaintext)
        .map_err(|_| SessionError("session encryption failed".into()))?;
    let mut result = Vec::with_capacity(MAGIC.len() + NONCE_LEN + ciphertext.len());
    result.extend_from_slice(MAGIC);
    result.extend_from_slice(&nonce);
    result.extend_from_slice(&ciphertext);
    Ok(result)
}

fn decrypt(bytes: &[u8], key: &SessionKey) -> Result<Vec<u8>, SessionError> {
    if !bytes.starts_with(MAGIC) || bytes.len() <= MAGIC.len() + NONCE_LEN {
        return Err(SessionError("not an encrypted session file".into()));
    }
    let cipher = Aes256Gcm::new_from_slice(key).map_err(|error| SessionError(error.to_string()))?;
    let nonce = &bytes[MAGIC.len()..MAGIC.len() + NONCE_LEN];
    cipher
        .decrypt(Nonce::from_slice(nonce), &bytes[MAGIC.len() + NONCE_LEN..])
        .map_err(|_| SessionError("session decryption failed (wrong key or corrupt file)".into()))
}

impl Session for FileSession {
    type Error = SessionError;

    fn home_dc_id(&self) -> Result<i32, SessionError> {
        Ok(self
            .state
            .lock()
            .map_err(|_| SessionError("session lock poisoned".into()))?
            .home_dc)
    }

    fn set_home_dc_id(&self, dc_id: i32) -> BoxFuture<'_, Result<(), SessionError>> {
        Box::pin(async move { self.with_state(|state| state.home_dc = dc_id) })
    }

    fn dc_option(&self, dc_id: i32) -> Result<Option<DcOption>, SessionError> {
        Ok(self
            .state
            .lock()
            .map_err(|_| SessionError("session lock poisoned".into()))?
            .dc_options
            .get(&dc_id)
            .cloned())
    }

    fn set_dc_option(&self, dc_option: &DcOption) -> BoxFuture<'_, Result<(), SessionError>> {
        let option = dc_option.clone();
        Box::pin(async move {
            self.with_state(|state| {
                state.dc_options.insert(option.id, option);
            })
        })
    }

    fn peer(&self, peer: PeerId) -> BoxFuture<'_, Result<Option<PeerInfo>, SessionError>> {
        Box::pin(async move {
            Ok(self
                .state
                .lock()
                .map_err(|_| SessionError("session lock poisoned".into()))?
                .peers
                .get(&peer)
                .cloned())
        })
    }

    fn cache_peer(&self, peer: PeerInfo) -> BoxFuture<'_, Result<(), SessionError>> {
        Box::pin(async move {
            self.with_state(|state| {
                if let Some(existing) = state.peers.get_mut(&peer.id()) {
                    existing.extend_info(&peer);
                } else {
                    state.peers.insert(peer.id(), peer);
                }
            })
        })
    }

    fn updates_state(&self) -> BoxFuture<'_, Result<UpdatesState, SessionError>> {
        Box::pin(async move {
            Ok(self
                .state
                .lock()
                .map_err(|_| SessionError("session lock poisoned".into()))?
                .updates
                .clone())
        })
    }

    fn set_update_state(&self, update: UpdateState) -> BoxFuture<'_, Result<(), SessionError>> {
        Box::pin(async move {
            self.with_state(|state| match update {
                UpdateState::All(all) => state.updates = all,
                UpdateState::Primary { pts, date, seq } => {
                    state.updates.pts = pts;
                    state.updates.date = date;
                    state.updates.seq = seq;
                }
                UpdateState::Secondary { qts } => state.updates.qts = qts,
                UpdateState::Channel { id, pts } => {
                    if let Some(channel) = state
                        .updates
                        .channels
                        .iter_mut()
                        .find(|channel| channel.id == id)
                    {
                        channel.pts = pts;
                    } else {
                        state
                            .updates
                            .channels
                            .push(grammers_session::types::ChannelState { id, pts });
                    }
                }
            })
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering};

    fn temp_path() -> PathBuf {
        static COUNTER: AtomicU64 = AtomicU64::new(0);
        std::env::temp_dir().join(format!(
            "ayurust-session-test-{}-{}.json",
            std::process::id(),
            COUNTER.fetch_add(1, Ordering::Relaxed)
        ))
    }

    #[test]
    fn missing_session_opens_empty_and_creates_no_file() {
        let path = temp_path();
        assert!(!path.exists());
        let session = FileSession::open(&path, Some([9u8; 32])).unwrap();
        assert!(session.home_dc_id().is_ok());
        // Opening the login gate must not fabricate an authorized session or
        // even a file: the first write happens only after a real login.
        assert!(!path.exists());
    }

    #[test]
    fn encrypted_session_round_trips_and_rejects_a_wrong_key() {
        let runtime = tokio::runtime::Runtime::new().unwrap();
        let path = temp_path();
        let key = [7u8; 32];
        let session = FileSession::open(&path, Some(key)).unwrap();
        runtime.block_on(session.set_home_dc_id(4)).unwrap();
        drop(session);

        let bytes = fs::read(&path).unwrap();
        assert!(bytes.starts_with(MAGIC));
        assert!(!String::from_utf8_lossy(&bytes).contains("home_dc"));

        let reopened = FileSession::open(&path, Some(key)).unwrap();
        assert_eq!(reopened.home_dc_id().unwrap(), 4);
        assert!(FileSession::open(&path, Some([8u8; 32])).is_err());
        let _ = fs::remove_file(path);
    }

    #[test]
    fn plaintext_session_is_migrated_on_the_next_write() {
        let runtime = tokio::runtime::Runtime::new().unwrap();
        let path = temp_path();
        fs::write(&path, serde_json::to_vec(&Snapshot::default()).unwrap()).unwrap();
        let key = [3u8; 32];
        let session = FileSession::open(&path, Some(key)).unwrap();
        runtime.block_on(session.set_home_dc_id(2)).unwrap();
        drop(session);
        assert!(fs::read(&path).unwrap().starts_with(MAGIC));
        let _ = fs::remove_file(path);
    }
}
