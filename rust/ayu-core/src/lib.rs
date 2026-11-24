//! `ayu-core` — transport-agnostic domain logic for AyuRust.
//!
//! Rules enforced by this crate:
//! * no I/O, no threads, no timers — callers supply time and events;
//! * every component is independently testable and free of Android/FFI types;
//! * all decisions are explicit values (policies, plans, effects), so Kotlin and
//!   Rust cannot drift apart in behaviour.

pub mod cache;
pub mod error;
pub mod ghost;
pub mod lifecycle;
pub mod model;
pub mod pagination;
pub mod sync;

pub use error::{CoreError, CoreResult};

/// Semantic version of the Rust core, surfaced to the UI diagnostics screen.
pub const CORE_VERSION: &str = env!("CARGO_PKG_VERSION");
