//! In-memory registry of installed plugins.
//!
//! Persistence is delegated to the storage crate (`plugin_kv`); this module owns
//! the policy: what is installed, enabled, which capabilities are granted, how
//! many times a plugin crashed, and whether Safe Mode is active.
//!
//! Trust levels are assigned by the installer. Signature verification is not
//! implemented yet, so `Signed` must not be granted automatically by a future
//! installer without adding a verifier; it is an explicit operator decision.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::error::{PluginError, PluginResult};
use crate::manifest::Manifest;
use crate::permission::{Permission, PermissionSet};

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TrustLevel {
    /// Imported from an arbitrary file; high-risk capabilities are refused.
    Untrusted,
    /// User reviewed and approved the plugin. Not a cryptographic statement yet.
    Approved,
    /// Ships with AyuRust and was reviewed with the app.
    BuiltIn,
}

#[derive(Debug, Clone)]
pub struct InstalledPlugin {
    pub manifest: Manifest,
    pub trust: TrustLevel,
    pub enabled: bool,
    pub granted: PermissionSet,
    pub crash_count: u32,
    pub last_failure: Option<String>,
    /// Absolute path to the imported package, when known. Kept outside the
    /// manifest so the manifest stays portable.
    pub package_path: Option<String>,
}

impl InstalledPlugin {
    pub fn authorizes(&self, permission: Permission) -> bool {
        self.enabled && self.granted.contains(permission)
    }
}

pub struct PluginRegistry {
    plugins: BTreeMap<String, InstalledPlugin>,
    safe_mode: bool,
    /// Consecutive crashes after which a plugin is disabled automatically.
    max_crashes: u32,
}

#[derive(Serialize, Deserialize)]
struct RegistrySnapshot {
    plugins: Vec<PluginSnapshot>,
    safe_mode: bool,
    max_crashes: u32,
}

#[derive(Serialize, Deserialize)]
struct PluginSnapshot {
    manifest: Manifest,
    trust: TrustLevel,
    enabled: bool,
    granted: Vec<String>,
    crash_count: u32,
    last_failure: Option<String>,
    #[serde(default)]
    package_path: Option<String>,
}

impl Default for PluginRegistry {
    fn default() -> Self {
        Self::new()
    }
}

impl PluginRegistry {
    pub fn new() -> Self {
        Self {
            plugins: BTreeMap::new(),
            safe_mode: false,
            max_crashes: 3,
        }
    }

    pub fn with_max_crashes(max_crashes: u32) -> Self {
        let mut registry = Self::new();
        registry.max_crashes = max_crashes.max(1);
        registry
    }

    pub fn safe_mode(&self) -> bool {
        self.safe_mode
    }

    pub fn len(&self) -> usize {
        self.plugins.len()
    }

    pub fn is_empty(&self) -> bool {
        self.plugins.is_empty()
    }

    pub fn get(&self, id: &str) -> Option<&InstalledPlugin> {
        self.plugins.get(id)
    }

    pub fn iter(&self) -> impl Iterator<Item = (&str, &InstalledPlugin)> {
        self.plugins
            .iter()
            .map(|(id, plugin)| (id.as_str(), plugin))
    }

    /// Persists the registry as JSON. Used by the FFI layer's settings table;
    /// the plugin crate itself stays I/O-free.
    pub fn to_json(&self) -> PluginResult<String> {
        let snapshot = RegistrySnapshot {
            plugins: self
                .plugins
                .values()
                .map(|plugin| PluginSnapshot {
                    manifest: plugin.manifest.clone(),
                    trust: plugin.trust,
                    enabled: plugin.enabled,
                    granted: plugin
                        .granted
                        .iter()
                        .map(|p| p.as_str().to_string())
                        .collect(),
                    crash_count: plugin.crash_count,
                    last_failure: plugin.last_failure.clone(),
                    package_path: plugin.package_path.clone(),
                })
                .collect(),
            safe_mode: self.safe_mode,
            max_crashes: self.max_crashes,
        };
        serde_json::to_string(&snapshot)
            .map_err(|error| PluginError::InvalidManifest(format!("registry JSON: {error}")))
    }

