# Performance plan

> **Device performance numbers are not claimed yet.** Host-side storage numbers
> are recorded below; Android startup/frame/battery budgets still need a named
> reference device and a benchmark build. This file is the measurement
> contract, not a marketing page. The latest emulator-only evidence, baseline
> profile details and remaining blockers are in
> [PERFORMANCE_REPORT.md](PERFORMANCE_REPORT.md); those numbers are provisional.

## Budgets (targets, not guarantees)

| Metric | Target | Why |
|---|---|---|
| First frame, cold start | в‰¤ 500 ms on the reference device | UI must not wait for Rust/SQLite/network |
| Chat list ready (local) | в‰¤ 150 ms after first frame for the first page | one indexed query, в‰¤ 60 rows |
| Empty DB startup | no blocking work on main thread | Rust open + migration on IO |
| Idle CPU (BACKGROUND/IDLE) | target <= 0.5% while authorized | foreground sync service polls every 10 s only when the UI is not visible; no app timers when logged out |
| Ghost Mode overhead | 0 background cost when off; O(1) policy check when on | call-site policy, not a service |
| Scrolling | 60 fps on the reference device, no allocations per row | avatars are text+colour, stable keys/content types |
| Memory | bounded caches; no full history in RAM | dialog list bounded by account size (one small row per chat), 5 000-message session window, byte-budgeted LRU |
| Message burst | 1 000 incoming events without UI stall or unbounded memory | batch + sequence gate + paged updates |
| DB size | indexed, no media in message rows; WAL checkpoint policy | stable storage growth |

Reference device must be named with the result (SoC, RAM, Android version,
build type). Without that a number is not comparable.

## What is already implemented for these budgets

* Staged startup; UI never awaits native calls ([ARCHITECTURE.md](ARCHITECTURE.md)).
* One SQLite connection, WAL, keyset pagination, denormalised dialogs.
* Rust `ByteLruCache` with capacity + byte budget (unit-tested).
* `MessageWindow` keeps a bounded id window and preserves the paging cursor after eviction.
* Lifecycle FSM releases caches and cancels background work at idle.
* Network observer is a passive OS callback, not a poller.
* Ghost Mode decisions are O(1), no timers/threads.
* No per-message coroutine; sync queue is bounded and deduplicating.
* Compose list uses stable keys/content types; no per-row image decode.

## Host storage benchmark

`cargo run --release -p ayu-storage --example bench` seeds 500 dialogs and
10,000 messages in an in-memory SQLite database, then measures the hot paths.
Latest run (Windows host, Rust release, `ayu-storage` example, single run):

| Operation | Time |
|---|---|
| Seed 500 chats + 10,000 messages | 129 ms |
| 10 dialog pages (50 rows each) | 0.53 ms |
| 10 message pages (50 rows each) | 0.26 ms |
| 1,000 message inserts | 13.2 ms |
| Search `needle` (10 hits) | 0.96 ms |
| 100 × `quick_check` | 138 ms |

These numbers validate the SQLite access shape, not Android UI latency. The
fixture is generated inside the example; no committed database file is needed.

## Measurement stack

| Tool | Use |
|---|---|
| Android Macrobenchmark | startup timing, frame timing, compilation modes |
| Perfetto (`perfetto`/Studio) | slices, wakeups, CPU frequency, binder, disk I/O |
| Android Studio Profiler | heap dumps, allocation tracking, native memory |
| `dumpsys batterystats`, `dumpsys alarm` | wakeup/battery verification over long idle |
| `adb shell dumpsys meminfo <pkg>` | PSS/RSS over scenarios |
| SQLite `EXPLAIN QUERY PLAN` + `stats()` | verify index usage and DB growth |

Method rules:

1. Same device, same build type (`benchmark`, non-debuggable), same account state.
2. Cold start: force-stop, clear caches only between iterations as Macrobenchmark
   prescribes; never use a debug build for published numbers.
3. Record iterations, median and spread, not a single best run.
4. Compare with another client (AyuGram, Telegram) only with the same device,
   account, network, build mode and scenario. Otherwise report "not comparable".
5. Any change to the DB schema or startup path requires a re-run.

## Required scenarios (from the specification)

| # | Scenario | Status |
|---|---|---|
| 1 | Cold start | `StartupBenchmark` implemented; not measured |
| 2 | Warm start | `StartupBenchmark` implemented; not measured |
| 3 | Recovery after reboot | script/runbook pending (device reboot + first frame) |
| 4 | Chat load | benchmark pending a seeded 500-dialog/10k-message fixture |
| 5 | Scroll test | `ChatScrollBenchmark` implemented; needs seeded dialogs |
| 6 | Message burst (1 000 events) | Rust `SyncQueue`/`SequenceGate` tests exist; end-to-end benchmark pending Stage 4 |
| 7 | Memory test | heap/PSS runbook pending media pipeline |
| 8 | Background idle | Perfetto + batterystats runbook pending |
| 9 | Background network | pending MTProto session |
| 10 | Battery consumption | pending MTProto session; long idle test first |
| 11 | Ghost Mode ON/OFF | CPU/wakeup comparison pending the network layer; policy itself is unit-tested |
| 12 | Plugin load | pending Python/WASM runtime |

## Startup phases and instrumentation points

```
Application.onCreate        t0
setContent / first frame    t1  в†ђ Macrobenchmark StartupTimingMetric: timeToInitialDisplay
AyuCore.open (WAL+schema)   t2  (IO)
first dialog page           t3  (IO)
first Compose list frame    t4  в†ђ timeToFullDisplay (only if reported)
```

`StartupTimingMetric` reports initial/full display. Add Perfetto slices around
`AyuCore.open`, `list_dialogs`, `load_messages` and the first page load before
optimising; do not guess.

## Background and battery contract

Allowed in background:

* the system's push/notification delivery;
* an OS-scheduled reconnect attempt when a session existed and the user expects
  notifications;
* a one-shot cache flush/checkpoint.

Not allowed:

* periodic polling of Telegram;
* a permanent foreground service for Ghost Mode;
* per-second timers;
* keeping media decoders, DB cursors or plugin interpreters alive while IDLE;
* speculative prefetch while hidden.

The lifecycle machine emits `PauseSync`, `CancelBackgroundWork`, `ReleaseCaches`
and `ScheduleReconnect`; the Android layer must execute them. A regression test
should assert that after `onStop + idle tick` there are no scheduled jobs except
the reconnect one-shot.

## Risk register

| Risk | Mitigation |
|---|---|
| SQLite bundling increases APK size | arm64+x86_64 only; strip in release; measure ABI split if needed |
| JNA call overhead | coarse page-sized calls; measure before switching to JNI |
| Compose recomposition on large updates | immutable state, stable keys, batched emissions (planned) |
| First sync floods UI | sequence gate + bounded queue + priority (VISIBLE first) |
| Large media | separate cache with byte quota and eviction (Stage 5) |
| Startup regression from plugins | plugins initialize after first frame, in a bounded budget |
| Benchmark noise | same device/build/account; multiple iterations; document environment |

## Reporting template

When results exist, append a table with: date, commit, device, Android version,
build type, scenario, metric, median, p95, notes. Do not fill this with estimates.
