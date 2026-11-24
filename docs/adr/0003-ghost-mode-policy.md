# ADR 0003 — Ghost Mode is a policy, not a background service

Status: accepted, implemented (2026-11-24)

## Context

Ghost features in some clients are implemented as always-on workers that poll or
keep a process alive. This conflicts with the core performance goal (no idle CPU,
no unnecessary wakeups, no permanent foreground service).

Telegram exposes state through ordinary MTProto calls, not through a subscribe
API: read receipts via `messages.readHistory`, typing via `messages.setTyping`,
online via `account.updateStatus`, story views via `stories.readStories`.

## Decision

* Each feature is an independent boolean.
* The network layer calls `GhostPolicy::decide(action, lifecycle_state)` right
  before the corresponding request.
* A suppressed request is simply not sent; a bounded audit ring records the
  decision for diagnostics.
* No timer, thread, worker or service is created for Ghost Mode.
* When a switch is off, its handler does no extra work (the policy still allows
  the call).
* The UI documents protocol limits instead of promising impossible hiding.

## Consequences

Positive: zero idle cost; trivially testable; settings apply instantly; no
battery impact.

Negative: client-side suppression changes server state too (unread stays unread
on other devices); online cannot be hidden while actively using the app; secret
chats and other sessions are out of scope. These are documented and shown in UI.

## Rejected alternatives

* A background "ghost service": unacceptable resource use and Android background
  limits.
* Delaying/mocking responses: protocol-incorrect and fragile.
* Claiming server-side invisibility: impossible and dishonest.
