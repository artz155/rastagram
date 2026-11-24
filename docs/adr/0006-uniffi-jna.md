# ADR 0006 — UniFFI facade, committed bindings, JNA trade-off

Status: accepted, implemented (2026-11-24)

## Context

Kotlin must call Rust without hand-writing JNI for every method. The boundary
must be small enough to audit and cheap enough for page-sized calls.

## Decision

* Use UniFFI 0.32 proc-macros; export a single `AyuCore` object plus plain
  records/enums. No trait callbacks in Stage 1–2 (no reverse calls, no async
  Rust futures yet).
* Keep calls synchronous and coarse (one call per page/decision); Kotlin wraps
  them in `Dispatchers.IO`. This avoids embedding a Tokio runtime before the
  network stage.
* Commit generated Kotlin bindings so Gradle builds do not require Cargo; provide
  `scripts/generate-uniffi.ps1` and document regeneration.
* Accept UniFFI's Kotlin/JNA backend for now: ~1 MB per ABI and reflective call
  overhead, acceptable for page-sized calls; measure before changing.
* Keep ProGuard rules scoped to `uniffi.**` and `com.sun.jna.**`.
* `AyuBridge` interface hides the generated types from UI/repositories, so a
  future JNI backend is a drop-in replacement.

## Consequences

Positive: fast iteration, no unsafe JNI code we own, host-side integration tests
exercise the real library and SQLite.

Negative: JNA adds APK size and reflection cost; `System.loadLibrary` plus JNA
loading must be verified on a physical device; generated file must be
regenerated after API changes (checked into review).

## Rejected alternatives

* Hand-written JNI: high maintenance and unsafe surface.
* `flutter_rust_bridge`/other bridges: wrong UI stack.
* Async UniFFI with Tokio now: unused runtime cost and more complex cancellation
  before the network layer exists.