    pub fn from_json(value: &str) -> PluginResult<Self> {
        let snapshot: RegistrySnapshot = serde_json::from_str(value)
            .map_err(|error| PluginError::InvalidManifest(format!("registry JSON: {error}")))?;
        let mut registry = Self::with_max_crashes(snapshot.max_crashes);
        registry.safe_mode = snapshot.safe_mode;
        for entry in snapshot.plugins {
            entry.manifest.validate()?;
            let granted = entry
                .granted
                .iter()
                .map(|name| name.parse::<Permission>())
                .collect::<PluginResult<PermissionSet>>()?;
            if !entry.manifest.permission_set().allows_all(granted) {
                return Err(PluginError::PermissionDenied(format!(
                    "{} has a grant it did not declare",
                    entry.manifest.id
                )));
            }
            let id = entry.manifest.id.clone();
            registry.plugins.insert(
                id,
                InstalledPlugin {
                    manifest: entry.manifest,
                    trust: entry.trust,
                    enabled: entry.enabled,
                    granted,
                    crash_count: entry.crash_count,
                    last_failure: entry.last_failure,
                    package_path: entry.package_path,
                },
            );
        }
        Ok(registry)
    }

    pub fn install(
        &mut self,
        manifest: Manifest,
        trust: TrustLevel,
        requested_grants: PermissionSet,
    ) -> PluginResult<()> {
        manifest.validate()?;
        if self.plugins.contains_key(&manifest.id) {
            return Err(PluginError::AlreadyInstalled(manifest.id));
        }
        let granted = self.filter_grants(&manifest, trust, requested_grants)?;
        self.plugins.insert(
            manifest.id.clone(),
            InstalledPlugin {
                manifest,
                trust,
                enabled: false,
                granted,
                crash_count: 0,
                last_failure: None,
                package_path: None,
            },
        );
        Ok(())
    }

    /// Replaces the manifest on update. Grants are narrowed to what the new
    /// manifest still requests; a plugin never gains capabilities silently.
    pub fn update(&mut self, manifest: Manifest) -> PluginResult<()> {
        manifest.validate()?;
        let existing = self
            .plugins
            .get(&manifest.id)
            .ok_or_else(|| PluginError::NotInstalled(manifest.id.clone()))?;
        let trust = existing.trust;
        let mut granted = existing.granted;
        for permission in Permission::ALL {
            if !manifest.permissions.contains(&permission) {
                granted.remove(permission);
            }
        }
        let granted = self.filter_grants(&manifest, trust, granted)?;
        let plugin = self.plugins.get_mut(&manifest.id).expect("checked above");
        plugin.manifest = manifest;
        plugin.granted = granted;
        plugin.crash_count = 0;
        plugin.last_failure = None;
        Ok(())
    }

