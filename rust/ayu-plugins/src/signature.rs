//! Detached Ed25519 signatures for plugin packages.
//!
//! A signed package contains `signature.json`:
//!
//! ```json
//! {"scheme":"ed25519","public_key":"<base64 32 bytes>","signature":"<base64 64 bytes>"}
//! ```
//!
//! The signature covers every regular file in the archive except the signature
//! file itself, in sorted path order:
//!
//! `SHA-256("ayu-plugin-signature-v1\n" || repeat(u32le(path_len) || path ||
//! u64le(content_len) || content))`
//!
//! Verification only proves that the package matches the embedded key. Trust in
//! that key is a separate decision stored by the app; see `TrustLevel`.

use std::io::{Cursor, Read};

use base64::Engine;
use ed25519_dalek::{Signature, VerifyingKey};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use zip::ZipArchive;

use crate::error::{PluginError, PluginResult};
use crate::package::MAX_MANIFEST;

pub const SIGNATURE_FILE: &str = "signature.json";

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SignatureInfo {
    /// Base64 public key exactly as embedded in the package.
    pub public_key: String,
    /// Cryptographic validity of the signature, independent of user trust.
    pub valid: bool,
}

#[derive(Deserialize)]
struct SignatureFile {
    scheme: Option<String>,
    public_key: String,
    signature: String,
}

pub fn signature_present(files: &[String]) -> bool {
    files
        .iter()
        .any(|file| file == SIGNATURE_FILE || file == "signature" || file == "signature.sig")
}

/// Returns `None` for unsigned packages, `Some` even when the signature is
/// malformed or invalid so the UI can warn instead of failing installation.
pub fn verify(archive: &mut ZipArchive<Cursor<&[u8]>>, files: &[String]) -> Option<SignatureInfo> {
    if !files.iter().any(|file| file == SIGNATURE_FILE) {
        return None;
    }
    let text = match read_small(archive, SIGNATURE_FILE) {
        Some(bytes) => match String::from_utf8(bytes) {
            Ok(text) => text,
            Err(_) => {
                return Some(SignatureInfo {
                    public_key: String::new(),
                    valid: false,
                })
            }
        },
        None => {
            return Some(SignatureInfo {
                public_key: String::new(),
                valid: false,
            })
        }
    };
    let parsed: SignatureFile = match serde_json::from_str(&text) {
        Ok(parsed) => parsed,
        Err(_) => {
            return Some(SignatureInfo {
                public_key: String::new(),
                valid: false,
            })
        }
    };
    if parsed
        .scheme
        .as_deref()
        .is_some_and(|scheme| scheme != "ed25519")
    {
        return Some(SignatureInfo {
            public_key: parsed.public_key,
            valid: false,
        });
    }
    let engine = base64::engine::general_purpose::STANDARD;
    let key_bytes = match engine.decode(parsed.public_key.trim()) {
        Ok(bytes) if bytes.len() == 32 => bytes,
        _ => {
            return Some(SignatureInfo {
                public_key: parsed.public_key,
                valid: false,
            })
        }
    };
    let signature_bytes = match engine.decode(parsed.signature.trim()) {
        Ok(bytes) if bytes.len() == 64 => bytes,
        _ => {
            return Some(SignatureInfo {
                public_key: parsed.public_key,
                valid: false,
            })
        }
    };
    let digest = match archive_digest(archive, files) {
        Ok(digest) => digest,
        Err(_) => {
            return Some(SignatureInfo {
                public_key: parsed.public_key,
                valid: false,
            })
        }
    };
    let valid = (|| {
        let key = VerifyingKey::from_bytes(&key_bytes.try_into().ok()?).ok()?;
        let signature = Signature::from_slice(&signature_bytes).ok()?;
        key.verify_strict(&digest, &signature).ok()
    })()
    .is_some();
    Some(SignatureInfo {
        public_key: parsed.public_key,
        valid,
    })
}

