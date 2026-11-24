# Architecture decision records

Decisions are append-only. If a decision changes, add a new ADR that supersedes
the old one instead of rewriting history.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-kotlin-ui-rust-core.md) | Kotlin/Compose UI with a Rust core | accepted |
| [0002](0002-mtproto-grammers.md) | MTProto via grammers 0.12 | accepted, not implemented |
| [0003](0003-ghost-mode-policy.md) | Ghost Mode is a policy, not a service | accepted, implemented |
| [0004](0004-plugin-levels.md) | Plugin compatibility levels + clean-room implementation | accepted, Level 1 implemented |
| [0005](0005-sqlite-schema.md) | Single SQLite owner, denormalised dialogs, keyset paging | accepted, implemented |
| [0006](0006-uniffi-jna.md) | UniFFI facade, committed bindings, JNA trade-off | accepted, implemented |
| [0007](0007-wasmi-runtime.md) | wasmi for the WebAssembly plugin host | accepted, implemented |
| [0008](0008-file-session.md) | File-backed MTProto session instead of grammers SQLite | accepted, implemented |