    pub fn set_trust(&mut self, id: &str, trust: TrustLevel) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        plugin.trust = trust;
        Ok(())
    }

    pub fn uninstall(&mut self, id: &str) -> PluginResult<()> {
        self.plugins
            .remove(id)
            .map(|_| ())
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))
    }

    pub fn enable(&mut self, id: &str) -> PluginResult<()> {
        if self.safe_mode {
            return Err(PluginError::SafeMode);
        }
        let plugin = self
            .plugins
            .get(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        for dependency in &plugin.manifest.dependencies {
            if dependency.optional {
                continue;
            }
            match self.plugins.get(&dependency.id) {
                Some(installed)
                    if installed.enabled
                        && dependency.min_version.as_deref().is_none_or(|required| {
                            version_at_least(&installed.manifest.version, required)
                        }) => {}
                _ => {
                    return Err(PluginError::MissingDependency(format!(
                        "{} requires {} {}",
                        plugin.manifest.id,
                        dependency.id,
                        dependency.min_version.as_deref().unwrap_or("")
                    )))
                }
            }
        }
        self.plugins.get_mut(id).expect("checked").enabled = true;
        let plugin = self.plugins.get_mut(id).expect("checked");
        // Explicit re-enable after an auto-disable gives the plugin a fresh
        // crash budget; otherwise one more crash would disable it instantly.
        plugin.crash_count = 0;
        plugin.last_failure = None;
        Ok(())
    }

    pub fn disable(&mut self, id: &str) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        plugin.enabled = false;
        Ok(())
    }

    /// Records where the imported package lives. The registry stores the path
    /// verbatim; the caller is responsible for app-private placement.
    pub fn set_package_path(&mut self, id: &str, path: impl Into<String>) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        plugin.package_path = Some(path.into());
        Ok(())
    }

    pub fn grant(&mut self, id: &str, permission: Permission) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        if !plugin.manifest.permissions.contains(&permission) {
            return Err(PluginError::PermissionDenied(format!(
                "{} did not declare {permission}",
                plugin.manifest.id
            )));
        }
        if permission == Permission::AccountRead && plugin.trust == TrustLevel::Untrusted {
            return Err(PluginError::PermissionDenied(
                "account.read requires an approved plugin".into(),
            ));
        }
        if plugin.trust == TrustLevel::Untrusted
            && permission.risk() == crate::permission::Risk::High
        {
            return Err(PluginError::PermissionDenied(format!(
                "{permission} is high-risk and requires an approved plugin"
            )));
        }
        plugin.granted.insert(permission);
        Ok(())
    }

    pub fn revoke(&mut self, id: &str, permission: Permission) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        plugin.granted.remove(permission);
        Ok(())
    }

    /// Every host-side capability check goes through this method.
    pub fn authorize(&self, id: &str, permission: Permission) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        if !plugin.enabled {
            return Err(PluginError::Disabled(id.to_string()));
        }
        plugin.granted.check(permission)
    }

    /// A crashed plugin is disabled after [`Self::max_crashes`] failures. One
    /// faulty plugin must not take the client down (Safe Mode protects the
    /// whole host when many plugins fail, which the Android layer triggers by
    /// calling `enter_safe_mode`).
    pub fn record_crash(&mut self, id: &str, reason: impl Into<String>) -> PluginResult<()> {
        let max = self.max_crashes;
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        plugin.crash_count = plugin.crash_count.saturating_add(1);
        plugin.last_failure = Some(reason.into());
        if plugin.crash_count >= max {
            plugin.enabled = false;
        }
        Ok(())
    }

    /// Resets the crash budget after a period of healthy execution or after the
    /// user explicitly re-enables a fixed plugin.
    pub fn record_success(&mut self, id: &str) -> PluginResult<()> {
        let plugin = self
            .plugins
            .get_mut(id)
            .ok_or_else(|| PluginError::NotInstalled(id.to_string()))?;
        plugin.crash_count = 0;
        plugin.last_failure = None;
        Ok(())
    }

    pub fn enter_safe_mode(&mut self) {
        self.safe_mode = true;
        for plugin in self.plugins.values_mut() {
            plugin.enabled = false;
        }
    }

    pub fn exit_safe_mode(&mut self) {
        self.safe_mode = false;
    }

    fn filter_grants(
        &self,
        manifest: &Manifest,
        trust: TrustLevel,
        requested: PermissionSet,
    ) -> PluginResult<PermissionSet> {
        let declared = manifest.permission_set();
        if !declared.allows_all(requested) {
            return Err(PluginError::PermissionDenied(
                "grant contains a capability the manifest did not declare".into(),
            ));
        }
        let mut granted = requested.intersection(declared);
        if trust == TrustLevel::Untrusted {
            // File-imported plugins never receive high-risk capabilities, even
            // if the user tapped through the install dialog.
            for permission in Permission::ALL {
                if permission.risk() == crate::permission::Risk::High {
                    granted.remove(permission);
                }
            }
        }
        Ok(granted)
    }
}

