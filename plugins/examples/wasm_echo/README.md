# WASM example plugin

`plugin.wat` is a human-readable implementation of ABI v1:

* exports `memory`, `ayu_alloc`, `ayu_handle`;
* imports nothing (no filesystem, network or clock);
* ignores the event and returns `{"ok":true}`.

## Build

```bash
wasm-tools parse plugin.wat -o rust/plugin.wasm
```

or with WABT:

```bash
wat2wasm plugin.wat -o rust/plugin.wasm
```

Then pack the directory as `.ayup` with `scripts/pack-plugin.ps1`.

## Limits enforced by the host

`ayu-wasm` instantiates the module with no imports and enforces:

* fuel per call (default 5,000,000);
* 16 MiB linear-memory ceiling;
* 256 KiB input/output JSON ceiling;
* one isolated `Store` per plugin; a trap drops the instance.

The runtime does not yet expose host functions (messages, storage, UI). Those
will be added as permission-gated imports in a later ABI revision; this example
is intentionally a pure transform.
