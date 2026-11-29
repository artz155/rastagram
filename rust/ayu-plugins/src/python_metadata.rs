//! Static metadata extraction for legacy exteraGram plugins.
//!
//! exteraGram reads metadata from the Python source at load time (its loader
//! uses Python's AST). Re-implementing a full Python parser for six constants is
//! unnecessary: the documented format requires **plain top-level assignments**
//! such as `__id__ = "hello_world"`, so a strict line parser is sufficient and
//! has a much smaller attack surface. Anything dynamic is rejected, exactly as
//! the original loader would reject it for metadata purposes.
//!
//! Supported keys (exteraGram SDK 1.4.4.3):
//! `__id__`, `__name__`, `__description__`, `__author__`, `__version__`,
//! `__icon__`, `__app_version__`, `__sdk_version__`, `__requirements__`,
//! `__category__`, and legacy `__min_version__`.
//!
//! The result is converted into an AyuRust [`Manifest`] with **no permissions**:
//! a legacy plugin must be re-reviewed before it can touch messages, storage or
//! the network.

use std::collections::BTreeMap;

use crate::error::{PluginError, PluginResult};
use crate::manifest::{Compatibility, Manifest, PluginRuntime};

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct PythonPluginMetadata {
    pub id: Option<String>,
    pub name: Option<String>,
    pub description: Option<String>,
    pub author: Option<String>,
    pub version: Option<String>,
    pub icon: Option<String>,
    pub app_version: Option<String>,
    pub sdk_version: Option<String>,
    pub min_version: Option<String>,
    pub requirements: Vec<String>,
    pub categories: Vec<String>,
}

impl PythonPluginMetadata {
    /// Converts legacy metadata into an AyuRust manifest for the given source
    /// path inside the package. Permissions stay empty by design.
    pub fn to_manifest(
        &self,
        entry_point: impl Into<String>,
        source: &str,
    ) -> PluginResult<Manifest> {
        let id = self.id.clone().ok_or_else(|| {
            PluginError::InvalidManifest("legacy plugin is missing __id__".into())
        })?;
        let name = self.name.clone().ok_or_else(|| {
            PluginError::InvalidManifest("legacy plugin is missing __name__".into())
        })?;
        if source.chars().any(|ch| ch == '\0') {
            return Err(PluginError::InvalidPackage(
                "python source contains a NUL byte".into(),
            ));
        }
        let manifest = Manifest {
            id,
            name,
            version: self.version.clone().unwrap_or_else(|| "1.0".into()),
            author: self.author.clone().unwrap_or_default(),
            description: self.description.clone().unwrap_or_default(),
            runtime: PluginRuntime::Python,
            entry_point: entry_point.into(),
            api_version: 1,
            permissions: Vec::new(),
            dependencies: Vec::new(),
            compatibility: Compatibility {
                min_ayu_version: None,
                extera_app_version: self
                    .app_version
                    .clone()
                    .or_else(|| self.min_version.clone().map(|value| format!(">={value}"))),
                extera_sdk_version: self.sdk_version.clone(),
            },
            icon: self.icon.clone(),
            categories: self.categories.clone(),
            python_requirements: self.requirements.clone(),
        };
        manifest.validate()?;
        Ok(manifest)
    }
}

/// Parses top-level `__key__ = value` assignments. Indented assignments,
/// expressions, f-strings and concatenations are ignored (the loader would not
/// see them as static metadata either).
pub fn parse_metadata(source: &str) -> PythonPluginMetadata {
    let mut values: BTreeMap<String, String> = BTreeMap::new();
    let mut lists: BTreeMap<String, Vec<String>> = BTreeMap::new();
    let mut triple: Option<&'static str> = None;

    for raw_line in source.lines().take(400) {
        let line = raw_line.trim_start();
        if let Some(delimiter) = triple {
            // Close the current docstring when the delimiter appears an odd
            // number of times (it may close and reopen, which is rare in docs).
            if line.matches(delimiter).count() % 2 == 1 {
                triple = None;
            }
            continue;
        }
        for delimiter in ["\"\"\"", "'''"] {
            if line.matches(delimiter).count() % 2 == 1 {
                triple = Some(delimiter);
                break;
            }
        }
        if triple.is_some() {
            // The opening line itself is not metadata.
            continue;
        }
        // Metadata must be a top-level assignment; indented lines belong to
        // classes/functions (and may be docstring content).
        if raw_line.starts_with([' ', '\t']) {
            continue;
        }
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let Some(rest) = line.strip_prefix("__") else {
            continue;
        };
        let Some((key, value)) = rest.split_once("__") else {
            continue;
        };
        let Some(value) = value.trim().strip_prefix('=') else {
            continue;
        };
        let value = strip_trailing_comment(value).trim();
        if let Some(string) = parse_string_literal(value) {
            values.insert(key.to_string(), string);
        } else if let Some(items) = parse_string_list(value) {
            lists.insert(key.to_string(), items);
        }
    }

    PythonPluginMetadata {
        id: values.remove("id"),
        name: values.remove("name"),
        description: values.remove("description"),
        author: values.remove("author"),
        version: values.remove("version"),
        icon: values.remove("icon"),
        app_version: values.remove("app_version"),
        sdk_version: values.remove("sdk_version"),
        min_version: values.remove("min_version"),
        requirements: lists.remove("requirements").unwrap_or_default(),
        categories: lists
            .remove("category")
            .or_else(|| values.remove("category").map(|value| vec![value]))
            .unwrap_or_default(),
    }
}

