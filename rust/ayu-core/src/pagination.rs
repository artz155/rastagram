//! Paged history planning.
//!
//! The UI never receives a whole chat. It asks for a page, renders it, and the
//! window keeps at most `max_in_memory` message ids. `oldest_loaded_id` is kept
//! separately from the window so that paging remains correct even after the
//! window trimmed old entries.

use crate::model::{Message, MessagePage};
use crate::{CoreError, CoreResult};

pub const MAX_PAGE_SIZE: u16 = 100;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PageRequest {
    pub before_id: Option<i64>,
    pub limit: u16,
}

impl PageRequest {
    pub fn new(before_id: Option<i64>, limit: u16) -> CoreResult<Self> {
        if limit == 0 || limit > MAX_PAGE_SIZE {
            return Err(CoreError::OutOfRange(format!(
                "page size must be 1..={MAX_PAGE_SIZE}, got {limit}"
            )));
        }
        Ok(Self { before_id, limit })
    }

    pub fn first(limit: u16) -> CoreResult<Self> {
        Self::new(None, limit)
    }
}

/// Runtime window of one open chat.
#[derive(Debug, Clone)]
pub struct MessageWindow {
    chat_id: i64,
    max_in_memory: usize,
    /// Newest message id currently rendered (or loaded).
    newest_id: Option<i64>,
    /// Oldest message id still retained in memory.
    oldest_id: Option<i64>,
    /// Oldest id ever loaded; the cursor for the next older page.
    oldest_loaded_id: Option<i64>,
    ids: Vec<i64>,
    reached_start: bool,
    evicted: u64,
}

impl MessageWindow {
    pub fn new(chat_id: i64, max_in_memory: usize) -> Self {
        Self {
            chat_id,
            max_in_memory: max_in_memory.max(1),
            newest_id: None,
            oldest_id: None,
            oldest_loaded_id: None,
            ids: Vec::new(),
            reached_start: false,
            evicted: 0,
        }
    }

    pub fn chat_id(&self) -> i64 {
        self.chat_id
    }

    pub fn len(&self) -> usize {
        self.ids.len()
    }

    pub fn is_empty(&self) -> bool {
        self.ids.is_empty()
    }

    pub fn evicted(&self) -> u64 {
        self.evicted
    }

    pub fn newest_id(&self) -> Option<i64> {
        self.newest_id
    }

    pub fn oldest_id(&self) -> Option<i64> {
        self.oldest_id
    }

    pub fn oldest_loaded_id(&self) -> Option<i64> {
        self.oldest_loaded_id
    }

    pub fn reached_start(&self) -> bool {
        self.reached_start
    }

    /// Request for the next older page, or `None` when local history is
    /// exhausted or the page size is invalid.
    pub fn older_request(&self, limit: u16) -> Option<PageRequest> {
        if self.reached_start {
            return None;
        }
        match self.oldest_loaded_id {
            Some(before_id) => PageRequest::new(Some(before_id), limit).ok(),
            None => PageRequest::first(limit).ok(),
        }
    }

    /// Merges a page returned by storage/network. Messages must be ordered
    /// newest first. Idempotent: already-known ids are ignored.
    pub fn apply_page(&mut self, page: &MessagePage) {
        if page.messages.is_empty() {
            self.reached_start = page.reached_start;
            return;
        }
        for message in &page.messages {
            self.insert_id(message);
        }
        self.trim();
        if page.reached_start {
            self.reached_start = true;
        }
        self.recompute_bounds();
    }

    pub fn clear(&mut self) {
        self.ids.clear();
        self.recompute_bounds();
        // The cursor intentionally survives `clear`: callers that want a full
        // reset should call `reset`.
    }

    pub fn reset(&mut self) {
        self.ids.clear();
        self.newest_id = None;
        self.oldest_id = None;
        self.oldest_loaded_id = None;
        self.reached_start = false;
        self.evicted = 0;
    }