/// Compares dotted numeric versions, ignoring pre-release/build suffixes. Used
/// only for plugin dependency checks, not for security decisions.
fn version_at_least(installed: &str, required: &str) -> bool {
    fn parts(value: &str) -> Vec<u64> {
        value
            .split(['-', '+'])
            .next()
            .unwrap_or_default()
            .split('.')
            .map(|part| part.parse::<u64>().unwrap_or(0))
            .collect()
    }
    let mut installed = parts(installed);
    let mut required = parts(required);
    let len = installed.len().max(required.len());
    installed.resize(len, 0);
    required.resize(len, 0);
    installed >= required
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::manifest::{Compatibility, PluginDependency, PluginRuntime};

    fn manifest(id: &str, permissions: Vec<Permission>) -> Manifest {
        Manifest {
            id: id.into(),
            name: format!("Plugin {id}"),
            version: "1.0.0".into(),
            author: String::new(),
            description: String::new(),
            runtime: PluginRuntime::Python,
            entry_point: "python/main.py".into(),
            api_version: 1,
            permissions,
            dependencies: vec![],
            compatibility: Compatibility::default(),
            icon: None,
            categories: vec![],
            python_requirements: vec![],
        }
    }

    #[test]
    fn install_then_enable_requires_explicit_grant() {
        let mut registry = PluginRegistry::new();
        let grants = [Permission::MessagesRead].into_iter().collect();
        registry
            .install(
                manifest("demo", vec![Permission::MessagesRead, Permission::Ui]),
                TrustLevel::Approved,
                grants,
            )
            .unwrap();
        registry.enable("demo").unwrap();
        assert!(registry.authorize("demo", Permission::MessagesRead).is_ok());
        assert!(registry.authorize("demo", Permission::Ui).is_err());
    }

    #[test]
    fn undeclared_grant_is_rejected() {
        let mut registry = PluginRegistry::new();
        let grants = [Permission::Network].into_iter().collect();
        let error = registry
            .install(
                manifest("demo", vec![Permission::Ui]),
                TrustLevel::Approved,
                grants,
            )
            .unwrap_err();
        assert!(matches!(error, PluginError::PermissionDenied(_)));
    }

    #[test]
    fn untrusted_plugins_never_receive_account_read() {
        let mut registry = PluginRegistry::new();
        let grants = [Permission::AccountRead].into_iter().collect();
        registry
            .install(
                manifest("demo", vec![Permission::AccountRead]),
                TrustLevel::Untrusted,
                grants,
            )
            .unwrap();
        registry.enable("demo").unwrap();
        assert!(registry.get("demo").unwrap().granted.is_empty());
        assert!(registry.grant("demo", Permission::AccountRead).is_err());
    }

    #[test]
    fn untrusted_plugins_never_receive_high_risk_grants() {
        let mut registry = PluginRegistry::new();
        let declared = vec![
            Permission::MessagesDelete,
            Permission::ChatsModify,
            Permission::MessagesRead,
        ];
        let requested = declared.iter().copied().collect();
        registry
            .install(manifest("demo", declared), TrustLevel::Untrusted, requested)
            .unwrap();
        let granted = registry.get("demo").unwrap().granted;
        assert!(granted.contains(Permission::MessagesRead));
        assert!(!granted.contains(Permission::MessagesDelete));
        assert!(!granted.contains(Permission::ChatsModify));
    }

    #[test]
    fn dependency_minimum_version_is_enforced() {
        let mut registry = PluginRegistry::new();
        let mut parent = manifest("parent", vec![]);
        parent.version = "1.2.0".into();
        registry
            .install(parent, TrustLevel::Approved, PermissionSet::empty())
            .unwrap();
        registry.enable("parent").unwrap();

        let mut child = manifest("child", vec![]);
        child.dependencies.push(PluginDependency {
            id: "parent".into(),
            min_version: Some("1.3.0".into()),
            optional: false,
        });
        registry
            .install(child, TrustLevel::Approved, PermissionSet::empty())
            .unwrap();
        assert!(matches!(
            registry.enable("child"),
            Err(PluginError::MissingDependency(_))
        ));
        assert!(version_at_least("1.10.0", "1.9.9"));
        assert!(!version_at_least("1.9.9", "1.10.0"));
    }

    #[test]
    fn successful_runs_reset_the_crash_budget() {
        let mut registry = PluginRegistry::with_max_crashes(2);
        registry
            .install(
                manifest("demo", vec![]),
                TrustLevel::Approved,
                PermissionSet::empty(),
            )
            .unwrap();
        registry.enable("demo").unwrap();
        registry.record_crash("demo", "first").unwrap();
        registry.record_success("demo").unwrap();
        registry.record_crash("demo", "second").unwrap();
        assert!(registry.get("demo").unwrap().enabled);
        assert_eq!(registry.get("demo").unwrap().crash_count, 1);
    }

    #[test]
    fn re_enabling_after_auto_disable_resets_the_crash_budget() {
        let mut registry = PluginRegistry::with_max_crashes(1);
        registry
            .install(
                manifest("demo", vec![]),
                TrustLevel::Approved,
                PermissionSet::empty(),
            )
            .unwrap();
        registry.enable("demo").unwrap();
        registry.record_crash("demo", "boom").unwrap();
        assert!(!registry.get("demo").unwrap().enabled);
        registry.enable("demo").unwrap();
        assert_eq!(registry.get("demo").unwrap().crash_count, 0);
        registry.record_crash("demo", "boom again").unwrap();
        assert!(!registry.get("demo").unwrap().enabled);
    }

    #[test]
    fn crashes_disable_the_plugin() {
        let mut registry = PluginRegistry::with_max_crashes(2);
        registry
            .install(
                manifest("demo", vec![]),
                TrustLevel::Approved,
                PermissionSet::empty(),
            )
            .unwrap();
        registry.enable("demo").unwrap();
        registry.record_crash("demo", "panic 1").unwrap();
        assert!(registry.get("demo").unwrap().enabled);
        registry.record_crash("demo", "panic 2").unwrap();
        assert!(!registry.get("demo").unwrap().enabled);
        assert_eq!(registry.get("demo").unwrap().crash_count, 2);
    }

    #[test]
    fn dependencies_must_be_enabled() {
        let mut registry = PluginRegistry::new();
        let mut plugin = manifest("child", vec![]);
        plugin.dependencies.push(PluginDependency {
            id: "parent".into(),
            min_version: None,
            optional: false,
        });
        registry
            .install(plugin, TrustLevel::Approved, PermissionSet::empty())
            .unwrap();
        assert!(matches!(
            registry.enable("child"),
            Err(PluginError::MissingDependency(_))
        ));
        registry
            .install(
                manifest("parent", vec![]),
                TrustLevel::Approved,
                PermissionSet::empty(),
            )
            .unwrap();
        registry.enable("parent").unwrap();
        registry.enable("child").unwrap();
    }

    #[test]
    fn update_never_grants_new_permissions() {
        let mut registry = PluginRegistry::new();
        registry
            .install(
                manifest("demo", vec![Permission::MessagesRead, Permission::Ui]),
                TrustLevel::Approved,
                [Permission::MessagesRead, Permission::Ui]
                    .into_iter()
                    .collect(),
            )
            .unwrap();
        let mut next = manifest("demo", vec![Permission::MessagesRead, Permission::Network]);
        next.version = "1.1.0".into();
        registry.update(next).unwrap();
        let installed = registry.get("demo").unwrap();
        assert!(installed.granted.contains(Permission::MessagesRead));
        assert!(!installed.granted.contains(Permission::Ui));
        assert!(!installed.granted.contains(Permission::Network));
    }

    #[test]
    fn safe_mode_disables_everything_and_blocks_enable() {
        let mut registry = PluginRegistry::new();
        registry
            .install(
                manifest("demo", vec![]),
                TrustLevel::Approved,
                PermissionSet::empty(),
            )
            .unwrap();
        registry.enable("demo").unwrap();
        registry.enter_safe_mode();
        assert!(registry.safe_mode());
        assert!(!registry.get("demo").unwrap().enabled);
        assert!(matches!(
            registry.enable("demo"),
            Err(PluginError::SafeMode)
        ));
        registry.exit_safe_mode();
        registry.enable("demo").unwrap();
    }

    #[test]
    fn uninstall_removes_registration() {
        let mut registry = PluginRegistry::new();
        registry
            .install(
                manifest("demo", vec![]),
                TrustLevel::Approved,
                PermissionSet::empty(),
            )
            .unwrap();
        registry.uninstall("demo").unwrap();
        assert!(registry.is_empty());
        assert!(registry.uninstall("demo").is_err());
    }
}