fn strip_trailing_comment(value: &str) -> &str {
    let mut in_string: Option<char> = None;
    let mut escaped = false;
    for (index, ch) in value.char_indices() {
        if let Some(quote) = in_string {
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == quote {
                in_string = None;
            }
            continue;
        }
        match ch {
            '\'' | '"' => in_string = Some(ch),
            '#' => return &value[..index],
            _ => {}
        }
    }
    value
}

fn parse_string_literal(value: &str) -> Option<String> {
    let value = value.trim();
    let quote = value.chars().next()?;
    if quote != '\'' && quote != '"' {
        return None;
    }
    let triple = value.starts_with(&quote.to_string().repeat(3));
    let (delimiter, inner) = if triple {
        (
            quote.to_string().repeat(3),
            value.strip_prefix(&quote.to_string().repeat(3))?,
        )
    } else {
        (quote.to_string(), value.strip_prefix(quote)?)
    };
    let inner = inner.strip_suffix(&delimiter)?.trim_end();
    if !triple && has_unescaped(inner, quote) {
        return None;
    }
    Some(unescape_python(inner))
}

fn has_unescaped(value: &str, quote: char) -> bool {
    let mut escaped = false;
    for ch in value.chars() {
        if escaped {
            escaped = false;
        } else if ch == '\\' {
            escaped = true;
        } else if ch == quote {
            return true;
        }
    }
    false
}

fn parse_string_list(value: &str) -> Option<Vec<String>> {
    let value = value.trim();
    let inner = value.strip_prefix('[')?.strip_suffix(']')?;
    if inner.trim().is_empty() {
        return Some(Vec::new());
    }
    let mut result = Vec::new();
    let mut current = String::new();
    let mut quote: Option<char> = None;
    let mut escaped = false;
    for ch in inner.chars() {
        if let Some(active) = quote {
            current.push(ch);
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == active {
                quote = None;
            }
            continue;
        }
        match ch {
            '\'' | '"' => {
                quote = Some(ch);
                current.push(ch);
            }
            ',' => {
                let item = parse_string_literal(current.trim())?;
                result.push(item);
                current.clear();
            }
            _ => current.push(ch),
        }
    }
    if !current.trim().is_empty() {
        result.push(parse_string_literal(current.trim())?);
    }
    Some(result)
}

