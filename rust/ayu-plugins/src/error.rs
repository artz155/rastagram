use thiserror::Error;

#[derive(Debug, Error, PartialEq, Eq)]
pub enum PluginError {
    #[error("invalid manifest: {0}")]
    InvalidManifest(String),
    #[error("invalid plugin id: {0}")]
    InvalidId(String),
    #[error("unknown permission: {0}")]
    UnknownPermission(String),
    #[error("permission denied: {0}")]
    PermissionDenied(String),
    #[error("plugin already installed: {0}")]
    AlreadyInstalled(String),
    #[error("plugin not installed: {0}")]
    NotInstalled(String),
    #[error("missing dependency: {0}")]
    MissingDependency(String),
    #[error("unsafe archive path: {0}")]
    UnsafePath(String),
    #[error("archive limit exceeded: {0}")]
    ArchiveLimit(String),
    #[error("invalid package: {0}")]
    InvalidPackage(String),
    #[error("plugin is disabled: {0}")]
    Disabled(String),
    #[error("safe mode is active")]
    SafeMode,
}

pub type PluginResult<T> = Result<T, PluginError>;
