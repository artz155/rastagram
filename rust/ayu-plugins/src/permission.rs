use std::collections::BTreeSet;
use std::fmt;
use std::str::FromStr;

use serde::{Deserialize, Serialize};

use crate::error::PluginError;

/// Capabilities a plugin can request. Names are part of the public manifest ABI
/// and must stay stable.
///
/// Deliberately absent: access to the MTProto session, the authorization key,
/// the main SQLite connection, or arbitrary Java reflection. Those are host
/// internals, never delegated to plugins.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub enum Permission {
    #[serde(rename = "messages.read")]
    MessagesRead,
    #[serde(rename = "messages.send")]
    MessagesSend,
    #[serde(rename = "messages.modify")]
    MessagesModify,
    #[serde(rename = "messages.delete")]
    MessagesDelete,
    #[serde(rename = "chats.read")]
    ChatsRead,
    #[serde(rename = "chats.modify")]
    ChatsModify,
    #[serde(rename = "notifications")]
    Notifications,
    #[serde(rename = "media.read")]
    MediaRead,
    #[serde(rename = "storage")]
    Storage,
    #[serde(rename = "network")]
    Network,
    #[serde(rename = "ui")]
    Ui,
    #[serde(rename = "account.read")]
    AccountRead,
}

impl Permission {
    pub const ALL: [Permission; 12] = [
        Permission::MessagesRead,
        Permission::MessagesSend,
        Permission::MessagesModify,
        Permission::MessagesDelete,
        Permission::ChatsRead,
        Permission::ChatsModify,
        Permission::Notifications,
        Permission::MediaRead,
        Permission::Storage,
        Permission::Network,
        Permission::Ui,
        Permission::AccountRead,
    ];

    pub fn as_str(self) -> &'static str {
        match self {
            Permission::MessagesRead => "messages.read",
            Permission::MessagesSend => "messages.send",
            Permission::MessagesModify => "messages.modify",
            Permission::MessagesDelete => "messages.delete",
            Permission::ChatsRead => "chats.read",
            Permission::ChatsModify => "chats.modify",
            Permission::Notifications => "notifications",
            Permission::MediaRead => "media.read",
            Permission::Storage => "storage",
            Permission::Network => "network",
            Permission::Ui => "ui",
            Permission::AccountRead => "account.read",
        }
    }

    fn bit(self) -> u32 {
        1 << (self as u32)
    }

    /// Human-readable warning shown next to the switch in the install dialog.
    pub fn risk(self) -> Risk {
        match self {
            Permission::AccountRead | Permission::MessagesDelete | Permission::ChatsModify => {
                Risk::High
            }
            Permission::MessagesSend
            | Permission::MessagesModify
            | Permission::Network
            | Permission::Notifications => Risk::Medium,
            _ => Risk::Low,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Risk {
    Low,
    Medium,
    High,
}

impl FromStr for Permission {
    type Err = PluginError;

    fn from_str(value: &str) -> Result<Self, Self::Err> {
        Permission::ALL
            .into_iter()
            .find(|permission| permission.as_str() == value)
            .ok_or_else(|| PluginError::UnknownPermission(value.to_string()))
    }
}

impl fmt::Display for Permission {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(self.as_str())
    }
}

/// Compact set of granted permissions (12 bits today).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct PermissionSet(u32);

impl PermissionSet {
    pub fn empty() -> Self {
        Self(0)
    }

    pub fn all() -> Self {
        let mut set = Self::empty();
        for permission in Permission::ALL {
            set.insert(permission);
        }
        set
    }

    pub fn insert(&mut self, permission: Permission) {
        self.0 |= permission.bit();
    }

    pub fn remove(&mut self, permission: Permission) {
        self.0 &= !permission.bit();
    }

    pub fn contains(self, permission: Permission) -> bool {
        self.0 & permission.bit() != 0
    }

    pub fn is_empty(self) -> bool {
        self.0 == 0
    }

    /// Every permission in `required` is granted.
    pub fn allows_all(self, required: PermissionSet) -> bool {
        self.0 & required.0 == required.0
    }

    pub fn intersection(self, other: PermissionSet) -> PermissionSet {
        Self(self.0 & other.0)
    }

    pub fn iter(self) -> impl Iterator<Item = Permission> {
        Permission::ALL
            .into_iter()
            .filter(move |permission| self.contains(*permission))
    }

    pub fn len(self) -> usize {
        self.0.count_ones() as usize
    }

    /// Parses a list of names, deduplicating.
    pub fn parse_all<'a>(values: impl IntoIterator<Item = &'a str>) -> Result<Self, PluginError> {
        let mut set = Self::empty();
        let mut seen = BTreeSet::new();
        for value in values {
            let permission: Permission = value.parse()?;
            if seen.insert(permission) {
                set.insert(permission);
            }
        }
        Ok(set)
    }

    pub fn check(self, required: Permission) -> Result<(), PluginError> {
        if self.contains(required) {
            Ok(())
        } else {
            Err(PluginError::PermissionDenied(required.as_str().to_string()))
        }
    }
}

impl FromIterator<Permission> for PermissionSet {
    fn from_iter<T: IntoIterator<Item = Permission>>(iter: T) -> Self {
        let mut set = Self::empty();
        for permission in iter {
            set.insert(permission);
        }
        set
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn permission_names_roundtrip() {
        for permission in Permission::ALL {
            assert_eq!(
                permission.as_str().parse::<Permission>().unwrap(),
                permission
            );
        }
        assert!("account.session".parse::<Permission>().is_err());
    }

    #[test]
    fn set_operations_are_correct() {
        let mut set = PermissionSet::empty();
        set.insert(Permission::MessagesRead);
        set.insert(Permission::Storage);
        assert!(set.contains(Permission::MessagesRead));
        assert!(!set.contains(Permission::Network));
        assert_eq!(set.len(), 2);
        assert!(set.allows_all(
            [Permission::MessagesRead, Permission::Storage]
                .into_iter()
                .collect()
        ));
        set.remove(Permission::MessagesRead);
        assert!(!set.contains(Permission::MessagesRead));
        assert_eq!(PermissionSet::all().len(), Permission::ALL.len());
    }

    #[test]
    fn missing_permission_is_an_error() {
        let set = PermissionSet::empty();
        assert!(set.check(Permission::Ui).is_err());
    }

    #[test]
    fn parse_rejects_unknown_and_duplicates() {
        let parsed = PermissionSet::parse_all(["ui", "ui", "storage"]).unwrap();
        assert_eq!(parsed.len(), 2);
        assert!(PermissionSet::parse_all(["ui", "root"]).is_err());
    }
}