#[cfg(test)]
mod persistence_tests {
    use super::*;
    use crate::manifest::PluginRuntime;

    fn manifest() -> Manifest {
        Manifest {
            id: "persisted".into(),
            name: "Persisted".into(),
            version: "1.0.0".into(),
            author: String::new(),
            description: String::new(),
            runtime: PluginRuntime::Wasm,
            entry_point: "rust/plugin.wasm".into(),
            api_version: 1,
            permissions: vec![Permission::MessagesRead],
            dependencies: vec![],
            compatibility: Default::default(),
            icon: None,
            categories: vec![],
            python_requirements: vec![],
        }
    }

    #[test]
    fn registry_round_trips_grants_and_flags() {
        let mut registry = PluginRegistry::new();
        registry
            .install(
                manifest(),
                TrustLevel::Approved,
                [Permission::MessagesRead].into_iter().collect(),
            )
            .unwrap();
        registry.enable("persisted").unwrap();
        let json = registry.to_json().unwrap();
        let mut restored = PluginRegistry::from_json(&json).unwrap();
        let plugin = restored.get("persisted").unwrap();
        assert!(plugin.enabled);
        assert!(plugin.granted.contains(Permission::MessagesRead));
        restored.disable("persisted").unwrap();
        assert!(!restored.get("persisted").unwrap().enabled);
    }

    #[test]
    fn corrupted_or_undeclared_grants_are_rejected() {
        assert!(PluginRegistry::from_json("not json").is_err());
        let json = r#"{"plugins":[{"manifest":{"id":"bad","name":"Bad plugin","version":"1.0","author":"","description":"","runtime":"wasm","entry_point":"rust/plugin.wasm","api_version":1,"permissions":["ui"],"dependencies":[],"compatibility":{},"icon":null,"categories":[],"python_requirements":[]},"trust":"approved","enabled":true,"granted":["network"],"crash_count":0,"last_failure":null}],"safe_mode":false,"max_crashes":3}"#;
        assert!(PluginRegistry::from_json(json).is_err());
    }
}