fn unescape_python(value: &str) -> String {
    let mut output = String::with_capacity(value.len());
    let mut chars = value.chars();
    while let Some(ch) = chars.next() {
        if ch != '\\' {
            output.push(ch);
            continue;
        }
        match chars.next() {
            Some('n') => output.push('\n'),
            Some('t') => output.push('\t'),
            Some('r') => output.push('\r'),
            Some('\\') => output.push('\\'),
            Some('\'') => output.push('\''),
            Some('"') => output.push('"'),
            Some(other) => {
                output.push('\\');
                output.push(other);
            }
            None => output.push('\\'),
        }
    }
    output
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::permission::Permission;

    const DOCS_SAMPLE: &str = r#"
from base_plugin import BasePlugin

__id__ = "hello_world"
__name__ = "Hello World"
__description__ = "My first exteraGram plugin"
__author__ = "@yourUsername"
__version__ = "1.0.0"
__icon__ = "exteraPlugins/1"
__app_version__ = ">=12.5.1"
__sdk_version__ = ">=1.4.4.3"
__requirements__ = ["mpmath", "tinydb"]
__category__ = ["chats", "tools"]

class HelloWorldPlugin(BasePlugin):
    pass
"#;

    #[test]
    fn parses_documented_sample() {
        let metadata = parse_metadata(DOCS_SAMPLE);
        assert_eq!(metadata.id.as_deref(), Some("hello_world"));
        assert_eq!(metadata.name.as_deref(), Some("Hello World"));
        assert_eq!(metadata.version.as_deref(), Some("1.0.0"));
        assert_eq!(metadata.requirements, vec!["mpmath", "tinydb"]);
        assert_eq!(metadata.categories, vec!["chats", "tools"]);
        let manifest = metadata
            .to_manifest("plugins/hello_world.py", DOCS_SAMPLE)
            .unwrap();
        assert_eq!(manifest.id, "hello_world");
        assert!(manifest.permissions.is_empty());
        assert_eq!(manifest.python_requirements.len(), 2);
        assert_eq!(
            manifest.compatibility.extera_app_version.as_deref(),
            Some(">=12.5.1")
        );
    }

    #[test]
    fn ignores_indented_and_dynamic_metadata() {
        let source = r#"
def broken():
    __id__ = "nested"
__name__ = "Static"
__version__ = get_version()
"#;
        let metadata = parse_metadata(source);
        assert_eq!(metadata.id, None);
        assert_eq!(metadata.name.as_deref(), Some("Static"));
        assert_eq!(metadata.version, None);
        assert!(metadata.to_manifest("main.py", source).is_err());
    }

    #[test]
    fn legacy_min_version_maps_to_app_version() {
        let source = "__id__ = \"legacy\"\n__name__ = \"Legacy\"\n__min_version__ = \"11.0.0\"\n";
        let metadata = parse_metadata(source);
        let manifest = metadata.to_manifest("legacy.plugin", source).unwrap();
        assert_eq!(
            manifest.compatibility.extera_app_version.as_deref(),
            Some(">=11.0.0")
        );
    }

    #[test]
    fn invalid_ids_are_rejected_by_manifest_validation() {
        let source = "__id__ = \"my plugin\"\n__name__ = \"Bad\"\n";
        let metadata = parse_metadata(source);
        assert!(metadata.to_manifest("bad.py", source).is_err());
    }

    #[test]
    fn comments_inside_strings_are_kept() {
        let metadata = parse_metadata("__id__ = \"a_b\"  # id\n__name__ = \"A # B\"\n");
        assert_eq!(metadata.id.as_deref(), Some("a_b"));
        assert_eq!(metadata.name.as_deref(), Some("A # B"));
    }

    #[test]
    fn permissions_are_never_granted_implicitly() {
        let manifest = parse_metadata(DOCS_SAMPLE)
            .to_manifest("p.py", DOCS_SAMPLE)
            .unwrap();
        assert_eq!(manifest.permission_set().len(), 0);
        assert!(!manifest.permission_set().contains(Permission::Ui));
    }

    #[test]
    fn docstrings_at_column_zero_are_not_metadata() {
        let source = r#"
"""Module docs.
__id__ = "fake"
__name__ = "Fake"
"""

__id__ = "real_id"
__name__ = "Real"
"#;
        let metadata = parse_metadata(source);
        assert_eq!(metadata.id.as_deref(), Some("real_id"));
        assert_eq!(metadata.name.as_deref(), Some("Real"));
    }

    #[test]
    fn escaped_quotes_are_kept() {
        let source = "__id__ = \"quoted\"\n__name__ = \"say \\\"hi\\\"\"\n";
        let metadata = parse_metadata(source);
        assert_eq!(metadata.name.as_deref(), Some("say \"hi\""));
    }

    /// The bundled examples must stay installable: the parser reads them without
    /// executing code and the resulting manifest has the expected runtime.
    #[test]
    fn bundled_examples_parse() {
        let ping = include_str!(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../android/app/src/main/assets/plugins/ping.py"
        ));
        let status = include_str!(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../android/app/src/main/assets/plugins/server_status.py"
        ));
        let settings = include_str!(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../android/app/src/main/assets/plugins/settings_demo.py"
        ));
        for (source, id) in [
            (ping, "ping"),
            (status, "server_status"),
            (settings, "settings_demo"),
        ] {
            let metadata = parse_metadata(source);
            assert_eq!(metadata.id.as_deref(), Some(id));
            assert!(metadata.name.is_some(), "name missing for {id}");
            let manifest = metadata.to_manifest(format!("{id}.py"), source).unwrap();
            assert_eq!(manifest.runtime, crate::manifest::PluginRuntime::Python);
            assert!(manifest.permission_set().is_empty());
            assert_eq!(manifest.entry_point, format!("{id}.py"));
        }
    }
}
