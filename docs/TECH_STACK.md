# Technology stack

Versions below were checked on **2026-11-24** against crates.io, Maven Central,
the installed toolchain and upstream documentation. Pin versions in build files;
do not float major versions without a benchmark run.

## Android

| Component | Version | License | Notes |
|---|---|---|---|
| JDK | Temurin 17.0.21.1 | GPL-2.0 + Classpath Exception | AGP 8.7 requires 17; JDK 25 is not supported by this AGP |
| Gradle | 8.11.1 | Apache-2.0 | wrapper committed |
| Android Gradle Plugin | 8.7.3 | Apache-2.0 | compile/target SDK 35, min SDK 26 |
| Kotlin | 2.1.0 | Apache-2.0 | Compose compiler plugin from the same version |
| Compose BOM | 2024.12.01 | Apache-2.0 | Material 3, foundation, tooling |
| Coroutines | 1.9.0 | Apache-2.0 | Flow/StateFlow, `Dispatchers.IO` |
| AndroidX Lifecycle | 2.8.7 | Apache-2.0 | `ProcessLifecycleOwner` for app-wide lifecycle |
| Activity Compose | 1.9.3 | Apache-2.0 | edge-to-edge, `BackHandler` |
| Macrobenchmark | 1.3.3 | Apache-2.0 | startup/frame metrics |
| Profile Installer | 1.4.1 | Apache-2.0 | baseline profile consumer |
| Coil | 2.7.0 | Apache-2.0 | media thumbnails from the app cache; no network loader is used |
| CameraX | 1.4.1 | Apache-2.0 | round-video recording (`camera-video` + `Recorder`) |
| Media3 Transformer/Effect | 1.5.1 | Apache-2.0 | centre-crop the recorded video to a 512×512 square |
| Chaquopy | 16.0.0 (CPython 3.8) | MIT (runtime: PSF) | Python plugin host in the app process; no pip packages
| JNA | 5.15.0 (`@aar`) | LGPL-2.1 OR Apache-2.0 | required by UniFFI's Kotlin backend |

Why no Room, Hilt, Navigation, Retrofit:

* Room would create a second SQLite owner and duplicate the Rust schema.
* Hilt is unnecessary for a seven-node graph; manual DI stays readable.
* Navigation is a single state variable today; a library can be added when
  deep links arrive.
* Coil is used only to decode files the Rust core already downloaded; it has no
  network fetcher configured and cannot fetch remote URLs.
* The only network stack will be MTProto in Rust.

## Rust

| Crate | Version | License | Role |
|---|---|---|---|
| `uniffi` | 0.32.2 | MPL-2.0 | Kotlin bindings; proc-macro API |
| `rusqlite` | 0.43.0 (`bundled`) | MIT | SQLite ownership; bundled SQLite compiled by NDK/host CC |
| `serde` / `serde_json` | 1.0.229 / 1.0.140+ | MIT OR Apache-2.0 | manifests, models |
| `thiserror` | 2.0.17 | MIT OR Apache-2.0 | typed errors |
| `zip` | 9.8.2 (`deflate`) | MIT | `.ayup` inspection |
| `grammers-client` | 0.12.0 | MIT OR Apache-2.0 | MTProto high-level client, implemented in `ayu-mtproto` |

Toolchain: Rust stable **1.100.0** (2026-11-09); `rust-version = 1.82` is the
declared MSRV floor, not a tested matrix.

No `tokio` dependency yet: storage and policies are synchronous and the Android
side already owns the dispatcher. Tokio enters only with the MTProto session, so
the app does not pay for a runtime in Stage 1–2.

## MTProto library evaluation

Requirement: full account API (not Bot API), Rust, maintainable, license-compatible.

| Option | Verdict |
|---|---|
| **grammers 0.12** | **Selected for Stage 4.** High-level `Client`, raw TL escape hatch (`invoke`), login + 2FA support, session trait, active releases (0.12 published 2026-11-08), MIT/Apache-2.0. GitHub mirror is archived; development moved to Codeberg (`codeberg.org/Lonami/grammers`). No Android-specific code, pure async Rust. |
| TDLib (C++) | Mature and complete, but C++/JNI and a large binary; duplicates the Rust-core goal and adds a second runtime. Kept as fallback if grammers blocks a must-have API. |
| Low-level `mtproto` crates | Incomplete account layers, varying maintenance; would require implementing TL/session/updates ourselves. Rejected. |
| Telethon (Python) | Wrong process model for a performant Android client; Python bridge would be a bottleneck. |

Grammers caveats to design around:

* An `api_id`/`api_hash` from <https://my.telegram.org> is required and must not
  be baked into the repository. Users/CI supply their own.
* Session storage is a trait; we will implement Keystore-encrypted storage rather
  than the plain SQLite session feature.
* Updates must be sequenced by us (`ayu_core::sync::SequenceGate`).
* File IDs/DC migration and media downloading are extra work on top of the
  high-level client; budget for Stage 4/5.
* Telegram ToS: unofficial clients are tolerated but not endorsed; do not abuse
  the API, do not ship credentials, respect flood waits.

## Plugin runtimes

| Option | Status |
|---|---|
| **wasmi 2.0.2** (MIT/Apache-2.0) | **Implemented** in `rust/ayu-wasm` for pure transform plugins: no imports, fuel/memory/I/O limits, JSON ABI. A pure-Rust interpreter is slower than wasmtime but small, portable and sufficient for hooks off the network hot path. |
| **wasmtime 51** (Apache-2.0 WITH LLVM-exception) | Alternative engine if compiled host functions and throughput become necessary; the host ABI is engine-agnostic. |
| CPython 3.8 via **Chaquopy 16** (MIT) | Implemented for `.py` plugins. In-process, no pip packages, `on_event` only; message/UI host APIs and out-of-process isolation are future work. |
| Custom interpreter | Rejected: cannot claim Python compatibility, high security surface. |

## Build and CI

* Android NDK **27.2.12479018**, arm64-v8a first, x86_64 for emulators.
* Cargo cross-compilation via NDK clang (scripts in `scripts/`); no `cargo-ndk`
  dependency.
* GitHub Actions: Rust fmt/clippy/test; Android unit tests + APK with Rust.
* Macrobenchmark and Perfetto run on real hardware; no CI numbers yet.

## Licensing summary

* AyuRust: GPL-3.0-or-later.
* exteraGram: **GPL-2.0** (GitHub repo archived). GPL-2.0-only is incompatible
  with GPL-3.0 for direct code reuse. AyuRust therefore reimplements the
  **documented API** and parses its documented metadata format without copying
  source. Any future code reuse requires a license decision and legal review.
* Grammers, UniFFI, JNA, Chaquopy and the Android stack are compatible with a
  GPL-3.0 application when used as dependencies; keep their notices.
* Do not vendor code with unknown or non-commercial licenses into `rust/` or
  `android/`.
