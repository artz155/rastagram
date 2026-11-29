//! QR ("link a desktop device") login state that never touches the network.
//!
//! Telegram hands out a `tg://login?token=...` payload that stays valid for a
//! short window (usually 30 seconds). The same payload must be kept while it is
//! valid: re-exporting on every poll would rotate the code under the user's
//! camera. This module owns that lifetime and the status vocabulary shared with
//! the FFI and the Kotlin UI; [`crate::TelegramSession`] only performs the RPCs.
//!
//! The state is deliberately free of `grammers` types so the rules are testable
//! on a host without credentials or a socket.

use serde::{Deserialize, Serialize};

/// How long before the expiry the app must call `auth.exportLoginToken` again.
///
/// The QR code is refreshed a few seconds early so a slow UI frame or a scan
/// started at the last moment still sees a token the server accepts.
pub const QR_REFRESH_MARGIN_SECS: i64 = 5;

/// One exported login token, ready to be drawn as a QR code.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct QrToken {
    /// Raw `auth.loginToken.token`, base64url-encoded into [`Self::url`].
    pub token: Vec<u8>,
    /// `tg://login?token=<base64url>` payload for the QR image.
    pub url: String,
    /// Unix timestamp after which Telegram rejects the token.
    pub expires_at: i64,
    /// Identity of the whole login attempt.
    ///
    /// The MTProto envelope (`msg_id`) is minted by `grammers` per request, so
    /// this id is what we keep stable ourselves: it survives token refreshes,
    /// diagnostics and the DC migration, and lets a caller tell two concurrent
    /// QR logins apart.
    pub random_id: i64,
}

impl QrToken {
    /// Placeholder returned when the account is already signed in or is still
    /// migrating to another data centre: there is no code to show, but the
    /// caller should keep polling for the status.
    pub fn none(random_id: i64) -> Self {
        Self {
            token: Vec::new(),
            url: String::new(),
            expires_at: 0,
            random_id,
        }
    }

    pub fn is_empty(&self) -> bool {
        self.token.is_empty()
    }
}

/// Result of one `auth.exportLoginToken` / `auth.importLoginToken` round.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum QrStatus {
    /// The code is on screen and the phone has not confirmed it yet.
    Waiting,
    /// The phone confirmed the login; the session is authorised.
    Success,
    /// The account lives on another data centre; the token must be imported
    /// there. The UI shows a short notice and starts the code again.
    Migrate { dc_id: i32 },
    /// The account has two-step verification enabled; the normal password form
    /// finishes the login.
    Password { hint: Option<String> },
    /// Telegram rejected the token as expired; export a fresh one.
    Expired,
}

impl QrStatus {
    /// Stable wire format used by the FFI (`telegram_login_qr_poll`).
    pub fn code(&self) -> String {
        match self {
            QrStatus::Waiting => "waiting".to_string(),
            QrStatus::Success => "success".to_string(),
            QrStatus::Migrate { dc_id } => format!("migrate:{dc_id}"),
            QrStatus::Password { .. } => "password".to_string(),
            QrStatus::Expired => "expired".to_string(),
        }
    }

    /// Parses [`Self::code`]; the password hint is only known to the session,
    /// so `"password"` round-trips with an empty hint.
    pub fn parse(code: &str) -> Option<Self> {
        let code = code.trim();
        match code {
            "waiting" => Some(QrStatus::Waiting),
            "success" => Some(QrStatus::Success),
            "password" => Some(QrStatus::Password { hint: None }),
            "expired" => Some(QrStatus::Expired),
            other => other
                .strip_prefix("migrate:")
                .and_then(|dc| dc.parse::<i32>().ok())
                .map(|dc_id| QrStatus::Migrate { dc_id }),
        }
    }

    /// Only a confirmed login ends the QR flow; migration and 2FA continue it.
    pub fn is_terminal(&self) -> bool {
        matches!(self, QrStatus::Success)
    }
}

/// A token that Telegram told us to import on another data centre.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MigrateTo {
    pub dc_id: i32,
    pub token: Vec<u8>,
}

/// Everything kept for the duration of one QR login.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QrSession {
    token: Vec<u8>,
    url: String,
    expires_at: i64,
    random_id: i64,
    except_ids: Vec<i64>,
    migrate: Option<MigrateTo>,
}

impl QrSession {
    pub fn new(random_id: i64, token: Vec<u8>, expires_at: i64, except_ids: Vec<i64>) -> Self {
        let url = qr_login_url(&token);
        Self {
            token,
            url,
            expires_at,
            random_id,
            except_ids,
            migrate: None,
        }
    }

    /// Snapshot handed to the UI. The token bytes are copied because the
    /// caller keeps them across polls while the session may refresh them.
    pub fn exported(&self) -> QrToken {
        QrToken {
            token: self.token.clone(),
            url: self.url.clone(),
            expires_at: self.expires_at,
            random_id: self.random_id,
        }
    }

    /// Unix timestamp at which the code must be re-exported (`expires - 5s`).
    pub fn refresh_at(&self) -> i64 {
        self.expires_at.saturating_sub(QR_REFRESH_MARGIN_SECS)
    }

    /// `true` while the current code may still be shown without re-exporting.
    pub fn is_fresh(&self, now: i64) -> bool {
        now < self.refresh_at()
    }

