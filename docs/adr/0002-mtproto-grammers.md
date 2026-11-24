# ADR 0002 — MTProto via grammers

Status: accepted, not yet implemented (2026-11-24)

## Context

A Telegram client needs a complete account API, MTProto 2.0, 2FA, updates state,
file DC migration and long-lived sessions. Implementing MTProto cryptography and
TL from scratch is explicitly discouraged by the brief and is a security risk.

Candidates: grammers (Rust), TDLib (C++), low-level mtproto crates, Telethon
(Python).

## Decision

Use **grammers-client 0.12** (MIT OR Apache-2.0) inside a dedicated
`rust/ayu-mtproto` crate, with:

* a single session actor owning one Tokio runtime;
* `Client::invoke` for raw TL when the high-level API is insufficient;
* our own Keystore-encrypted session storage via the `Session` trait;
* our update sequencing (`SequenceGate`), not blind application of updates;
* separate media pipeline work budgeted for Stage 5.

Pin the minor version; TL layer changes are breaking between minor releases.

## Evidence

crates.io shows 0.12.0 published 2026-11-08, MIT/Apache-2.0, active releases.
The GitHub mirror is archived; upstream development is on Codeberg
(`codeberg.org/Lonami/grammers`). The crate documents 2FA, session storage,
updates and raw TL access.

## Consequences

Positive: no hand-written crypto; Rust session and storage share one memory
model; one async runtime.

Negative: we own update sequencing, DC/file handling and media; grammers has no
Android integration or notification layer; API ID/hash must be supplied by the
user; the Layer is fixed per grammers release.

## Fallback

If a required feature (e.g. a specific secret-chat or media path) is blocked,
TDLib via JNI remains the fallback. Migration would put network code in C++ and
require a second session/storage owner; only do it with measured evidence.
