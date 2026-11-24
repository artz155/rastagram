//! Inspection of `.ayup` packages.
//!
//! A package is a ZIP archive:
//!
//! ```text
//! plugin.ayup
//! ├── manifest.json
//! ├── python/main.py        (runtime = python)
//! ├── rust/plugin.wasm      (runtime = wasm)
//! ├── assets/
//! ├── locales/
//! └── signature              (detached signature; verified in a later stage)
//! ```
//!
//! Inspection is intentionally separate from installation: it validates the
//! archive and returns metadata without writing anything to disk. The installer
//! (Android side) extracts files only after the user grants permissions.
//!
//! Security limits protect against ZIP bombs and path traversal. Signature
//! presence is reported but **not** treated as trust; see [`TrustLevel`].

use std::collections::HashSet;
use std::io::{Cursor, Read};

use zip::ZipArchive;

use crate::error::{PluginError, PluginResult};
use crate::manifest::{validate_relative_path, Manifest, PluginRuntime};

pub const MAX_ENTRIES: usize = 512;
pub const MAX_TOTAL_UNCOMPRESSED: u64 = 64 * 1024 * 1024;
pub const MAX_SINGLE_FILE: u64 = 16 * 1024 * 1024;
pub const MAX_MANIFEST: u64 = 64 * 1024;
pub const MAX_ENTRY_SOURCE: u64 = 4 * 1024 * 1024;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Package {
    pub manifest: Manifest,
    pub files: Vec<String>,
    pub file_count: usize,
    pub total_uncompressed_bytes: u64,
    pub signature_present: bool,
    /// `None` for unsigned packages; present but `valid = false` for broken
    /// signatures so the installer can warn.
    pub signature: Option<crate::signature::SignatureInfo>,
    /// Python entry source (only for `runtime = python`), capped at
    /// [`MAX_ENTRY_SOURCE`]. Used for legacy metadata cross-checks.
    pub entry_source: Option<String>,
}

impl Package {
    pub fn has_file(&self, path: &str) -> bool {
        self.files.iter().any(|file| file == path)
    }
}

