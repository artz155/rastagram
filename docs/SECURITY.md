# Security

## Threat model

| Asset | Threat |
|---|---|
| Telegram account/session | malicious plugin, stolen device, compromised dependency, MITM |
| Message history | plugin exfiltration, backup extraction, corrupt cache, other apps |
| Plugin storage | one plugin reading another plugin's data |
| Host stability | buggy/malicious plugin, crash loops, resource exhaustion, ZIP bombs |
| Update integrity | tampered `.ayup` package or repository index |
| User privacy | Ghost Mode failing silently, unintended read/typing/online signals |

Trust boundaries:

```
Telegram network  ──TLS/MTProto──►  Rust session (trusted host)
                                       │ capability-checked calls only
                                       ▼
                                  Plugin runtimes (untrusted)
UI ── state ──► repositories (trusted) ──► SQLite (trusted, private dir)
```

Plugins are **untrusted code**. Chat content, plugin metadata and repository
indexes are **untrusted data**, never instructions.

## Controls implemented today

* Plugin manifest validation: id/version/entry point, path traversal and
  absolute path rejection, size/entry/ZIP-bomb limits, regular-file-only.
* Nothing is executed on import; metadata parsing is static and bounded.
* Permission model with 12 capabilities and risk levels; grants must be a subset
  of declared permissions; `account.read` is denied to untrusted packages.
* Registry: dependency checks, per-plugin crash counter, auto-disable after 3
  crashes, Safe Mode disabling all plugins.
* Plugins have no API access to the MTProto session, the main SQLite connection,
  auth keys or Android Keystore.
* SQLite lives in the app's private storage; backups are disabled
  (`allowBackup=false`, extraction rules exclude databases).
* Developer `api_hash` is encrypted with an Android Keystore AES-GCM key; the
  MTProto session file is encrypted with a separate random AES-256-GCM key that
  is itself wrapped by the Keystore key (envelope encryption).
* Database corruption is detected, quarantined and recreated instead of being
  used as trusted state.
* Release build enables R8; ProGuard keeps only required UniFFI/JNA classes.
* No secrets, tokens, phone numbers or API credentials in the repository.
* Dependencies are pinned and license-checked in [TECH_STACK.md](TECH_STACK.md).

## Controls planned for Stage 3–4

| Control | Stage |
|---|---|
| Keystore-encrypted MTProto session (auth key, DC, user id) | **Implemented** (AES-256-GCM, Keystore-wrapped data key) |
| Login flow without logging codes/passwords; 2FA password never stored | **Implemented** (password passed to grammers and dropped) |
| App PIN throttle with persisted backoff (5 → 30 s, 10 → 5 min), wall-clock high-water mark | **Implemented** (`PinAttemptPolicy`, lock screen countdown); physical reboot/clock test pending |
| SAF import/export byte caps and streaming reads (256 KiB backup, 8 MiB plugin) | **Implemented** (`SafStreams`, `SafPluginFiles`); provider-specific manual test pending |
| Late async responses discarded after logout/account switch | **Implemented** (`AppContainer` generation token + screen tokens) |
| Python runtime in a separate process, JSON-RPC only, per-call timeouts, kill on violation | 3 |
| WASM: fuel limit, memory cap, no imports/preopened FS, host functions gated by permissions | **Implemented** for the no-import ABI (`ayu-wasm`); permissioned host functions pending |
| Ed25519 package signatures + trust store; explicit "unsigned" install flow | 3 | Implemented |
| Plugin outbound network through a proxy with permission checks and host allowlist | 3 |
| Fuzz tests for manifest/ZIP/Python-metadata parsers | 3 |
| Instrumented tests for permission denial and crash isolation | 3 |
| Secret scanning and `cargo audit` / dependency review in CI | 7 |
| Threat-model review of the IPC boundary | 3 |

## Ghost Mode security notes

Ghost Mode is a client-side privacy filter, not a server-side guarantee:

* While the app is actively used, Telegram considers the account online. The
  client cannot make an authorised session invisible to the server.
* Suppressing `messages.readHistory` prevents the read receipt **and** leaves the
  dialog unread on the server/other devices. This is a deliberate trade-off and
  is shown in the UI.
* Secret chats generate read receipts inside the protocol; they cannot be
  suppressed.
* A typing notification already delivered cannot be retracted.
* Other sessions of the same account are not affected.
* The audit log records method name, decision and reason; it never records
  message text or chat contents.

## Secrets policy

* Telegram `api_id`/`api_hash`: supplied by the build/user, never committed;
  CI uses GitHub secrets only if it ever performs live tests.
* Auth keys and session data: Keystore-wrapped, excluded from backups, never
  exposed to plugins or logs.
* Logging: no phone numbers, codes, tokens, session bytes, message bodies at
  info level. Diagnostics show counts and policy decisions only.
* Test fixtures must use fictional data.

## Dependency and supply-chain policy

* Prefer maintained crates/libraries with OSI licenses compatible with GPL-3.0.
* Pin versions; review changelogs for security-relevant crates (crypto, SQLite,
  WASM, Python runtime).
* Do not add a dependency for a few lines of code.
* UniFFI/JNA keep rules are minimal and reviewed; do not blanket-keep the app.
* `.ayup` archives are untrusted input: limits are enforced before extraction;
  extraction must use `enclosed_name`-style validation (installer TODO).

## Reporting a vulnerability

Open a private security advisory or contact the maintainers directly. Do not
publish exploit details before a fix is available. Include: affected version,
reproduction steps, impact, and whether user interaction is required.

## Non-goals / explicitly not claimed

* Resistance to a rooted device with an unlocked bootloader and a malicious
  system image.
* Hiding account activity from Telegram servers beyond the documented protocol
  limits.
* Running untrusted native code safely in-process. Native plugins are not part of
  the design; Python and WASM only, and only when their sandboxes are implemented.
* Compatibility with exteraGram plugins that rely on Telegram's internal Java
  classes (see [EXTERAGRAM_COMPATIBILITY.md](EXTERAGRAM_COMPATIBILITY.md)).
