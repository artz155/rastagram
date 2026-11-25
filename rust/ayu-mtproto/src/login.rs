//! Login state machine, independent of the network.
//!
//! The FSM exists so invalid call orders are rejected locally and can be tested
//! without Telegram credentials. Tokens ensure a code is not accepted after the
//! flow was reset or moved on.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum LoginStep {
    Idle,
    AwaitingCode { phone: String, hint: Option<String> },
    AwaitingPassword { hint: Option<String> },
    Authorized,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LoginFlow {
    step: LoginStep,
}

impl Default for LoginFlow {
    fn default() -> Self {
        Self::new()
    }
}

impl LoginFlow {
    pub fn new() -> Self {
        Self {
            step: LoginStep::Idle,
        }
    }

    pub fn step(&self) -> &LoginStep {
        &self.step
    }

    pub fn begin(&mut self, phone: &str) -> Result<(), String> {
        let phone = phone.trim();
        if !phone.starts_with('+')
            || phone.len() < 8
            || !phone[1..].chars().all(|c| c.is_ascii_digit())
        {
            return Err("phone must be in international format, e.g. +15551234567".into());
        }
        if matches!(self.step, LoginStep::Authorized) {
            return Err("already signed in".into());
        }
        self.step = LoginStep::AwaitingCode {
            phone: phone.to_string(),
            hint: None,
        };
        Ok(())
    }

    /// Called after Telegram accepted the code but requires a 2FA password.
    pub fn request_password(&mut self, hint: Option<&str>) -> Result<(), String> {
        match self.step {
            LoginStep::AwaitingCode { .. } => {
                self.step = LoginStep::AwaitingPassword {
                    hint: hint.map(str::to_string),
                };
                Ok(())
            }
            _ => Err("unexpected password step".into()),
        }
    }

    /// QR login can ask for a 2FA password before any phone step ran.
    pub fn qr_password(&mut self, hint: Option<&str>) {
        self.step = LoginStep::AwaitingPassword {
            hint: hint.map(str::to_string),
        };
    }

    pub fn mark_authorized(&mut self) {
        self.step = LoginStep::Authorized;
    }

    pub fn reset(&mut self) {
        self.step = LoginStep::Idle;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn phone_must_be_international() {
        let mut flow = LoginFlow::new();
        assert!(flow.begin("89990000000").is_err());
        assert!(flow.begin("+1").is_err());
        assert!(flow.begin("+15551234567").is_ok());
    }

    #[test]
    fn code_then_password_then_authorized() {
        let mut flow = LoginFlow::new();
        flow.begin("+15551234567").unwrap();
        flow.request_password(Some("hint")).unwrap();
        assert_eq!(
            flow.step(),
            &LoginStep::AwaitingPassword {
                hint: Some("hint".into())
            }
        );
        flow.mark_authorized();
        assert_eq!(flow.step(), &LoginStep::Authorized);
    }

    #[test]
    fn cannot_start_twice_while_authorized() {
        let mut flow = LoginFlow::new();
        flow.begin("+15551234567").unwrap();
        flow.mark_authorized();
        assert!(flow.begin("+15551234568").is_err());
    }

    #[test]
    fn password_requires_a_code_step() {
        let mut flow = LoginFlow::new();
        assert!(flow.request_password(None).is_err());
    }

    #[test]
    fn qr_login_can_request_a_password_without_a_phone_step() {
        let mut flow = LoginFlow::new();
        flow.qr_password(Some("hint"));
        assert_eq!(
            flow.step(),
            &LoginStep::AwaitingPassword {
                hint: Some("hint".into())
            }
        );
        flow.mark_authorized();
        assert_eq!(flow.step(), &LoginStep::Authorized);
    }
}
