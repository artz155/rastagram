use thiserror::Error;

#[derive(Debug, Error, PartialEq, Eq)]
pub enum CoreError {
    #[error("invalid argument: {0}")]
    InvalidArgument(String),
    #[error("value out of range: {0}")]
    OutOfRange(String),
    #[error("entity not found: {0}")]
    NotFound(String),
    #[error("state transition rejected: {0}")]
    StateRejected(String),
}

pub type CoreResult<T> = Result<T, CoreError>;
