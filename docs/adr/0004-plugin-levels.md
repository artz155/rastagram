# ADR 0004 — Plugin compatibility levels and clean-room implementation

Status: accepted, partially implemented (2026-11-24)

## Context

exteraGram plugins are Python 3.11 modules running on Chaquopy with Xposed-style
Java hooks. Its repository is GPL-2.0 (archived), while AyuRust is
GPL-3.0-or-later. GPL-2.0-only code is incompatible with GPL-3.0, so direct code
reuse would force a license change and a large security review. The documented
plugin API is public and can be reimplemented.

## Decision

Implement three explicit levels:

1. **Level 1** — metadata/package compatibility: parse documented top-level
   constants (`.py`/`.plugin`), validate `.ayup` packages, import metadata,
   show versions/dependencies. Implemented.
2. **Level 2** — Python SDK subset: `BasePlugin` lifecycle, settings, events and
   message utilities, backed by a permission-checked, out-of-process runtime.
   Planned.
3. **Level 3** — Java reflection/Xposed hooks: not provided. Provide safe
   analogues only where an event exists in the AyuRust API; never claim
   compatibility with `org.telegram.*` internals.

All compatibility code is a clean-room implementation from public documentation
and observed formats. No GPL-2.0 source is copied. Permission grants are never
implicit: imported plugins start with zero capabilities.

## Consequences

Positive: avoids license contamination and a dangerous in-process reflection
surface; users get a predictable capability model.

Negative: many existing plugins that depend on Java internals will not work;
Level 2 requires a substantial Python host and compatibility test suite. Claims
must stay conservative until tested against real plugins.

## Alternatives rejected

* Shipping the exteraGram SDK verbatim: license incompatibility + reflection
  access to the host.
* In-process CPython with no isolation: an exploit would own the session.
* A fake "compatibility mode" that silently no-ops unsupported hooks: misleading
  and hard to debug.