pub fn inspect_ayup(bytes: &[u8]) -> PluginResult<Package> {
    if bytes.len() > MAX_TOTAL_UNCOMPRESSED as usize * 2 {
        return Err(PluginError::ArchiveLimit(format!(
            "compressed package is {} bytes",
            bytes.len()
        )));
    }
    let cursor = Cursor::new(bytes);
    let mut archive = ZipArchive::new(cursor)
        .map_err(|error| PluginError::InvalidPackage(format!("not a valid ZIP: {error}")))?;
    if archive.len() > MAX_ENTRIES {
        return Err(PluginError::ArchiveLimit(format!(
            "{} entries exceeds {MAX_ENTRIES}",
            archive.len()
        )));
    }

    let mut files = Vec::with_capacity(archive.len());
    let mut seen = HashSet::with_capacity(archive.len());
    let mut total: u64 = 0;
    let mut signature_present = false;

    // First pass: validate names and cumulative sizes before reading any data.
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
        if !seen.insert(name.clone()) {
            return Err(PluginError::InvalidPackage(format!(
                "duplicate archive entry: {name}"
            )));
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
        // Reject symlinks and other non-regular entries.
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

    let manifest_bytes = read_entry(&mut archive, "manifest.json", MAX_MANIFEST)?;
    let manifest = Manifest::from_json(&manifest_bytes)?;
    if !files.iter().any(|file| file == &manifest.entry_point) {
        return Err(PluginError::InvalidPackage(format!(
            "entry point {:?} is missing from the archive",
            manifest.entry_point
        )));
    }

    let entry_source =
        if manifest.runtime == PluginRuntime::Python {
            let raw = read_entry(&mut archive, &manifest.entry_point, MAX_ENTRY_SOURCE)?;
            Some(String::from_utf8(raw).map_err(|_| {
                PluginError::InvalidPackage("python entry point is not UTF-8".into())
            })?)
        } else {
            None
        };

    let signature = crate::signature::verify(&mut archive, &files);
    Ok(Package {
        manifest,
        file_count: files.len(),
        total_uncompressed_bytes: total,
        signature_present: signature_present || signature.is_some(),
        signature,
        entry_source,
        files,
    })
}

fn read_entry(
    archive: &mut ZipArchive<Cursor<&[u8]>>,
    name: &str,
    limit: u64,
) -> PluginResult<Vec<u8>> {
    let mut file = archive
        .by_name(name)
        .map_err(|_| PluginError::InvalidPackage(format!("{name} is missing")))?;
    if file.size() > limit {
        return Err(PluginError::ArchiveLimit(format!(
            "{name} is {} bytes (max {limit})",
            file.size()
        )));
    }
    let mut buffer = Vec::with_capacity(file.size() as usize);
    file.by_ref()
        .take(limit + 1)
        .read_to_end(&mut buffer)
        .map_err(|error| PluginError::InvalidPackage(format!("reading {name}: {error}")))?;
    if buffer.len() as u64 > limit {
        return Err(PluginError::ArchiveLimit(format!(
            "{name} exceeds {limit} bytes"
        )));
    }
    Ok(buffer)
}

/// Reads one regular file from an inspected package. The caller must have
/// validated the package first; this helper re-checks the path and size so it
/// is safe to use directly.
pub fn read_package_entry(bytes: &[u8], path: &str) -> PluginResult<Vec<u8>> {
    validate_relative_path(path)?;
    let mut archive = ZipArchive::new(Cursor::new(bytes))
        .map_err(|error| PluginError::InvalidPackage(format!("not a valid ZIP: {error}")))?;
    let mut file = archive
        .by_name(path)
        .map_err(|_| PluginError::InvalidPackage(format!("missing entry {path}")))?;
    if file.is_dir() {
        return Err(PluginError::InvalidPackage(format!(
            "{path} is a directory"
        )));
    }
    if file.size() > MAX_SINGLE_FILE {
        return Err(PluginError::ArchiveLimit(format!(
            "{path} is {} bytes (max {MAX_SINGLE_FILE})",
            file.size()
        )));
    }
    let mut result = Vec::with_capacity(file.size() as usize);
    file.read_to_end(&mut result)
        .map_err(|error| PluginError::InvalidPackage(error.to_string()))?;
    Ok(result)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use zip::write::SimpleFileOptions;

    fn manifest_json() -> String {
        serde_json::json!({
            "id": "demo_plugin",
            "name": "Demo",
            "version": "1.0.0",
            "runtime": "python",
            "entry_point": "python/main.py",
            "permissions": ["messages.read"],
            "author": "tests",
            "description": "demo",
            "api_version": 1
        })
        .to_string()
    }

    fn package(manifest: &str, main: &str) -> Vec<u8> {
        let mut buffer = Cursor::new(Vec::new());
        {
            let mut writer = zip::ZipWriter::new(&mut buffer);
            let options = SimpleFileOptions::default();
            writer.start_file("manifest.json", options).unwrap();
            writer.write_all(manifest.as_bytes()).unwrap();
            writer.start_file("python/main.py", options).unwrap();
            writer.write_all(main.as_bytes()).unwrap();
            writer.start_file("signature", options).unwrap();
            writer.write_all(b"unverified").unwrap();
            writer.finish().unwrap();
        }
        buffer.into_inner()
    }

    #[test]
    fn inspects_a_valid_package() {
        let bytes = package(&manifest_json(), "print('hi')\n");
        let package = inspect_ayup(&bytes).unwrap();
        assert_eq!(package.manifest.id, "demo_plugin");
        assert_eq!(package.file_count, 3);
        assert!(package.signature_present);
        assert_eq!(package.entry_source.as_deref(), Some("print('hi')\n"));
        assert!(package.has_file("python/main.py"));
    }

    #[test]
    fn missing_manifest_is_rejected() {
        let mut buffer = Cursor::new(Vec::new());
        {
            let mut writer = zip::ZipWriter::new(&mut buffer);
            writer
                .start_file("main.py", SimpleFileOptions::default())
                .unwrap();
            writer.write_all(b"x").unwrap();
            writer.finish().unwrap();
        }
        assert!(inspect_ayup(&buffer.into_inner()).is_err());
    }

    #[test]
    fn declaration_must_match_manifest_entry() {
        let manifest = manifest_json().replace("python/main.py", "python/other.py");
        let bytes = package(&manifest, "x");
        assert!(inspect_ayup(&bytes).is_err());
    }

    #[test]
    fn path_traversal_is_rejected() {
        let mut buffer = Cursor::new(Vec::new());
        {
            let mut writer = zip::ZipWriter::new(&mut buffer);
            writer
                .start_file("manifest.json", SimpleFileOptions::default())
                .unwrap();
            writer.write_all(manifest_json().as_bytes()).unwrap();
            writer
                .start_file("python/main.py", SimpleFileOptions::default())
                .unwrap();
            writer.write_all(b"x").unwrap();
            writer
                .start_file("../../escape.txt", SimpleFileOptions::default())
                .unwrap();
            writer.write_all(b"x").unwrap();
            writer.finish().unwrap();
        }
        let error = inspect_ayup(&buffer.into_inner()).unwrap_err();
        assert!(matches!(error, PluginError::UnsafePath(_)), "{error:?}");
    }
}
