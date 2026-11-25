//! Repeatable host-side storage benchmark.
//!
//! ```text
//! cargo run --release -p ayu-storage --example bench
//! ```
//!
//! Seeds 500 dialogs and 10,000 messages, then reports wall-clock timings for
//! the hot paths used by the Android UI. This is intentionally dependency-free
//! so it can run on CI and on a developer machine without extra tooling.

use std::time::Instant;

use ayu_core::model::{ChatKind, ChatSummary, Message, MessageStatus};
use ayu_storage::Store;

const CHATS: i64 = 500;
const MESSAGES_PER_CHAT: i64 = 20;

fn chat(id: i64) -> ChatSummary {
    ChatSummary {
        id,
        kind: ChatKind::Private,
        title: format!("Dialog {id}"),
        last_message_preview: String::new(),
        last_message_ts: 0,
        last_message_id: 0,
        unread_count: 0,
        folder_ids: Vec::new(),
        pinned: id % 17 == 0,
        muted: false,
        archived: id % 23 == 0,
        avatar_color: 0xFF33_90EC,
    }
}

fn message(chat_id: i64, id: i64, text: String) -> Message {
    Message {
        id,
        chat_id,
        sender_id: Some(chat_id),
        sent_at: 1_700_000_000 + id,
        text,
        outgoing: id % 3 == 0,
        status: MessageStatus::Sent,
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
    }
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut store = Store::open_in_memory()?;

    let seed = Instant::now();
    for id in 1..=CHATS {
        store.upsert_chat(&chat(id), 1_700_000_000 + id)?;
    }
    let mut next_id = 1i64;
    for chat_id in 1..=CHATS {
        for index in 0..MESSAGES_PER_CHAT {
            let text = if index == 0 && chat_id % 50 == 0 {
                "repeatable needle for search".to_string()
            } else {
                format!("message {index} in dialog {chat_id}")
            };
            store.insert_message(&message(chat_id, next_id, text))?;
            next_id += 1;
        }
    }
    println!(
        "seed: {} chats, {} messages in {:?}",
        CHATS,
        next_id - 1,
        seed.elapsed()
    );

    let started = Instant::now();
    for offset in (0..CHATS).step_by(50) {
        let _ = store.list_dialogs(false, offset as u32, 50)?;
    }
    println!("dialog pages (10 x 50): {:?}", started.elapsed());

    let started = Instant::now();
    for chat_id in (1..=CHATS).step_by(50) {
        let page = store.load_messages(chat_id, None, 50)?;
        assert_eq!(page.messages.len(), MESSAGES_PER_CHAT as usize);
    }
    println!("message pages (10 x 50): {:?}", started.elapsed());

    let started = Instant::now();
    for _ in 0..1_000 {
        store.insert_message(&message(1, next_id, "burst message".into()))?;
        next_id += 1;
    }
    println!("message burst (1000 inserts): {:?}", started.elapsed());

    let started = Instant::now();
    let hits = store.search_messages("needle", 50)?;
    println!(
        "search 'needle': {} hits in {:?}",
        hits.len(),
        started.elapsed()
    );

    let started = Instant::now();
    for _ in 0..100 {
        let _ = store.quick_check()?;
    }
    println!("quick_check (100 x): {:?}", started.elapsed());
    Ok(())
}
