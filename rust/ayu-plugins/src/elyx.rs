//! Level 1 import for structured Elyx archives (`.elyx`, `.eaf`).
//!
//! Elyx is a ZIP with a `refmap.yml` mapping the archive layout to metadata,
//! entry module, assets and strings. This module only reads metadata: it does
//! not execute Python and grants no permissions. The resulting manifest feeds
//! the same installer, registry and Safe Mode as `.ayup`.

use std::collections::BTreeMap;
use std::io::{Cursor, Read};

use zip::ZipArchive;

use crate::error::{PluginError, PluginResult};
use crate::manifest::{
    validate_relative_path, Compatibility, Manifest, PluginDependency, PluginRuntime,
};
use crate::package::{
    Package, MAX_ENTRIES, MAX_ENTRY_SOURCE, MAX_MANIFEST, MAX_SINGLE_FILE, MAX_TOTAL_UNCOMPRESSED,
};

pub fn inspect_elyx(bytes: &[u8]) -> PluginResult<Package> {
    if bytes.len() > MAX_TOTAL_UNCOMPRESSED as usize * 2 {
        return Err(PluginError::ArchiveLimit(format!(
            "compressed package is {} bytes",
            bytes.len()
        )));
    }
    let mut archive = ZipArchive::new(Cursor::new(bytes))
        .map_err(|error| PluginError::InvalidPackage(format!("not a valid ZIP: {error}")))?;
    if archive.len() > MAX_ENTRIES {
        return Err(PluginError::ArchiveLimit(format!(
            "{} entries exceeds {MAX_ENTRIES}",
            archive.len()
        )));
    }

    let mut files = Vec::with_capacity(archive.len());
    let mut total = 0u64;
    let mut signature_present = false;
    for index in 0..archive.len() {
        let file = archive
            .by_index(index)
            .map_err(|error| PluginError::InvalidPackage(error.to_string()))?;
        let name = file
            .name()
            .map_err(|error| PluginError::InvalidPackage(error.to_string()))?
            .to_string();
        validate_relative_path(name.trim_end_matches('/'))?;
        if file.is_dir() {
            continue;
        }
        if file.size() > MAX_SINGLE_FILE {
            return Err(PluginError::ArchiveLimit(format!(
                "{name} is {} bytes (max {MAX_SINGLE_FILE})",
                file.size()
            )));
        }
        total = total.saturating_add(file.size());
        if total > MAX_TOTAL_UNCOMPRESSED {
            return Err(PluginError::ArchiveLimit(format!(
                "uncompressed size exceeds {MAX_TOTAL_UNCOMPRESSED}"
            )));
        }
        if let Some(mode) = file.unix_mode() {
            let file_type = mode & 0o170000;
            if file_type != 0 && file_type != 0o100000 {
                return Err(PluginError::InvalidPackage(format!(
                    "{name} is not a regular file"
                )));
            }
        }
        if name == "signature" || name == "signature.sig" || name == "signature.json" {
            signature_present = true;
        }
        files.push(name);
    }

    let refmap_path = ["refmap.yaml", "refmap.yml", "refmap.json"]
        .into_iter()
        .find(|name| files.iter().any(|file| file == name));
    let refmap = match refmap_path {
        Some(path) => parse_mapping(&read_entry(&mut archive, path, MAX_MANIFEST)?)?,
        None => BTreeMap::new(),
    };

    let meta_path = refmap
        .get("metainfo")
        .cloned()
        .or_else(|| {
            ["metainfo.yaml", "metainfo.yml", "metainfo.json"]
                .into_iter()
                .find(|name| files.iter().any(|file| file == name))
                .map(str::to_string)
        })
        .ok_or_else(|| {
            PluginError::InvalidManifest("Elyx archive has no refmap/metainfo metadata file".into())
        })?;
    let meta_text = read_entry(&mut archive, &meta_path, MAX_MANIFEST)?;
    let meta = parse_mapping(&meta_text)?;
    let requires = parse_requires(&meta_text);

    let id = required(&meta, "id")?;
    if !valid_elyx_id(&id) {
        return Err(PluginError::InvalidId(format!(
            "{id:?} must be 2..=32 ASCII letters, digits or '_' and start with a letter"
        )));
    }
    let name = required(&meta, "name")?;
    let version = meta
        .get("version")
        .cloned()
        .filter(|value| !value.is_empty())
        .unwrap_or_else(|| "1.0.0".into());
    let entry_point = refmap
        .get("main")
        .cloned()
        .unwrap_or_else(|| "main.py".into());
    if !files.iter().any(|file| file == &entry_point) {
        return Err(PluginError::InvalidManifest(format!(
            "Elyx entry module {entry_point:?} is missing"
        )));
    }

    let requirements = meta
        .get("requirements")
        .map(|value| {
            value
                .split(',')
                .map(str::trim)
                .filter(|part| !part.is_empty())
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default();
    let mut dependencies = Vec::new();
    for key in requires {
        let (id, min_version) = split_dependency(&key);
        if !valid_elyx_id(&id) {
            return Err(PluginError::InvalidId(format!(
                "Elyx dependency {id:?} must be 2..=32 ASCII letters, digits or '_'"
            )));
        }
        dependencies.push(PluginDependency {
            id,
            min_version,
            optional: false,
        });
    }

    let manifest = Manifest {
        id,
        name,
        version,
        author: meta
            .get("author")
            .cloned()
            .filter(|value| !value.is_empty())
            .unwrap_or_else(|| "Unknown author".into()),
        description: meta
            .get("description")
            .cloned()
            .filter(|value| !value.is_empty() && !value.starts_with('{'))
            .unwrap_or_else(|| "Description not provided".into()),
        runtime: PluginRuntime::Python,
        entry_point: entry_point.clone(),
        api_version: 1,
        permissions: Vec::new(),
        dependencies,
        compatibility: Compatibility {
            min_ayu_version: None,
            extera_app_version: meta.get("app_version").cloned(),
            extera_sdk_version: meta.get("sdk_version").cloned(),
        },
        icon: meta.get("icon").cloned(),
        categories: Vec::new(),
        python_requirements: requirements,
    };
    manifest.validate()?;

    let entry_source = read_entry(&mut archive, &entry_point, MAX_ENTRY_SOURCE)
        .ok()
        .and_then(|bytes| String::from_utf8(bytes).ok());
    let signature = crate::signature::verify(&mut archive, &files);
    Ok(Package {
        manifest,
        file_count: files.len(),
        files,
        total_uncompressed_bytes: total,
        signature_present: signature_present || signature.is_some(),
        signature,
        entry_source,
    })
}

fn read_entry(
    archive: &mut ZipArchive<Cursor<&[u8]>>,
    name: &str,
    limit: u64,
) -> PluginResult<Vec<u8>> {
    validate_relative_path(name)?;
    let mut file = archive
        .by_name(name)
        .map_err(|_| PluginError::InvalidPackage(format!("missing entry {name}")))?;
    if file.is_dir() {
        return Err(PluginError::InvalidPackage(format!(
            "{name} is a directory"
        )));
    }
    if file.size() > limit {
        return Err(PluginError::ArchiveLimit(format!(
            "{name} is {} bytes (max {limit})",
            file.size()
        )));
    }
    let mut bytes = Vec::with_capacity(file.size() as usize);
    file.read_to_end(&mut bytes)
        .map_err(|error| PluginError::InvalidPackage(error.to_string()))?;
    Ok(bytes)
}

fn required(meta: &BTreeMap<String, String>, key: &str) -> PluginResult<String> {
    meta.get(key)
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty())
        .ok_or_else(|| PluginError::InvalidManifest(format!("Elyx metadata is missing {key}")))
}

fn valid_elyx_id(id: &str) -> bool {
    let bytes = id.as_bytes();
    (2..=32).contains(&bytes.len())
        && bytes[0].is_ascii_alphabetic()
        && bytes
            .iter()
            .all(|byte| byte.is_ascii_alphanumeric() || *byte == b'_')
}

fn split_dependency(value: &str) -> (String, Option<String>) {
    let value = value.trim();
    if let Some(open) = value.find('(') {
        if let Some(close) = value[open..].find(')') {
            let id = value[..open].trim().to_string();
            let min = value[open + 1..open + close].trim().to_string();
            return (id, (!min.is_empty()).then_some(min));
        }
    }
    (value.to_string(), None)
}

fn parse_mapping(bytes: &[u8]) -> PluginResult<BTreeMap<String, String>> {
    let text = std::str::from_utf8(bytes)
        .map_err(|_| PluginError::InvalidManifest("metadata is not UTF-8".into()))?;
    if text.trim_start().starts_with('{') {
        let value: serde_json::Value = serde_json::from_str(text)
            .map_err(|error| PluginError::InvalidManifest(format!("JSON metadata: {error}")))?;
        let object = value
            .as_object()
            .ok_or_else(|| PluginError::InvalidManifest("metadata must be an object".into()))?;
        let mut result = BTreeMap::new();
        for (key, value) in object {
            if let Some(text) = value.as_str() {
                result.insert(key.clone(), text.to_string());
            }
        }
        return Ok(result);
    }
    Ok(parse_yaml_mapping(text))
}

fn parse_yaml_mapping(text: &str) -> BTreeMap<String, String> {
    let mut result = BTreeMap::new();
    for raw in text.lines() {
        let line = raw.trim_end();
        let trimmed = line.trim_start();
        if trimmed.is_empty() || trimmed.starts_with('#') || line.len() != trimmed.len() {
            continue;
        }
        let Some((key, value)) = trimmed.split_once(':') else {
            continue;
        };
        let key = key.trim();
        if key.is_empty() {
            continue;
        }
        let value = unquote(value.trim());
        if !value.is_empty() {
            result.insert(key.to_string(), value);
        }
    }
    result
}

fn parse_requires(bytes: &[u8]) -> Vec<String> {
    let Ok(text) = std::str::from_utf8(bytes) else {
        return Vec::new();
    };
    if let Ok(value) = serde_json::from_str::<serde_json::Value>(text) {
        return value
            .get("requires")
            .and_then(|value| value.as_object())
            .map(|object| object.keys().cloned().collect())
            .unwrap_or_default();
    }
    let mut in_requires = false;
    let mut result = Vec::new();
    for raw in text.lines() {
        let trimmed = raw.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        let indented = raw.starts_with(' ') || raw.starts_with('\t');
        if !indented {
            in_requires = trimmed.starts_with("requires:");
            continue;
        }
        if in_requires {
            if let Some((key, _)) = trimmed.split_once(':') {
                if !key.trim().is_empty() {
                    result.push(key.trim().to_string());
                }
            }
        }
    }
    result
}

fn unquote(value: &str) -> String {
    let value = value.split(" #").next().unwrap_or(value).trim();
    if value.len() >= 2 {
        let bytes = value.as_bytes();
        if (bytes[0] == b'"' && bytes[value.len() - 1] == b'"')
            || (bytes[0] == b'\'' && bytes[value.len() - 1] == b'\'')
        {
            return value[1..value.len() - 1].to_string();
        }
    }
    value.to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use zip::write::SimpleFileOptions;

    fn archive(entries: &[(&str, &str)]) -> Vec<u8> {
        let mut buffer = Vec::new();
        {
            let mut writer = zip::ZipWriter::new(Cursor::new(&mut buffer));
            let options = SimpleFileOptions::default();
            for (name, body) in entries {
                writer.start_file(*name, options).unwrap();
                writer.write_all(body.as_bytes()).unwrap();
            }
            writer.finish().unwrap();
        }
        buffer
    }

    #[test]
    fn imports_yaml_metadata_and_refmap_paths() {
        let bytes = archive(&[
            (
                "refmap.yml",
                "metainfo: plugin/meta.yml\nmain: plugin/main.py\n",
            ),
            (
                "plugin/meta.yml",
                "id: elyx_hello\nname: Elyx Hello\nversion: \"1.2.0\"\nauthor: Alice\n\
                 description: Says hello\nrequirements: \"requests>=2, PyYAML\"\n\
                 requires:\n  helper (1.4.0): helper.elyx\n",
            ),
            ("plugin/main.py", "class Hello:\n    pass\n"),
        ]);
        let package = inspect_elyx(&bytes).unwrap();
        assert_eq!(package.manifest.id, "elyx_hello");
        assert_eq!(package.manifest.version, "1.2.0");
        assert_eq!(package.manifest.entry_point, "plugin/main.py");
        assert_eq!(package.manifest.python_requirements.len(), 2);
        assert_eq!(package.manifest.dependencies[0].id, "helper");
        assert_eq!(
            package.manifest.dependencies[0].min_version.as_deref(),
            Some("1.4.0")
        );
        assert!(package.entry_source.unwrap().contains("class Hello"));
    }

    #[test]
    fn imports_json_metadata_and_defaults() {
        let bytes = archive(&[
            (
                "metainfo.json",
                r#"{"id":"elyx_json","name":"Elyx JSON","requires":{"core":"x"}}"#,
            ),
            ("main.py", "print('hi')\n"),
        ]);
        let package = inspect_elyx(&bytes).unwrap();
        assert_eq!(package.manifest.entry_point, "main.py");
        assert_eq!(package.manifest.version, "1.0.0");
        assert_eq!(package.manifest.dependencies[0].id, "core");
    }

    #[test]
    fn rejects_missing_metadata_invalid_ids_and_missing_entry() {
        assert!(inspect_elyx(&archive(&[("main.py", "x")])).is_err());
        assert!(inspect_elyx(&archive(&[
            ("metainfo.yml", "id: has-hyphen\nname: Bad"),
            ("main.py", "x"),
        ]))
        .is_err());
        assert!(inspect_elyx(&archive(&[("metainfo.yml", "id: ok_id\nname: Okay")])).is_err());
    }
}
