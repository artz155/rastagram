//! Application lifecycle state machine.
//!
//! The machine is **event-driven and time-free**: it never spawns timers or
//! loops. Android delivers visibility/network events and an occasional
//! `tick(now)`; the machine answers with a state and a list of effects. This is
//! what prevents the "always-on background service" pattern: when the state is
//! `Idle` nothing is scheduled and caches are released.
//!
//! Transitions:
//!
//! ```text
//!            visible                hidden + idle timeout
//! Foreground ────────► Background ───────────────────► Idle
//!     ▲                    │                             │
//!     │ visible            │ network lost                │ visible
//!     └────────────────────┴──────────► Reconnecting ◄───┘
//!                                          │ network restored
//!                                          └──► previous visible state
//! ```

use std::time::Duration;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LifecycleState {
    Foreground,
    Background,
    Idle,
    Reconnecting,
    Terminated,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LifecycleEffect {
    /// Start/continue update consumption and dialog sync.
    ResumeSync,
    /// Stop consuming updates now; keep the socket only if the OS allows it.
    PauseSync,
    /// Cancel prefetch jobs, media downloads and plugin timers.
    CancelBackgroundWork,
    /// Release non-essential caches (avatars, message windows, media).
    ReleaseCaches,
    /// Persist pending writes before the process may be killed.
    FlushPendingWrites,
    /// Ask the platform scheduler (WorkManager/one-shot) for a reconnect at the
    /// given delay. Never a periodic poll.
    ScheduleReconnect { delay: Duration },
    /// Cancel a previously scheduled reconnect because connectivity is back.
    CancelReconnect,
    /// Close the MTProto session when the process is going away.
    CloseNetwork,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LifecycleConfig {
    /// Time in background after which caches are released and work stops.
    pub idle_after: Duration,
    pub reconnect_base: Duration,
    pub reconnect_max: Duration,
    /// Ceiling for the reconnect attempt counter used in jitter computation.
    pub max_reconnect_attempts: u32,
}

impl Default for LifecycleConfig {
    fn default() -> Self {
        Self {
            // Ten minutes matches the point where Android is likely to freeze
            // the app anyway; releasing earlier loses nothing user-visible.
            idle_after: Duration::from_secs(10 * 60),
            reconnect_base: Duration::from_secs(2),
            reconnect_max: Duration::from_secs(5 * 60),
            max_reconnect_attempts: 10,
        }
    }
}

pub struct AppLifecycle {
    state: LifecycleState,
    config: LifecycleConfig,
    /// State to return to after connectivity is restored.
    state_before_network_loss: Option<LifecycleState>,
    last_visible_at: Option<Duration>,
    reconnect_attempts: u32,
}

impl AppLifecycle {
    pub fn new(config: LifecycleConfig) -> Self {
        Self {
            state: LifecycleState::Idle,
            config,
            state_before_network_loss: None,
            last_visible_at: None,
            reconnect_attempts: 0,
        }
    }

    pub fn state(&self) -> LifecycleState {
        self.state
    }

    pub fn config(&self) -> LifecycleConfig {
        self.config
    }

    pub fn reconnect_attempts(&self) -> u32 {
        self.reconnect_attempts
    }

    pub fn on_visible(&mut self, now: Duration) -> Vec<LifecycleEffect> {
        if self.state == LifecycleState::Terminated {
            return Vec::new();
        }
        self.last_visible_at = Some(now);
        self.reconnect_attempts = 0;
        let previous = self.state;
        self.state = LifecycleState::Foreground;
        let mut effects = Vec::new();
        if previous == LifecycleState::Reconnecting {
            effects.push(LifecycleEffect::CancelReconnect);
        }
        effects.push(LifecycleEffect::ResumeSync);
        effects
    }

    pub fn on_hidden(&mut self, now: Duration) -> Vec<LifecycleEffect> {
        if matches!(
            self.state,
            LifecycleState::Terminated | LifecycleState::Idle
        ) {
            return Vec::new();
        }
        self.last_visible_at.get_or_insert(now);
        if self.state == LifecycleState::Reconnecting {
            // Remember that the user left while offline. Restoring connectivity
            // must not report Foreground to a hidden app or cancel the idle path.
            if !matches!(
                self.state_before_network_loss,
                Some(LifecycleState::Background) | Some(LifecycleState::Idle)
            ) {
                self.state_before_network_loss = Some(LifecycleState::Background);
            }
            return vec![LifecycleEffect::CancelBackgroundWork];
        }
        self.state = LifecycleState::Background;
        vec![
            LifecycleEffect::PauseSync,
            LifecycleEffect::CancelBackgroundWork,
        ]
    }

    /// Called by the platform on a coarse schedule (not a loop). Returns
    /// `ReleaseCaches` exactly once when the idle threshold is crossed.
    pub fn tick(&mut self, now: Duration) -> Vec<LifecycleEffect> {
        if self.state != LifecycleState::Background {
            return Vec::new();
        }
        let Some(last_visible) = self.last_visible_at else {
            return Vec::new();
        };
        if now.saturating_sub(last_visible) >= self.config.idle_after {
            self.state = LifecycleState::Idle;
            return vec![
                LifecycleEffect::FlushPendingWrites,
                LifecycleEffect::ReleaseCaches,
            ];
        }
        Vec::new()
    }

    pub fn on_network_lost(&mut self, now: Duration) -> Vec<LifecycleEffect> {
        if matches!(
            self.state,
            LifecycleState::Terminated | LifecycleState::Reconnecting
        ) {
            return Vec::new();
        }
        self.last_visible_at.get_or_insert(now);
        self.state_before_network_loss = Some(self.state);
        self.state = LifecycleState::Reconnecting;
        self.reconnect_attempts = self.reconnect_attempts.saturating_add(1);
        let delay = reconnect_delay(self.config, self.reconnect_attempts.saturating_sub(1));
        vec![
            LifecycleEffect::PauseSync,
            LifecycleEffect::ScheduleReconnect { delay },
        ]
    }

    pub fn on_network_restored(&mut self) -> Vec<LifecycleEffect> {
        if self.state != LifecycleState::Reconnecting {
            return Vec::new();
        }
        self.reconnect_attempts = 0;
        let restored = match self.state_before_network_loss {
            Some(LifecycleState::Foreground) => LifecycleState::Foreground,
            Some(LifecycleState::Idle) => LifecycleState::Idle,
            // Background is the safe default: never wake the UI because a
            // socket happened to reconnect.
            _ => LifecycleState::Background,
        };
        self.state_before_network_loss = None;
        self.state = restored;
        match restored {
            LifecycleState::Foreground => {
                vec![
                    LifecycleEffect::CancelReconnect,
                    LifecycleEffect::ResumeSync,
                ]
            }
            _ => vec![LifecycleEffect::CancelReconnect],
        }
    }

    /// A reconnect attempt fired by the platform scheduler and failed.
    pub fn on_reconnect_attempt_failed(&mut self) -> Vec<LifecycleEffect> {
        if self.state != LifecycleState::Reconnecting {
            return Vec::new();
        }
        if self.reconnect_attempts >= self.config.max_reconnect_attempts {
            return Vec::new();
        }
        self.reconnect_attempts = self.reconnect_attempts.saturating_add(1);
        let delay = reconnect_delay(self.config, self.reconnect_attempts.saturating_sub(1));
        vec![LifecycleEffect::ScheduleReconnect { delay }]
    }

    pub fn on_terminate(&mut self) -> Vec<LifecycleEffect> {
        self.state = LifecycleState::Terminated;
        self.state_before_network_loss = None;
        vec![
            LifecycleEffect::PauseSync,
            LifecycleEffect::FlushPendingWrites,
            LifecycleEffect::ReleaseCaches,
            LifecycleEffect::CloseNetwork,
        ]
    }
}

/// Exponential backoff with deterministic jitter. Deterministic input makes the
/// benchmark and the unit tests reproducible; callers pass the attempt index.
pub fn reconnect_delay(config: LifecycleConfig, attempt: u32) -> Duration {
    let exponent = attempt.min(16);
    let base_ms = config.reconnect_base.as_millis() as u64;
    let capped_ms = base_ms
        .saturating_mul(1u64 << exponent)
        .min(config.reconnect_max.as_millis() as u64);
    // ±20% jitter derived from the attempt number (splitmix64 finaliser).
    let mut x = (attempt as u64).wrapping_add(0x9E37_79B9_7F4A_7C15);
    x = (x ^ (x >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    x = (x ^ (x >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    x ^= x >> 31;
    let jitter_percent = (x % 41) as i64 - 20;
    let jittered = (capped_ms as i64 * (100 + jitter_percent) / 100).max(0) as u64;
    Duration::from_millis(jittered)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn secs(value: u64) -> Duration {
        Duration::from_secs(value)
    }

    #[test]
    fn background_becomes_idle_only_after_threshold() {
        let mut machine = AppLifecycle::new(LifecycleConfig::default());
        machine.on_visible(secs(10));
        assert_eq!(
            machine.on_hidden(secs(20)),
            vec![
                LifecycleEffect::PauseSync,
                LifecycleEffect::CancelBackgroundWork
            ]
        );
        assert_eq!(machine.state(), LifecycleState::Background);
        assert!(machine.tick(secs(21)).is_empty());
        let effects = machine.tick(secs(20 + 600));
        assert_eq!(
            effects,
            vec![
                LifecycleEffect::FlushPendingWrites,
                LifecycleEffect::ReleaseCaches
            ]
        );
        assert_eq!(machine.state(), LifecycleState::Idle);
        assert!(machine.tick(secs(5000)).is_empty());
    }

    #[test]
    fn foreground_resumes_sync_and_resets_backoff() {
        let mut machine = AppLifecycle::new(LifecycleConfig::default());
        machine.on_visible(secs(1));
        machine.on_network_lost(secs(5));
        assert_eq!(machine.state(), LifecycleState::Reconnecting);
        let effects = machine.on_visible(secs(6));
        assert!(effects.contains(&LifecycleEffect::ResumeSync));
        assert!(effects.contains(&LifecycleEffect::CancelReconnect));
        assert_eq!(machine.reconnect_attempts(), 0);
        assert_eq!(machine.state(), LifecycleState::Foreground);
    }

    #[test]
    fn restore_from_background_does_not_wake_ui() {
        let mut machine = AppLifecycle::new(LifecycleConfig::default());
        machine.on_visible(secs(1));
        machine.on_hidden(secs(2));
        machine.on_network_lost(secs(3));
        let effects = machine.on_network_restored();
        assert_eq!(effects, vec![LifecycleEffect::CancelReconnect]);
        assert_eq!(machine.state(), LifecycleState::Background);
    }

    #[test]
    fn hiding_while_offline_keeps_the_app_backgrounded_after_restore() {
        let mut machine = AppLifecycle::new(LifecycleConfig::default());
        machine.on_visible(secs(1));
        machine.on_network_lost(secs(2));
        assert_eq!(machine.state(), LifecycleState::Reconnecting);
        // User backgrounds the app during the outage.
        machine.on_hidden(secs(3));
        assert_eq!(
            machine.on_network_restored(),
            vec![LifecycleEffect::CancelReconnect]
        );
        assert_eq!(machine.state(), LifecycleState::Background);
        let effects = machine.tick(secs(3 + 600));
        assert!(effects.contains(&LifecycleEffect::ReleaseCaches));
        assert_eq!(machine.state(), LifecycleState::Idle);
    }

    #[test]
    fn reconnect_backoff_is_bounded() {
        let config = LifecycleConfig::default();
        for attempt in 0..40 {
            let delay = reconnect_delay(config, attempt);
            assert!(delay >= Duration::from_millis(1600), "{delay:?}");
            assert!(delay <= Duration::from_millis(360_000), "{delay:?}");
        }
    }

    #[test]
    fn failed_attempts_stop_at_ceiling() {
        let mut machine = AppLifecycle::new(LifecycleConfig::default());
        machine.on_visible(secs(1));
        machine.on_network_lost(secs(2));
        let mut scheduled = 0;
        for _ in 0..50 {
            scheduled += machine.on_reconnect_attempt_failed().len();
        }
        assert_eq!(scheduled, 9);
        assert_eq!(
            machine.reconnect_attempts(),
            LifecycleConfig::default().max_reconnect_attempts
        );
    }

    #[test]
    fn terminated_is_terminal() {
        let mut machine = AppLifecycle::new(LifecycleConfig::default());
        machine.on_visible(secs(1));
        let effects = machine.on_terminate();
        assert!(effects.contains(&LifecycleEffect::CloseNetwork));
        assert!(machine.on_visible(secs(2)).is_empty());
        assert_eq!(machine.state(), LifecycleState::Terminated);
    }
}
