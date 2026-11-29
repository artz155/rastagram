//! Dialog folder ("папка") definitions and membership rules.
//!
//! Telegram folders are a *client-side* filter: the server stores the rules and
//! the pinned/include/exclude peer lists, while every client decides which
//! dialogs belong to a folder. Keeping that decision here — pure, no network,
//! no I/O — makes it testable and keeps the Kotlin side free of filter logic.

use crate::RemoteDialog;

/// Longest folder title Telegram accepts, in characters.
pub const MAX_FOLDER_TITLE: usize = 32;
/// Longest emoticon Telegram accepts, in characters (emoji are code points).
pub const MAX_FOLDER_EMOTICON: usize = 8;
/// Telegram caps both the include and the exclude list at 100 peers.
pub const MAX_FOLDER_PEERS: usize = 100;
/// Folder `0` is "All chats" and folder `1` is the archive; the first real
/// dialog filter starts at 2.
pub const FIRST_FOLDER_ID: i64 = 2;
/// Dialog filter ids are one byte wide on the wire.
pub const LAST_FOLDER_ID: i64 = 255;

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

/// User input for creating or updating a folder.
///
/// `id == 0` means "create": the session allocates the next free id. Any id in
/// `2..=255` updates that folder in place. `1` (the archive) and out-of-range
/// values are rejected by [`FolderDraft::validate`]; folder `0` is never an
/// existing folder, it is only this create sentinel.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FolderDraft {
    pub id: i64,
    pub title: String,
    pub emoticon: Option<String>,
    /// Dialog ids (Bot API style, like everywhere else in the crate).
    pub include_peers: Vec<i64>,
    /// Dialog ids that always stay out, even when a type switch matches.
    pub exclude_peers: Vec<i64>,
}

/// Why a [`FolderDraft`] cannot be sent to Telegram.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum FolderError {
    #[error("folder title must be 1..={MAX_FOLDER_TITLE} characters")]
    TitleLength,
    #[error("folder emoticon must be at most {MAX_FOLDER_EMOTICON} characters")]
    EmoticonLength,
    #[error("folder cannot include more than {MAX_FOLDER_PEERS} chats")]
    TooManyIncludePeers,
    #[error("folder cannot exclude more than {MAX_FOLDER_PEERS} chats")]
    TooManyExcludePeers,
    #[error("folder {0} is reserved")]
    ReservedId(i64),
    #[error("no free folder id left")]
    NoFreeId,
}

impl FolderDraft {
    /// Validates and normalises the draft: trims the title, drops an empty
    /// emoticon and removes duplicate peer ids while keeping the input order.
    /// Returns a normalised copy so the caller keeps its input untouched.
    pub fn validate(&self) -> Result<Self, FolderError> {
        let mut draft = self.clone();
        draft.title = draft.title.trim().to_string();
        let title_len = draft.title.chars().count();
        if title_len == 0 || title_len > MAX_FOLDER_TITLE {
            return Err(FolderError::TitleLength);
        }
        draft.emoticon = draft
            .emoticon
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty());
        if let Some(emoticon) = &draft.emoticon {
            if emoticon.chars().count() > MAX_FOLDER_EMOTICON {
                return Err(FolderError::EmoticonLength);
            }
        }
        dedupe_peers(&mut draft.include_peers);
        dedupe_peers(&mut draft.exclude_peers);
        if draft.include_peers.len() > MAX_FOLDER_PEERS {
            return Err(FolderError::TooManyIncludePeers);
        }
        if draft.exclude_peers.len() > MAX_FOLDER_PEERS {
            return Err(FolderError::TooManyExcludePeers);
        }
        if draft.id != 0 && !(FIRST_FOLDER_ID..=LAST_FOLDER_ID).contains(&draft.id) {
            return Err(FolderError::ReservedId(draft.id));
        }
        Ok(draft)
    }
}

fn dedupe_peers(peers: &mut Vec<i64>) {
    let mut seen = std::collections::BTreeSet::new();
    peers.retain(|peer| seen.insert(*peer));
}

