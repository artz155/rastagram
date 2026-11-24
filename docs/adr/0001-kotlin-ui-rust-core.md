# ADR 0001 — Kotlin/Compose UI with a Rust core

Status: accepted (2026-11-24)

## Context

The brief requires native Android UX, Rust for resource-heavy/critical parts, low
cold-start cost and a plugin sandbox. Rewriting the entire client in Rust would
sacrifice platform integration (lifecycle, notifications, Compose, accessibility)
and add a large FFI surface; keeping everything in Kotlin would put crypto,
parsing and storage paging on the JVM/Gradle side and complicate isolation.

## Decision

Split by responsibility, not by preference:

* Kotlin owns Android integration, Compose, navigation, permissions and plugin UI.
* Rust owns the domain model, SQLite, paging, lifecycle policy, Ghost policy,
  MTProto session and plugin package inspection.
* The boundary is one coarse UniFFI object (`AyuCore`), called only from IO
  dispatchers.
* No business logic is duplicated on both sides; Kotlin maps types only.

## Consequences

Positive: testable pure-Rust policies; UI cannot block on SQL; sandbox and
network code live where they can be hardened; JVM tests can exercise the FFI.

Negative: two build systems, generated bindings, JNA packaging overhead (~1 MB
per ABI), and the need to keep mapping code honest. Acceptable for the goals.

## Alternatives rejected

* All-Rust UI (Slint/etc.): worse Android integration/accessibility and a larger
  rewrite; explicitly not required.
* All-Kotlin: MTProto, crypto and plugin isolation in a managed runtime with a
  JVM toolchain increase risk and cold-start cost; SQLite access would compete
  with Rust later anyway.