fn archive_digest(
    archive: &mut ZipArchive<Cursor<&[u8]>>,
    files: &[String],
) -> PluginResult<[u8; 32]> {
    let mut names = files.to_vec();
    names.sort();
    let mut hasher = Sha256::new();
    hasher.update(b"ayu-plugin-signature-v1\n");
    for name in names {
        if name == SIGNATURE_FILE || name == "signature" || name == "signature.sig" {
            continue;
        }
        let mut file = archive
            .by_name(&name)
            .map_err(|_| PluginError::InvalidPackage(format!("missing entry {name}")))?;
        if file.is_dir() {
            continue;
        }
        hasher.update((name.len() as u32).to_le_bytes());
        hasher.update(name.as_bytes());
        hasher.update(file.size().to_le_bytes());
        let mut buffer = [0u8; 8 * 1024];
        loop {
            let read = file
                .read(&mut buffer)
                .map_err(|error| PluginError::InvalidPackage(error.to_string()))?;
            if read == 0 {
                break;
            }
            hasher.update(&buffer[..read]);
        }
    }
    Ok(hasher.finalize().into())
}

fn read_small(archive: &mut ZipArchive<Cursor<&[u8]>>, name: &str) -> Option<Vec<u8>> {
    let mut file = archive.by_name(name).ok()?;
    if file.size() > MAX_MANIFEST {
        return None;
    }
    let mut bytes = Vec::with_capacity(file.size() as usize);
    file.read_to_end(&mut bytes).ok()?;
    Some(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use ed25519_dalek::{Signer, SigningKey};
    use std::io::Write;
    use zip::write::SimpleFileOptions;

    fn package(body: &str, signature: Option<&str>) -> Vec<u8> {
        let mut buffer = Vec::new();
        {
            let mut writer = zip::ZipWriter::new(Cursor::new(&mut buffer));
            let options = SimpleFileOptions::default();
            for (name, body) in [
                (
                    "manifest.json",
                    r#"{"id":"signed","name":"Signed","version":"1.0"}"#,
                ),
                ("python/main.py", body),
            ] {
                writer.start_file(name, options).unwrap();
                writer.write_all(body.as_bytes()).unwrap();
            }
            if let Some(signature) = signature {
                writer.start_file(SIGNATURE_FILE, options).unwrap();
                writer.write_all(signature.as_bytes()).unwrap();
            }
            writer.finish().unwrap();
        }
        buffer
    }

    fn digest_of(bytes: &[u8]) -> [u8; 32] {
        let mut archive = ZipArchive::new(Cursor::new(bytes)).unwrap();
        let files = (0..archive.len())
            .filter_map(|index| {
                let file = archive.by_index(index).ok()?;
                file.name().ok().map(|name| name.to_string())
            })
            .collect::<Vec<_>>();
        archive_digest(&mut archive, &files).unwrap()
    }

    #[test]
    fn verifies_a_valid_signature_and_rejects_tampering() {
        let unsigned = package("print('hi')\n", None);
        let signing_key = SigningKey::from_bytes(&[7u8; 32]);
        let signature = signing_key.sign(&digest_of(&unsigned));
        let engine = base64::engine::general_purpose::STANDARD;
        let json = serde_json::json!({
            "scheme": "ed25519",
            "public_key": engine.encode(signing_key.verifying_key().to_bytes()),
            "signature": engine.encode(signature.to_bytes()),
        });
        let signed = package("print('hi')\n", Some(&json.to_string()));
        let mut archive = ZipArchive::new(Cursor::new(signed.as_slice())).unwrap();
        let files = (0..archive.len())
            .filter_map(|index| {
                let file = archive.by_index(index).ok()?;
                file.name().ok().map(|name| name.to_string())
            })
            .collect::<Vec<_>>();
        let info = verify(&mut archive, &files).unwrap();
        assert!(info.valid);
        assert!(!info.public_key.is_empty());

        // Different content with the same signature must fail.
        let tampered = package("print('bye')\n", Some(&json.to_string()));
        let mut archive = ZipArchive::new(Cursor::new(tampered.as_slice())).unwrap();
        let files = (0..archive.len())
            .filter_map(|index| {
                let file = archive.by_index(index).ok()?;
                file.name().ok().map(|name| name.to_string())
            })
            .collect::<Vec<_>>();
        assert!(!verify(&mut archive, &files).unwrap().valid);
    }

    #[test]
    fn malformed_signature_is_reported_not_dropped() {
        let signed = package("print('hi')\n", Some("not json"));
        let mut archive = ZipArchive::new(Cursor::new(signed.as_slice())).unwrap();
        let files = (0..archive.len())
            .filter_map(|index| {
                let file = archive.by_index(index).ok()?;
                file.name().ok().map(|name| name.to_string())
            })
            .collect::<Vec<_>>();
        let info = verify(&mut archive, &files).unwrap();
        assert!(!info.valid);
    }
}
