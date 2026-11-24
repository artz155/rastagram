---
name: ayu-continue
description: Resume autonomous AyuRust development when the user says "продолжай разработку" or after an interrupted session. Reads PROJECT_STATUS.md/TODO.md, runs verification, implements the next unblocked stage, commits, and updates progress without asking questions.
version: 1.0.0
---

# AyuRust — continue development

Use this skill when the user says **"продолжай разработку"**, "continue AyuRust",
or when an automation resumes this session.

Project root: `C:\AyuRust` (single folder: sources, `.tools`, `.gradle-home`,
`target`).

## Startup (do not re-read the whole repository)

1. Read only `PROJECT_STATUS.md` and `TODO.md`.
2. `git status --short`; never discard uncommitted user work.
3. Pick the first unblocked P0/P1 task. Current order:
   - WASM ABI v2: permission-gated host functions + installer UI (unblocked);
   - Python runtime via Chaquopy (big, unblocked by design);
   - Stage 4 MTProto (`grammers-client 0.12`): implement Rust/FFI/UI; live
     testing requires the user's `api_id`/`api_hash` and a test account.
4. If a task needs credentials or a physical device, implement everything around
   it, keep the network path behind an explicit env/config check, and document
   the exact manual step. Never block the whole session on missing secrets.

## Environment

```powershell
. C:\AyuRust\scripts\env.ps1   # if blocked by policy: powershell -ExecutionPolicy Bypass -Command ". .\scripts\env.ps1; ..."
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cd C:\AyuRust\android
.\gradlew.bat --no-daemon :core:data:testDebugUnitTest :app:assembleDebug "-Payu.buildRust=true"
```

Always set `AYU_FFI_DLL_DIR=C:\AyuRust\target\debug` before JVM tests so the
UniFFI integration tests actually run.

## Rules

- Work autonomously; do not ask permission for normal development.
- Every finished increment must compile, pass tests/clippy, and be committed
  with a short message. Never commit broken code.
- Update `PROJECT_STATUS.md` (current state, last failure, next step) and
  `TODO.md` (only actual remaining work) before stopping.
- Do not create mock Telegram data or claim unmeasured performance.
- Keep all new files inside `C:\AyuRust`.
- Stop only when the next step genuinely requires the user (credentials,
  device, legal decision). Otherwise continue with the next task.

## Automation

An hourly automation (`aut_20b72e25c001Pesw4vQTVZ4P4f`) sends
"продолжай разработку" to the session until it is deleted. If the session is
interrupted, this skill is the entry point.

## Reporting

Short final summary only: what changed, verification, commit, next step. No long
reports.
