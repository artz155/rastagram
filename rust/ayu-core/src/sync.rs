//! Update sequencing and bounded sync task planning.
//!
//! Telegram update containers carry a state vector (`pts`, `qts`, `date`,
//! `seq`). Applying an update without checking contiguity silently loses
//! messages, and applying duplicates twice corrupts unread counters. The
//! `SequenceGate` implements the documented rules:
//!
//! * an update with `pts_count == 0` does not advance state;
//! * `pts <= current` and covered by the current state → duplicate, drop;
//! * `pts == current + 1` → contiguous, apply and advance;
//! * `pts > current + 1` → gap, request `updates.getDifference` instead of
//!   applying;
//! * `seq != 0` and `seq != seq + 1` → gap (except a repeated seq).
//!
//! The gate is per account and per channel; channels have their own pts space,
//! which is why the caller keys gates by `channel_id`.

use std::collections::{BTreeSet, VecDeque};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct UpdateState {
    pub pts: i32,
    pub qts: i32,
    pub date: i32,
    pub seq: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ApplyResult {
    /// Update is contiguous; state has been advanced and it must be applied.
    Apply,
    /// Update was already applied (or is fully covered); drop it silently.
    Duplicate,
    /// A gap was detected. The caller must call `updates.getDifference` with
    /// the stored state and must not apply this update yet.
    Gap { expected_pts: i32, got_pts: i32 },
    /// `seq` discontinuity. Telegram documents this as a difference request.
    SeqGap { expected_seq: i32, got_seq: i32 },
}

pub struct SequenceGate {
    state: UpdateState,
}

impl SequenceGate {
    pub fn new(state: UpdateState) -> Self {
        Self { state }
    }

    pub fn state(&self) -> UpdateState {
        self.state
    }

    /// Replaces state after a successful `updates.getDifference` response.
    /// Rejects regressions so a stale response cannot rewind the client.
    pub fn restore(&mut self, state: UpdateState) -> bool {
        if state.pts < self.state.pts || state.date < self.state.date {
            return false;
        }
        self.state = state;
        true
    }

    pub fn accept(&mut self, pts: i32, pts_count: i32, seq: i32, date: i32) -> ApplyResult {
        if pts == 0 || pts_count < 0 {
            // Updates without a pts (e.g. typing, presence) are outside this
            // gate and are applied directly by their handlers.
            return ApplyResult::Apply;
        }
        let last_pts = self.state.pts;
        let last_seq = self.state.seq;

        if seq != 0 {
            if seq == last_seq {
                return ApplyResult::Duplicate;
            }
            if seq != last_seq.saturating_add(1) {
                return ApplyResult::SeqGap {
                    expected_seq: last_seq.saturating_add(1),
                    got_seq: seq,
                };
            }
        }

        if pts_count == 0 {
            // State-neutral update (read/mention deltas): applies, but must not
            // advance or compare `pts`, otherwise it is mistaken for a duplicate.
            // Sequence/date still advance so the next container is contiguous.
            self.state.seq = if seq != 0 { seq } else { self.state.seq };
            self.state.date = self.state.date.max(date);
            return ApplyResult::Apply;
        }

        let new_pts = pts.saturating_add(pts_count).saturating_sub(1);

        if self.state.pts == 0 {
            // First update after login/difference: anchor without applying a
            // gap check, because there is no known baseline yet.
            self.state.pts = new_pts.max(pts);
            self.state.seq = if seq != 0 { seq } else { self.state.seq };
            self.state.date = self.state.date.max(date);
            return ApplyResult::Apply;
        }

        if new_pts <= last_pts {
            return ApplyResult::Duplicate;
        }
        if pts <= last_pts {
            // Partially covered but extends beyond the known state: the tail is
            // contiguous, so advance and apply.
            self.state.pts = new_pts;
            self.state.date = self.state.date.max(date);
            self.state.seq = if seq != 0 { seq } else { self.state.seq };
            return ApplyResult::Apply;
        }
        if pts != last_pts.saturating_add(1) {
            return ApplyResult::Gap {
                expected_pts: last_pts.saturating_add(1),
                got_pts: pts,
            };
        }
        self.state.pts = new_pts;
        self.state.date = self.state.date.max(date);
        self.state.seq = if seq != 0 { seq } else { self.state.seq };
        ApplyResult::Apply
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Priority {
    /// Needed for the screen the user is looking at right now.
    Visible = 0,
    /// Needed soon (next screen, unread badge).
    Interactive = 1,
    /// Background synchronization while the app is foregrounded.
    Background = 2,
    /// Speculative work; cancelled when the app leaves foreground.
    Prefetch = 3,
}

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
pub enum SyncTaskKind {
    /// `updates.getDifference` — always highest priority: it unblocks all
    /// subsequent updates.
    Difference,
    DialogList,
    History {
        chat_id: i64,
    },
    Media {
        media_id: String,
    },
    PluginEvent {
        plugin_id: String,
    },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SyncTask {
    pub priority: Priority,
    pub kind: SyncTaskKind,
    /// Monotonic sequence assigned on enqueue; keeps FIFO inside a priority.
    pub enqueued_at: u64,
}

/// Bounded, deduplicating, priority queue for sync work.
///
/// There is no worker thread inside: the session driver calls `pop` when it is
/// ready to perform a request. This makes the queue trivially testable and
/// prevents "a task per message" thread explosions.
pub struct SyncQueue {
    capacity: usize,
    next_sequence: u64,
    tasks: Vec<SyncTask>,
    known: BTreeSet<SyncTaskKind>,
    paused: bool,
}

impl SyncQueue {
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(1),
            next_sequence: 0,
            tasks: Vec::new(),
            known: BTreeSet::new(),
            paused: false,
        }
    }

    pub fn len(&self) -> usize {
        self.tasks.len()
    }

    pub fn is_empty(&self) -> bool {
        self.tasks.is_empty()
    }

    /// Returns `false` when the task is a duplicate or the queue is full.
    pub fn push(&mut self, priority: Priority, kind: SyncTaskKind) -> bool {
        if self.paused || self.known.contains(&kind) || self.tasks.len() >= self.capacity {
            return false;
        }
        self.next_sequence += 1;
        self.known.insert(kind.clone());
        self.tasks.push(SyncTask {
            priority,
            kind,
            enqueued_at: self.next_sequence,
        });
        true
    }

    /// Removes and returns the most important task (lowest priority value,
    /// then oldest).
    pub fn pop(&mut self) -> Option<SyncTask> {
        let index = self
            .tasks
            .iter()
            .enumerate()
            .min_by_key(|(_, task)| (task.priority, task.enqueued_at))
            .map(|(index, _)| index)?;
        let task = self.tasks.remove(index);
        self.known.remove(&task.kind);
        Some(task)
    }

    /// Drops speculative work when the app is backgrounded. Interactive and
    /// visible tasks are kept.
    pub fn drop_prefetch(&mut self) -> usize {
        let before = self.tasks.len();
        self.tasks
            .retain(|task| task.priority != Priority::Prefetch);
        self.rebuild_known();
        before - self.tasks.len()
    }

    pub fn pause(&mut self) {
        self.paused = true;
        self.tasks.clear();
        self.known.clear();
    }

    pub fn resume(&mut self) {
        self.paused = false;
    }

    pub fn is_paused(&self) -> bool {
        self.paused
    }

    fn rebuild_known(&mut self) {
        self.known = self.tasks.iter().map(|t| t.kind.clone()).collect();
    }
}

/// Small bounded ring used by the UI to show recent sync activity without
/// unbounded growth.
pub struct RecentEvents<T> {
    capacity: usize,
    items: VecDeque<T>,
}

impl<T> RecentEvents<T> {
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(1),
            items: VecDeque::new(),
        }
    }

    pub fn push(&mut self, item: T) {
        if self.items.len() == self.capacity {
            self.items.pop_front();
        }
        self.items.push_back(item);
    }

    pub fn iter(&self) -> impl Iterator<Item = &T> {
        self.items.iter()
    }

    pub fn len(&self) -> usize {
        self.items.len()
    }

    pub fn is_empty(&self) -> bool {
        self.items.is_empty()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn gate(pts: i32) -> SequenceGate {
        SequenceGate::new(UpdateState {
            pts,
            qts: 0,
            date: 100,
            seq: 0,
        })
    }

    #[test]
    fn contiguous_updates_advance_state() {
        let mut gate = gate(10);
        assert_eq!(gate.accept(11, 1, 0, 101), ApplyResult::Apply);
        assert_eq!(gate.state().pts, 11);
        assert_eq!(gate.accept(12, 3, 0, 102), ApplyResult::Apply);
        assert_eq!(gate.state().pts, 14);
    }

    #[test]
    fn state_neutral_updates_apply_without_advancing() {
        let mut gate = gate(10);
        assert_eq!(gate.accept(10, 0, 0, 101), ApplyResult::Apply);
        assert_eq!(gate.state().pts, 10);
        assert_eq!(gate.accept(11, 1, 0, 102), ApplyResult::Apply);
    }

    #[test]
    fn duplicates_are_dropped() {
        let mut gate = gate(10);
        assert_eq!(gate.accept(10, 1, 0, 101), ApplyResult::Duplicate);
        assert_eq!(gate.accept(6, 5, 0, 101), ApplyResult::Duplicate);
        assert_eq!(gate.state().pts, 10);
    }

    #[test]
    fn gaps_are_reported_not_applied() {
        let mut gate = gate(10);
        assert_eq!(
            gate.accept(13, 1, 0, 110),
            ApplyResult::Gap {
                expected_pts: 11,
                got_pts: 13
            }
        );
        assert_eq!(gate.state().pts, 10);
    }

    #[test]
    fn seq_gap_is_reported() {
        let mut gate = gate(10);
        assert_eq!(
            gate.accept(11, 1, 7, 110),
            ApplyResult::SeqGap {
                expected_seq: 1,
                got_seq: 7
            }
        );
        assert_eq!(gate.accept(11, 1, 1, 110), ApplyResult::Apply);
        assert_eq!(gate.state().seq, 1);
    }

    #[test]
    fn restore_never_rewinds() {
        let mut gate = gate(50);
        gate.restore(UpdateState {
            pts: 40,
            ..Default::default()
        });
        assert_eq!(gate.state().pts, 50);
        assert!(gate.restore(UpdateState {
            pts: 60,
            date: 200,
            ..Default::default()
        }));
        assert_eq!(gate.state().pts, 60);
    }

    #[test]
    fn first_update_anchors_without_gap() {
        let mut gate = gate(0);
        assert_eq!(gate.accept(500, 1, 0, 1000), ApplyResult::Apply);
        assert_eq!(gate.state().pts, 500);
    }

    #[test]
    fn queue_prioritises_and_deduplicates() {
        let mut queue = SyncQueue::new(10);
        assert!(queue.push(
            Priority::Prefetch,
            SyncTaskKind::Media {
                media_id: "a".into()
            }
        ));
        assert!(queue.push(Priority::Visible, SyncTaskKind::History { chat_id: 1 }));
        assert!(!queue.push(Priority::Visible, SyncTaskKind::History { chat_id: 1 }));
        assert!(queue.push(Priority::Interactive, SyncTaskKind::DialogList));
        assert_eq!(
            queue.pop().unwrap().kind,
            SyncTaskKind::History { chat_id: 1 }
        );
        assert_eq!(queue.pop().unwrap().kind, SyncTaskKind::DialogList);
        assert_eq!(
            queue.pop().unwrap().kind,
            SyncTaskKind::Media {
                media_id: "a".into()
            }
        );
        assert!(queue.pop().is_none());
    }

    #[test]
    fn queue_drops_prefetch_on_background() {
        let mut queue = SyncQueue::new(10);
        queue.push(
            Priority::Prefetch,
            SyncTaskKind::Media {
                media_id: "a".into(),
            },
        );
        queue.push(Priority::Interactive, SyncTaskKind::DialogList);
        assert_eq!(queue.drop_prefetch(), 1);
        assert_eq!(queue.len(), 1);
        // Dedupe set must not keep a stale entry.
        assert!(queue.push(
            Priority::Prefetch,
            SyncTaskKind::Media {
                media_id: "a".into()
            }
        ));
    }

    #[test]
    fn paused_queue_accepts_nothing() {
        let mut queue = SyncQueue::new(4);
        queue.pause();
        assert!(!queue.push(Priority::Visible, SyncTaskKind::DialogList));
        assert!(queue.is_empty());
        queue.resume();
        assert!(queue.push(Priority::Visible, SyncTaskKind::DialogList));
    }

    #[test]
    fn recent_events_stay_bounded() {
        let mut events = RecentEvents::new(2);
        events.push(1);
        events.push(2);
        events.push(3);
        assert_eq!(events.iter().copied().collect::<Vec<_>>(), vec![2, 3]);
    }
}