/// Smallest id a new folder may use, or `None` when all 2..=255 are taken.
pub fn next_folder_id(existing: &[i64]) -> Option<i64> {
    (FIRST_FOLDER_ID..=LAST_FOLDER_ID).find(|id| !existing.contains(id))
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

    fn draft() -> FolderDraft {
        FolderDraft {
            id: 0,
            title: "Work".into(),
            emoticon: None,
            include_peers: Vec::new(),
            exclude_peers: Vec::new(),
        }
    }

    #[test]
    fn a_valid_draft_is_trimmed_and_deduplicated() {
        let mut value = draft();
        value.title = "  Work  ".into();
        value.emoticon = Some("   ".into());
        value.include_peers = vec![10, 10, 20, 10];
        value.exclude_peers = vec![-100_123, -100_123];
        let validated = value.validate().unwrap();
        assert_eq!(validated.title, "Work");
        assert_eq!(validated.emoticon, None);
        assert_eq!(validated.include_peers, vec![10, 20]);
        assert_eq!(validated.exclude_peers, vec![-100_123]);
    }

    #[test]
    fn title_and_emoticon_limits_are_measured_in_characters() {
        let mut value = draft();
        value.title = "я".repeat(MAX_FOLDER_TITLE);
        assert!(value.validate().is_ok());

        value.title = "я".repeat(MAX_FOLDER_TITLE + 1);
        assert_eq!(value.validate(), Err(FolderError::TitleLength));

        let mut value = draft();
        value.title = "   ".into();
        assert_eq!(value.validate(), Err(FolderError::TitleLength));

        let mut value = draft();
        value.emoticon = Some("💼💼💼💼💼💼💼💼".into());
        assert!(value.validate().is_ok());
        value.emoticon = Some("💼💼💼💼💼💼💼💼💼".into());
        assert_eq!(value.validate(), Err(FolderError::EmoticonLength));
    }

    #[test]
    fn peer_lists_are_capped_at_one_hundred() {
        let mut value = draft();
        value.include_peers = (1..=MAX_FOLDER_PEERS as i64).collect();
        assert!(value.validate().is_ok());

        // Duplicates are normalised before the cap, exactly like the editor.
        value.include_peers = (1..=MAX_FOLDER_PEERS as i64).chain([1]).collect();
        assert!(value.validate().is_ok());

        let mut value = draft();
        value.include_peers = (1..=MAX_FOLDER_PEERS as i64 + 1).collect();
        assert_eq!(value.validate(), Err(FolderError::TooManyIncludePeers));

        let mut value = draft();
        value.exclude_peers = (1..=MAX_FOLDER_PEERS as i64 + 1).collect();
        assert_eq!(value.validate(), Err(FolderError::TooManyExcludePeers));
    }

    #[test]
    fn all_chats_and_the_archive_cannot_be_saved() {
        for id in [1, -1, LAST_FOLDER_ID + 1, 1000] {
            let mut value = draft();
            value.id = id;
            assert_eq!(value.validate(), Err(FolderError::ReservedId(id)));
        }
        let mut value = draft();
        value.id = FIRST_FOLDER_ID;
        assert!(value.validate().is_ok());
        let mut value = draft();
        value.id = LAST_FOLDER_ID;
        assert!(value.validate().is_ok());
        // 0 is the "create" sentinel, not a folder id.
        assert!(draft().validate().is_ok());
    }

    #[test]
    fn new_folders_take_the_lowest_free_id_above_the_reserved_ones() {
        assert_eq!(next_folder_id(&[]), Some(2));
        assert_eq!(next_folder_id(&[2, 4]), Some(3));
        assert_eq!(next_folder_id(&[0, 1]), Some(2));
        let full: Vec<i64> = (FIRST_FOLDER_ID..=LAST_FOLDER_ID).collect();
        assert_eq!(next_folder_id(&full), None);
    }
}
