use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::error::{PluginError, PluginResult};
use crate::permission::{Permission, PermissionSet};

/// Runtime that executes the plugin entry point.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PluginRuntime {
    /// CPython 3.11 via Chaquopy, in a separate process when the platform
    /// allows it. The host enforces permissions at the IPC boundary.
    Python,
    /// WebAssembly (wasm32-wasip1) hosted by wasmtime with fuel and memory
    /// limits; no ambient filesystem or network access.
    Wasm,
}

impl PluginRuntime {
    pub fn as_str(self) -> &'static str {
        match self {
            PluginRuntime::Python => "python",
            PluginRuntime::Wasm => "wasm",
        }
    }

    pub fn from_code(value: &str) -> Option<Self> {
        match value {
            "python" => Some(PluginRuntime::Python),
            "wasm" => Some(PluginRuntime::Wasm),
            _ => None,
        }
    }

    pub fn entry_extension(self) -> &'static str {
        match self {
            PluginRuntime::Python => "py",
            PluginRuntime::Wasm => "wasm",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct Compatibility {
    /// Minimum AyuRust version, e.g. "0.1.0".
    #[serde(default)]
    pub min_ayu_version: Option<String>,
    /// exteraGram app version expression from `__app_version__`.
    #[serde(default)]
    pub extera_app_version: Option<String>,
    /// exteraGram SDK version expression from `__sdk_version__`.
    #[serde(default)]
    pub extera_sdk_version: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PluginDependency {
    pub id: String,
    #[serde(default)]
    pub min_version: Option<String>,
    #[serde(default)]
    pub optional: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Manifest {
    pub id: String,
    pub name: String,
    #[serde(default = "default_version")]
    pub version: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub description: String,
    pub runtime: PluginRuntime,
    /// Relative path inside the package. Must stay inside the package root.
    pub entry_point: String,
    #[serde(default = "default_api_version")]
    pub api_version: u32,
    #[serde(default)]
    pub permissions: Vec<Permission>,
    #[serde(default)]
    pub dependencies: Vec<PluginDependency>,
    #[serde(default)]
    pub compatibility: Compatibility,
    /// Optional metadata mirrored from exteraGram (`__icon__`, `__category__`).
    #[serde(default)]
    pub icon: Option<String>,
    #[serde(default)]
    pub categories: Vec<String>,
    /// Python packages requested via `__requirements__`. Installed by the
    /// Python host into the plugin's private environment, never system-wide.
    #[serde(default)]
    pub python_requirements: Vec<String>,
}

fn default_version() -> String {
    "1.0".to_string()
}

fn default_api_version() -> u32 {
    1
}

impl Manifest {
    pub fn from_json(bytes: &[u8]) -> PluginResult<Self> {
        let manifest: Manifest = serde_json::from_slice(bytes)
            .map_err(|error| PluginError::InvalidManifest(error.to_string()))?;
        manifest.validate()?;
        Ok(manifest)
    }

    pub fn to_json(&self) -> PluginResult<Vec<u8>> {
        serde_json::to_vec_pretty(self)
            .map_err(|error| PluginError::InvalidManifest(error.to_string()))
    }

    pub fn validate(&self) -> PluginResult<()> {
        validate_id(&self.id)?;
        if self.name.trim().len() < 2 || self.name.len() > 96 {
            return Err(PluginError::InvalidManifest(
                "name must be 2..=96 characters".into(),
            ));
        }
        if !is_plain_version(&self.version) {
            return Err(PluginError::InvalidManifest(format!(
                "version {:?} must be a dotted numeric version (e.g. 1.2.3)",
                self.version
            )));
        }
        if self.api_version != 1 {
            return Err(PluginError::InvalidManifest(format!(
                "unsupported plugin api_version {}",
                self.api_version
            )));
        }
        validate_relative_path(&self.entry_point)?;
        let extension = std::path::Path::new(&self.entry_point)
            .extension()
            .and_then(|value| value.to_str())
            .unwrap_or_default();
        // Legacy exteraGram single-file plugins may use the `.plugin`
        // extension; on device they are renamed to `.py`. Both are Python.
        let extension_matches = extension == self.runtime.entry_extension()
            || (self.runtime == PluginRuntime::Python && extension == "plugin");
        if !extension_matches {
            return Err(PluginError::InvalidManifest(format!(
                "entry point {:?} must end with .{} for runtime {}",
                self.entry_point,
                self.runtime.entry_extension(),
                self.runtime.as_str()
            )));
        }
        for dependency in &self.dependencies {
            validate_id(&dependency.id)?;
            if dependency.id == self.id {
                return Err(PluginError::InvalidManifest(
                    "a plugin cannot depend on itself".into(),
                ));
            }
            if let Some(version) = &dependency.min_version {
                if !is_plain_version(version) {
                    return Err(PluginError::InvalidManifest(format!(
                        "dependency version {version:?} is not a plain version"
                    )));
                }
            }
        }
        if self.permissions.len() > 32 {
            return Err(PluginError::InvalidManifest(
                "too many permissions (max 32)".into(),
            ));
        }
        for requirement in &self.python_requirements {
            validate_python_requirement(requirement)?;
        }
        Ok(())
    }

    pub fn permission_set(&self) -> PermissionSet {
        self.permissions.iter().copied().collect()
    }

    pub fn dependencies(&self) -> BTreeMap<&str, &PluginDependency> {
        self.dependencies
            .iter()
            .map(|dependency| (dependency.id.as_str(), dependency))
            .collect()
    }
}

/// exteraGram id rule: 2-32 chars, starts with a letter, then latin letters,
/// digits, `_` or `-`.
pub fn validate_id(id: &str) -> PluginResult<()> {
    let bytes = id.as_bytes();
    if bytes.len() < 2 || bytes.len() > 32 {
        return Err(PluginError::InvalidId(format!(
            "{id:?} must be 2..=32 characters"
        )));
    }
    if !bytes[0].is_ascii_alphabetic() {
        return Err(PluginError::InvalidId(format!(
            "{id:?} must start with a latin letter"
        )));
    }
    if !bytes
        .iter()
        .all(|byte| byte.is_ascii_alphanumeric() || *byte == b'_' || *byte == b'-')
    {
        return Err(PluginError::InvalidId(format!(
            "{id:?} may contain only latin letters, digits, '_' and '-'"
        )));
    }
    Ok(())
}

/// Rejects absolute paths, parent traversal and Windows drive/UNC prefixes.
pub fn validate_relative_path(path: &str) -> PluginResult<()> {
    if path.is_empty() || path.len() > 256 {
        return Err(PluginError::UnsafePath(format!(
            "path length must be 1..=256: {path:?}"
        )));
    }
    if path.starts_with('/') || path.starts_with('\\') || path.contains(':') {
        return Err(PluginError::UnsafePath(path.to_string()));
    }
    for component in path.split(['/', '\\']) {
        if component.is_empty() || component == "." || component == ".." {
            return Err(PluginError::UnsafePath(path.to_string()));
        }
    }
    Ok(())
}

/// Accepts a conservative PEP 508-ish requirement without environment markers.
/// The Python host must still pass requirements as separate argv entries, never
/// through a shell.
fn validate_python_requirement(requirement: &str) -> PluginResult<()> {
    let trimmed = requirement.trim();
    if trimmed.is_empty() || trimmed.len() > 128 || trimmed.starts_with('-') {
        return Err(PluginError::InvalidManifest(format!(
            "invalid python requirement {requirement:?}"
        )));
    }
    let allowed = |ch: char| {
        ch.is_ascii_alphanumeric()
            || matches!(
                ch,
                '.' | '_'
                    | '-'
                    | '+'
                    | '['
                    | ']'
                    | '('
                    | ')'
                    | '<'
                    | '>'
                    | '='
                    | '!'
                    | '~'
                    | '*'
                    | ','
                    | ' '
            )
    };
    if !trimmed.chars().all(allowed) || trimmed.contains("--") {
        return Err(PluginError::InvalidManifest(format!(
            "python requirement {requirement:?} contains unsupported characters"
        )));
    }
    Ok(())
}

/// Accepts `1`, `1.2`, `1.2.3`, optionally with a `-suffix`/`+build`.
fn is_plain_version(version: &str) -> bool {
    let core = version.split(['-', '+']).next().unwrap_or_default();
    if core.is_empty() {
        return false;
    }
    let parts: Vec<&str> = core.split('.').collect();
    if parts.len() > 3 {
        return false;
    }
    parts
        .iter()
        .all(|part| !part.is_empty() && part.chars().all(|ch| ch.is_ascii_digit()))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn manifest() -> Manifest {
        Manifest {
            id: "hello_world".into(),
            name: "Hello World".into(),
            version: "1.0.0".into(),
            author: "test".into(),
            description: "test plugin".into(),
            runtime: PluginRuntime::Python,
            entry_point: "python/main.py".into(),
            api_version: 1,
            permissions: vec![Permission::MessagesRead],
            dependencies: vec![],
            compatibility: Compatibility::default(),
            icon: None,
            categories: vec![],
            python_requirements: vec![],
        }
    }

    #[test]
    fn valid_manifest_roundtrips() {
        let manifest = manifest();
        let json = manifest.to_json().unwrap();
        assert_eq!(Manifest::from_json(&json).unwrap(), manifest);
    }

    #[test]
    fn ids_follow_extera_rules() {
        for valid in ["ab", "hello_world", "MyPlugin", "a1-b2"] {
            assert!(validate_id(valid).is_ok(), "{valid}");
        }
        for invalid in [
            "a",
            "1abc",
            "my plugin",
            "my.plugin",
            "РїР»Р°РіРёРЅ",
            &"x".repeat(33),
        ] {
            assert!(validate_id(invalid).is_err(), "{invalid}");
        }
    }

    #[test]
    fn entry_point_must_match_runtime_and_stay_inside_package() {
        let mut manifest = manifest();
        manifest.entry_point = "../escape.py".into();
        assert!(manifest.validate().is_err());

        manifest.entry_point = "python/main.wasm".into();
        assert!(manifest.validate().is_err());

        manifest.entry_point = "python/main.py".into();
        manifest.runtime = PluginRuntime::Wasm;
        assert!(manifest.validate().is_err());
    }

    #[test]
    fn versions_are_strict() {
        for version in ["1", "1.2", "1.2.3", "2.0.0-beta.1"] {
            assert!(is_plain_version(version), "{version}");
        }
        for version in ["", "v1", "1.2.3.4", "1..2", "latest"] {
            assert!(!is_plain_version(version), "{version}");
        }
    }

    #[test]
    fn shipped_example_manifest_is_valid() {
        let bytes = include_bytes!("../../../plugins/examples/hello_ayurust/manifest.json");
        let manifest = Manifest::from_json(bytes).expect("example manifest must validate");
        assert_eq!(manifest.id, "hello_ayurust");
        assert!(manifest.permission_set().contains(Permission::MessagesRead));
    }

    #[test]
    fn python_requirements_reject_option_injection() {
        let mut manifest = manifest();
        for good in [
            "requests",
            "requests>=2.32",
            "PyYAML>=6,<7",
            "pkg[extra]==1.0",
        ] {
            manifest.python_requirements = vec![good.into()];
            assert!(manifest.validate().is_ok(), "{good}");
        }
        for bad in [
            "--index-url=http://evil",
            "-e /tmp/x",
            "pkg; os.system('x')",
            "pkg\nother",
        ] {
            manifest.python_requirements = vec![bad.into()];
            assert!(manifest.validate().is_err(), "{bad}");
        }
    }
}
