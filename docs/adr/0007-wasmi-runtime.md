# ADR 0007 — wasmi for the WebAssembly plugin host

Status: accepted, implemented (2026-11-24)

## Context

Plugins need a Rust/WASM runtime with hard limits and no ambient access. The
initial plan named wasmtime. Two engines were viable:

* wasmtime 51 — optimizing compiler, best throughput, large native dependency;
* wasmi 2 — pure-Rust interpreter, small, portable, fuel metering and memory
  limits built in, slower execution.

Plugin hooks are event transforms that run off the network hot path and are
bounded by fuel. Cold-start and APK size matter more than hook throughput.

## Decision

Use **wasmi 2.0.2** for the first runtime (`rust/ayu-wasm`), behind an
engine-agnostic host API:

* no imports are provided at instantiation (no WASI, filesystem, network, clock);
* fuel per call, 16 MiB memory ceiling, 256 KiB JSON input/output cap;
* one `Store`/instance per plugin; traps drop the instance;
* ABI v1: `memory`, `ayu_alloc`, `ayu_handle`; JSON event in, JSON result out.

If profiling shows a real bottleneck, or host functions require advanced
compilation, wasmtime can replace the engine without changing the plugin ABI.

## Consequences

Positive: pure Rust cross-compiles cleanly to Android, small binary, strict
sandbox with no host surface yet, fast tests.

Negative: lower throughput and no JIT; host functions (messages/storage/UI) are
not exposed yet. Permission checks will wrap each host import in ABI v2.

## Alternatives rejected

* wasmtime immediately: larger dependency and compile cost without a measured
  need; keep as an upgrade path.
* Native dynamic libraries: no safe sandbox on Android.
* Wasm3/interpreters without fuel: cannot bound malicious loops reliably.
