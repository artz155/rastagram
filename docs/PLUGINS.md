# Plugins

AyuRust runs two plugin runtimes and imports three package formats.

| Runtime | Format | Execution | Status |
|---|---|---|---|
| WebAssembly (`wasm32-wasip1`) | `.ayup` (ZIP with `manifest.json` + `.wasm`) | `wasmi` sandbox, fuel/memory/fuel caps, host functions gated per call | Implemented |
| Python 3.8 (CPython via Chaquopy) | `.py`, `.elyx`, `.eaf` | In-process CPython, one entry function, exceptions counted as crashes | Implemented (view-only host API) |
| Xposed modules | `.apk` | Would require hooking the official Telegram client's internals | **Not portable**, see below |

## Package formats

* `.ayup` — ZIP containing `manifest.json` and the runtime file named by
  `entry_point`. Optional `signature.json` with an Ed25519 signature over the
  sorted entries (see `docs/SECURITY.md`).
* `.elyx` / `.eaf` — exteraGram plugin archives. AyuRust reads `refmap`,
  `metainfo` (YAML/JSON), requirements and dependencies and converts them into a
  manifest. Java bytecode is not executed.
* `.py` — legacy exteraGram Python script. Metadata is read from plain
  top-level assignments (`__id__`, `__name__`, `__description__`, `__author__`,
  `__version__`, `__app_version__`, `__sdk_version__`, `__requirements__`).

## Permissions

Twelve permissions exist; every declared permission is shown with a risk level
before installation, and nothing is granted by default.

`messages.read`, `messages.send`, `messages.modify`, `messages.delete`,
`chats.read`, `chats.modify`, `notifications`, `media.read`, `storage`,
`network`, `ui`, `account.read`.

WebAssembly plugins receive the storage grant per host call
(`ayu.kv_get` / `ayu.kv_set`). Python plugins receive a boolean
`storage_allowed`; the host raises `PermissionError` when it is false.

## Python host API

```python
import ayu

def on_event(event):          # required entry point
    ayu.log("text")            # goes to logcat, prefixed with the plugin id
    ayu.kv_get("key", None)    # needs the storage grant
    ayu.kv_set("key", value)   # JSON-serialisable values only
    return {"ok": True}        # returned to the UI as JSON
```

The host deliberately exposes **no** Android objects, no MTProto session, no
file system and no network. `on_event` runs on an IO thread; an exception is
returned as `{"error": ..., "trace": ...}` and increments the plugin crash
counter (the registry disables a plugin after repeated failures).

Example: `plugins/examples/hello.py`.

## exteraGram and AyuGram

Both clients are GPL-3.0 (Telegram Android is GPL-2.0; this project is
GPL-3.0-or-later), so reading their sources is fine and their plugin *formats*
are reusable. Their execution model is not portable:

* exteraGram embeds CPython with Chaquopy — which AyuRust now does too for
  `.py` plugins — but its Python API calls **Java methods of the Telegram
  Android classes** (`TMessagesProj`), and its "full" flavour adds native hooks
  (lsplant, shadowhook, `com.exteragram.hook`) for Xposed-style modules. Those
  classes do not exist in a Compose + Rust client.
* AyuGram4A is a fork of exteraGram; its public tree has been frozen since 2023
  and it inherits the same Java-bound plugin API.

Therefore AyuRust executes the Python *language* surface (log + key/value +
events) and keeps its own WebAssembly ABI for anything that needs message or UI
access. A plugin that imports `org.telegram.*` cannot run here by design: the
sandbox is the product decision, not a missing feature.
