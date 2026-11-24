//! Plugin system foundation for AyuRust.
//!
//! Implemented in this milestone (Level 1 compatibility):
//! * `.ayup` package inspection (ZIP, manifest, entry point, size/path limits);
//! * static metadata parsing of legacy exteraGram `.py`/`.plugin` files;
//! * a capability-based permission model with per-plugin grants;
//! * a registry with enable/disable, dependency checks and Safe Mode;
//! * runtime-neutral manifests shared by the Python and WASM hosts.
//!
//! NOT implemented yet (Stage 3 remainder):
//! * executing untrusted Python (Chaquopy host process);
//! * executing WASM (wasmtime instance with fuel/memory limits);
//! * signature verification (packages are inspected but not trusted);
//! * Elyx archives and the full exteraGram `BasePlugin` ABI.
//!
//! The module has no I/O apart from reading an in-memory ZIP, so it is fully
//! unit-testable on any platform.

pub mod elyx;
pub mod error;
pub mod manifest;
pub mod package;
pub mod permission;
pub mod python_metadata;
pub mod registry;
pub mod signature;

pub use error::{PluginError, PluginResult};
pub use manifest::{Compatibility, Manifest, PluginDependency, PluginRuntime};
pub use permission::{Permission, PermissionSet};
pub use registry::{InstalledPlugin, PluginRegistry, TrustLevel};