    fn insert_id(&mut self, message: &Message) {
        // Keep ids sorted descending for cheap bounds and duplicate detection
        // without allocating a map.
        if let Err(index) = self
            .ids
            .binary_search_by(|probe| probe.cmp(&message.id).reverse())
        {
            self.ids.insert(index, message.id);
        }
        // The paging cursor must survive window trimming: remember the oldest
        // id ever observed, not only the oldest one still retained.
        self.oldest_loaded_id = Some(match self.oldest_loaded_id {
            Some(existing) => existing.min(message.id),
            None => message.id,
        });
    }

    fn trim(&mut self) {
        while self.ids.len() > self.max_in_memory {
            self.ids.pop();
            self.evicted += 1;
        }
    }

    fn recompute_bounds(&mut self) {
        self.newest_id = self.ids.first().copied();
        self.oldest_id = self.ids.last().copied();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::MessageStatus;

    fn message(id: i64) -> Message {
        Message {
            id,
            chat_id: 10,
            sender_id: Some(1),
            sent_at: id,
            text: format!("m{id}"),
            outgoing: false,
            status: MessageStatus::Read,
            reply_to: None,
            media: None,
            deleted: false,
            edited: false,
            reactions: Vec::new(),
            markup: Vec::new(),
            entities: Vec::new(),
            reply_keyboard: None,
            forward_from_name: None,
            forward_from_id: None,
            sender_name: None,
            web_page: None,
            contact: None,
            dice: None,
            location: None,
        }
    }

    fn page(ids: &[i64], reached_start: bool) -> MessagePage {
        MessagePage {
            messages: ids.iter().map(|id| message(*id)).collect(),
            next_before_id: ids.last().copied(),
            reached_start,
        }
    }

    #[test]
    fn validates_page_size() {
        assert!(PageRequest::new(None, 0).is_err());
        assert!(PageRequest::new(None, 101).is_err());
        assert_eq!(
            PageRequest::new(Some(50), 20).unwrap(),
            PageRequest {
                before_id: Some(50),
                limit: 20
            }
        );
    }

    #[test]
    fn window_tracks_bounds_and_cursor() {
        let mut window = MessageWindow::new(10, 5);
        window.apply_page(&page(&[100, 99, 98], false));
        assert_eq!(window.newest_id(), Some(100));
        assert_eq!(window.oldest_id(), Some(98));
        assert_eq!(
            window.older_request(50),
            Some(PageRequest {
                before_id: Some(98),
                limit: 50
            })
        );
        window.apply_page(&page(&[97, 96], false));
        assert_eq!(window.oldest_loaded_id(), Some(96));
        assert_eq!(window.len(), 5);
        window.apply_page(&page(&[95, 94], false));
        // Window trimmed but the cursor still points at the real oldest page.
        assert_eq!(window.len(), 5);
        assert_eq!(window.oldest_id(), Some(96));
        assert_eq!(window.oldest_loaded_id(), Some(94));
        assert_eq!(window.evicted(), 2);
        window.apply_page(&page(&[93], true));
        assert_eq!(window.older_request(50), None);
    }

    #[test]
    fn duplicate_pages_are_idempotent() {
        let mut window = MessageWindow::new(10, 10);
        window.apply_page(&page(&[5, 4, 3], false));
        window.apply_page(&page(&[5, 4, 3], false));
        assert_eq!(window.len(), 3);
    }

    #[test]
    fn out_of_order_pages_keep_sorted_ids() {
        let mut window = MessageWindow::new(10, 10);
        window.apply_page(&page(&[10, 8], false));
        window.apply_page(&page(&[9, 7], false));
        assert_eq!(window.newest_id(), Some(10));
        assert_eq!(window.oldest_id(), Some(7));
        assert_eq!(window.len(), 4);
    }

    #[test]
    fn empty_page_marks_start() {
        let mut window = MessageWindow::new(10, 10);
        window.apply_page(&MessagePage::empty());
        assert!(window.reached_start());
        assert!(window.older_request(20).is_none());
    }
}
