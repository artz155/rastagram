//! Dialog folder ("папка") definitions and membership rules.
//!
//! Telegram folders are a *client-side* filter: the server stores the rules and
//! the pinned/include/exclude peer lists, while every client decides which
//! dialogs belong to a folder. Keeping that decision here — pure, no network,
//! no I/O — makes it testable and keeps the Kotlin side free of filter logic.

use crate::RemoteDialog;

/// One folder as defined by the account owner.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteFolder {
    pub id: i64,
    pub title: String,
    pub emoticon: Option<String>,
    /// Position in the tab strip; smaller renders first.
    pub sort_order: i64,
    pub pinned_peers: Vec<i64>,
    pub include_peers: Vec<i64>,
    pub exclude_peers: Vec<i64>,
    pub contacts: bool,
    pub non_contacts: bool,
    pub groups: bool,
    pub broadcasts: bool,
    pub bots: bool,
    pub exclude_muted: bool,
    pub exclude_read: bool,
    pub exclude_archived: bool,
}

impl RemoteFolder {
    /// Whether `dialog` belongs to this folder.
    ///
    /// Order matters: explicit exclusions always win, explicit inclusions beat
    /// the type switches, and the type switches are evaluated by chat kind.
    pub fn matches(&self, dialog: &RemoteDialog) -> bool {
        let chat_id = dialog.chat_id;
        if self.exclude_peers.contains(&chat_id) {
            return false;
        }
        if self.exclude_archived && dialog.archived {
            return false;
        }
        if self.exclude_muted && dialog.muted {
            return false;
        }
        if self.exclude_read && dialog.unread_count == 0 {
            return false;
        }
        if self.pinned_peers.contains(&chat_id) || self.include_peers.contains(&chat_id) {
            return true;
        }
        if dialog.is_group {
            return self.groups;
        }
        if dialog.is_broadcast {
            return self.broadcasts;
        }
        if dialog.is_bot {
            return self.bots || (self.non_contacts && !dialog.is_contact);
        }
        if dialog.is_contact {
            self.contacts
        } else {
            self.non_contacts
        }
    }
}

/// Folder ids `dialog` belongs to, in folder order.
pub fn folder_ids_for(folders: &[RemoteFolder], dialog: &RemoteDialog) -> Vec<i64> {
    folders
        .iter()
        .filter(|folder| folder.matches(dialog))
        .map(|folder| folder.id)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn folder(id: i64) -> RemoteFolder {
        RemoteFolder {
            id,
            title: format!("folder {id}"),
            emoticon: None,
            sort_order: 0,
            pinned_peers: Vec::new(),
            include_peers: Vec::new(),
            exclude_peers: Vec::new(),
            contacts: false,
            non_contacts: false,
            groups: false,
            broadcasts: false,
            bots: false,
            exclude_muted: false,
            exclude_read: false,
            exclude_archived: false,
        }
    }

    fn dialog(chat_id: i64) -> RemoteDialog {
        RemoteDialog {
            chat_id,
            kind: crate::RemoteChatKind::Private,
            title: format!("chat {chat_id}"),
            unread_count: 0,
            pinned: false,
            archived: false,
            muted: false,
            is_bot: false,
            is_contact: false,
            is_group: false,
            is_broadcast: false,
            last_message: None,
        }
    }

    #[test]
    fn include_pinned_and_exclude_peers_are_absolute() {
        let mut f = folder(2);
        f.include_peers = vec![10];
        f.pinned_peers = vec![11];
        f.exclude_peers = vec![12];
        // Included even though no type switch matches.
        assert!(f.matches(&dialog(10)));
        assert!(f.matches(&dialog(11)));
        // Excluded even though the same folder type would include it.
        f.non_contacts = true;
        assert!(!f.matches(&dialog(12)));
        assert!(f.matches(&dialog(13)));
    }

    #[test]
    fn type_switches_follow_chat_kind() {
        let mut f = folder(3);
        f.groups = true;
        f.broadcasts = true;
        f.bots = true;
        f.non_contacts = true;

        let mut group = dialog(20);
        group.kind = crate::RemoteChatKind::Group;
        group.is_group = true;
        assert!(f.matches(&group));

        let mut channel = dialog(30);
        channel.kind = crate::RemoteChatKind::Channel;
        channel.is_broadcast = true;
        assert!(f.matches(&channel));

        let mut bot = dialog(40);
        bot.is_bot = true;
        assert!(f.matches(&bot));

        let mut contact = dialog(50);
        contact.is_contact = true;
        assert!(
            !f.matches(&contact),
            "contacts are not enabled in this folder"
        );

        f.contacts = true;
        assert!(f.matches(&contact));
    }

    #[test]
    fn exclusions_filter_by_state() {
        let mut f = folder(4);
        f.non_contacts = true;
        f.exclude_muted = true;
        f.exclude_read = true;
        f.exclude_archived = true;

        let mut muted = dialog(60);
        muted.muted = true;
        assert!(!f.matches(&muted));

        let mut read = dialog(61);
        read.unread_count = 0;
        assert!(!f.matches(&read));

        read.unread_count = 3;
        assert!(f.matches(&read));

        let mut archived = dialog(62);
        archived.archived = true;
        assert!(!f.matches(&archived));
    }

    #[test]
    fn membership_lists_every_matching_folder() {
        let mut a = folder(5);
        a.non_contacts = true;
        let mut b = folder(6);
        b.include_peers = vec![70];
        let c = folder(7);
        let folders = vec![a, b, c];
        assert_eq!(folder_ids_for(&folders, &dialog(70)), vec![5, 6]);
        assert_eq!(folder_ids_for(&folders, &dialog(71)), vec![5]);
    }
}
