# Roadmap

Stages follow the specification. A stage is "done" only when its exit criteria
are verified and committed; documentation alone does not close a stage.

## Stage 0 — Research (done)

Deliverables: [ARCHITECTURE](ARCHITECTURE.md), [TECH_STACK](TECH_STACK.md),
[PERFORMANCE_PLAN](PERFORMANCE_PLAN.md),
[EXTERAGRAM_COMPATIBILITY](EXTERAGRAM_COMPATIBILITY.md), [SECURITY](SECURITY.md),
[ROADMAP](ROADMAP.md), ADRs.

Exit criteria: alternatives compared with licenses/activity; risks listed; no
unverified claim presented as fact.

## Stage 1 — Project foundation (done)

* Gradle + Cargo + NDK + UniFFI configured.
* Compose UI and Rust core build into an APK.
* Kotlin ⇄ Rust round-trip proven by a JVM integration test against the real
  library and SQLite.

Exit criteria met: `:app:assembleDebug` succeeds, FFI test passes.

## Stage 2 — Performance foundation (done for the non-network scope)

* Lifecycle FSM with explicit effects and network reconnect states.
* Staged startup and off-main-thread core initialization.
* SQLite schema, keyset pagination, denormalised dialogs, migrations.
* Bounded caches/window, memory-pressure hook, corruption recovery.
* Macrobenchmark scaffolding.

Remaining to close fully: seeded data fixtures, Baseline Profiles, recorded
numbers, background idle verification with Perfetto.

## Stage 3 — Plugin engine (in progress)

Done: manifest model, `.ayup` inspection, permission model, registry, Safe Mode,
crash budget, legacy exteraGram metadata parser + tests, **WASM host** (`ayu-wasm`:
wasmi, no imports, fuel/memory/I/O limits, JSON ABI, example plugin).

Remaining:

1. Permission-gated WASM host functions (messages, storage, UI) and ABI v2.
2. Python runtime (Chaquopy 16, CPython 3.11) out-of-process with JSON-RPC.
3. Unified Plugin API + host event bus.
4. Installer UI, signatures, grant/revoke, update narrowing.
5. exteraGram Level 2 adapter and real-plugin compatibility tests.
6. Elyx metadata import.

Exit criteria: an example Python plugin and an example WASM plugin run through
the same API, respect permissions, survive crashes, and cannot access the MTProto
session or main DB. Safe Mode verified by an instrumented test.

## Stage 4 - Telegram core (started)

Done: `rust/ayu-mtproto` with grammers 0.12 (one runtime + sender pool), login
phone/code/2FA, file-backed session storage, dialog/last-message sync, history
fetch, text send, UniFFI surface, Compose login gate and message composer.

Remaining: live-device test, resend/flood-wait UX, Keystore encryption of the
session file, optimistic statuses, real-time updates through `SequenceGate`,
process-death/reconnect verification.

Exit criteria: the seven-step vertical slice works on a physical device, survives
process death and restart, and reconnects after network loss without duplicate
messages.

## Stage 5 — Features

Notifications, folders/archive, drafts, reactions, pins, forwarding, media
pipeline with quotas, contacts, search, themes, privacy settings, multiple
accounts/settings sync.

## Stage 6 — Optimisation

Perfetto-driven fixes: startup, RSS/PSS, jank, wakeups, battery, DB tuning,
media decode. Comparison with AyuGram only under identical device/account/build
conditions.

## Stage 7 — Release

Security audit, fuzzing, signing, reproducible builds, CI release artifacts,
documentation, first beta.

## Sequenced next actions

1. Record baseline startup numbers on a device (no code change needed).
2. Stage 4 vertical slice (highest product value).
3. Close Stage 3 sandboxes before enabling third-party execution.

Rationale: shipping a plugin runtime without process/sandbox controls would be a
security regression; shipping MTProto first makes the app a real client and lets
startup/sync budgets be measured under real load.