    pub fn should_refresh(&self, now: i64) -> bool {
        !self.is_fresh(now)
    }

    /// Replaces the payload after a poll returned a rotated token, keeping the
    /// login identity (and any pending migration) intact.
    pub fn replace_token(&mut self, token: Vec<u8>, expires_at: i64) {
        self.url = qr_login_url(&token);
        self.token = token;
        self.expires_at = expires_at;
    }

    pub fn token(&self) -> &[u8] {
        &self.token
    }

    pub fn url(&self) -> &str {
        &self.url
    }

    pub fn expires_at(&self) -> i64 {
        self.expires_at
    }

    pub fn random_id(&self) -> i64 {
        self.random_id
    }

    pub fn except_ids(&self) -> &[i64] {
        &self.except_ids
    }

    pub fn set_migrate(&mut self, dc_id: i32, token: Vec<u8>) {
        self.migrate = Some(MigrateTo { dc_id, token });
    }

    pub fn migrate(&self) -> Option<&MigrateTo> {
        self.migrate.as_ref()
    }

    pub fn clear_migrate(&mut self) {
        self.migrate = None;
    }
}

/// Payload encoded into the QR code: `tg://login?token=<base64url>`.
pub fn qr_login_url(token: &[u8]) -> String {
    use base64::Engine;
    let encoded = base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(token);
    format!("tg://login?token={encoded}")
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: i64 = 1_700_000_000;

    fn session() -> QrSession {
        QrSession::new(42, vec![0x01, 0x02, 0x03], NOW + 30, vec![7])
    }

    #[test]
    fn payload_is_url_safe_base64_without_padding() {
        assert_eq!(qr_login_url(&[0x01, 0x02, 0x03]), "tg://login?token=AQID");
        // 0xfb 0xff maps to '-' and '_' in the URL-safe alphabet, never '+' '/'.
        assert_eq!(qr_login_url(&[0xfb, 0xff]), "tg://login?token=-_8");
    }

    #[test]
    fn refresh_happens_five_seconds_before_expiry() {
        assert_eq!(session().refresh_at(), NOW + 25);
    }

    #[test]
    fn token_is_reused_until_the_refresh_window() {
        // Well inside the window and exactly at the refresh point minus one.
        assert!(session().is_fresh(NOW));
        assert!(session().is_fresh(NOW + 24));
        assert!(!session().should_refresh(NOW + 24));
    }

    #[test]
    fn token_needs_refresh_inside_the_margin() {
        assert!(session().should_refresh(NOW + 25));
        assert!(session().should_refresh(NOW + 29));
    }

    #[test]
    fn token_is_stale_after_expiry() {
        assert!(session().should_refresh(NOW + 30));
        assert!(session().should_refresh(NOW + 3_600));
    }

    #[test]
    fn a_rotated_token_keeps_the_login_identity() {
        let mut session = session();
        let before = session.exported();
        session.replace_token(vec![0x04, 0x05], NOW + 60);
        let after = session.exported();
        assert_eq!(before.random_id, after.random_id);
        assert_eq!(after.token, vec![0x04, 0x05]);
        assert_eq!(after.url, qr_login_url(&[0x04, 0x05]));
        assert_eq!(after.expires_at, NOW + 60);
        assert_eq!(session.except_ids(), &[7]);
    }

    #[test]
    fn migrate_token_is_kept_until_cleared() {
        let mut session = session();
        assert!(session.migrate().is_none());
        session.set_migrate(2, vec![9, 9]);
        let migrate = session.migrate().expect("stored");
        assert_eq!(migrate.dc_id, 2);
        assert_eq!(migrate.token, vec![9, 9]);
        // The QR payload itself is untouched: the token is not lost.
        assert_eq!(session.token(), &[0x01, 0x02, 0x03]);
        session.clear_migrate();
        assert!(session.migrate().is_none());
    }

    #[test]
    fn status_codes_round_trip() {
        for status in [
            QrStatus::Waiting,
            QrStatus::Success,
            QrStatus::Password { hint: None },
            QrStatus::Expired,
        ] {
            assert_eq!(QrStatus::parse(&status.code()), Some(status));
        }
    }

    #[test]
    fn migrate_status_carries_the_dc() {
        assert_eq!(QrStatus::Migrate { dc_id: 4 }.code(), "migrate:4");
        assert_eq!(
            QrStatus::parse("migrate:4"),
            Some(QrStatus::Migrate { dc_id: 4 })
        );
        assert_eq!(QrStatus::parse("migrate:nope"), None);
        assert_eq!(QrStatus::parse(""), None);
    }

    #[test]
    fn only_success_ends_the_login() {
        assert!(QrStatus::Success.is_terminal());
        assert!(!QrStatus::Waiting.is_terminal());
        assert!(!QrStatus::Expired.is_terminal());
        assert!(!QrStatus::Migrate { dc_id: 2 }.is_terminal());
        assert!(!QrStatus::Password { hint: None }.is_terminal());
    }

    #[test]
    fn empty_placeholder_has_no_code_to_draw() {
        let placeholder = QrToken::none(42);
        assert!(placeholder.is_empty());
        assert_eq!(placeholder.expires_at, 0);
        assert_eq!(placeholder.random_id, 42);
    }
}
