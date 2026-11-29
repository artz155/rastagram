# Plugins

AyuRust runs two plugin runtimes and imports three package formats.

| Runtime | Format | Execution | Status |
|---|---|---|---|
| WebAssembly (`wasm32-wasip1`) | `.ayup` (ZIP with `manifest.json` + `.wasm`) | `wasmi` sandbox, fuel/memory caps, host functions gated per call | Implemented |
| Python (CPython via Chaquopy 16) | `.py`, `.elyx`, `.eaf` | In-process CPython, one entry function, crash budget; no timeout or filesystem sandbox | Implemented (limited host API) |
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
`storage_allowed`; the host raises `PermissionError` when it is false. This
grant only gates the `ayu` key/value helpers — it is not a filesystem sandbox
for CPython (see the execution boundary below).

## Python host API

```python
import ayu

def on_event(event):          # required entry point
    ayu.log("text")            # goes to logcat, prefixed with the plugin id
    ayu.kv_get("key", None)    # needs the storage grant
    ayu.kv_set("key", value)   # JSON-serialisable values only
    return {"ok": True}        # returned to the UI as JSON
```

The `ayu` module exposes exactly `log`, `kv_get` and `kv_set`; it contains no
Android objects, MTProto session, database handle or file path. That is the
module boundary, not a process sandbox: Python still runs in the app process,
so the standard library (`import os`, `open()`, sockets) is available and any
file readable by the app uid is reachable if its path is known. Enforcing the
module boundary against arbitrary Python would require process isolation, which
AyuRust does not implement.

`on_event` runs synchronously on an IO thread. There is **no hard timeout and no
cancellation**: a plugin that blocks keeps the call running until it returns.
Exceptions and JSON `error` results are mirrored into the Rust registry via
`plugin_report_failure`; three consecutive failures disable the plugin
(`max_crashes`), and a later success resets the counter without re-enabling it.
Safe Mode is available as a **Safe mode** switch on the Plugins screen: turning
it on disables every plugin and blocks enabling them, turning it off only
removes the block and re-enables nothing. The state is persisted by the
registry.

Example: `plugins/examples/hello.py`.

## exteraGram / AyuGram compatibility layer

Single-file plugins written for exteraGram are loaded through shims installed by
`android/app/src/main/python/ayu_host.py`. Both shapes are detected:

* a module with `def on_event(event)` is called the native way;
* a module with metadata constants and a `BasePlugin` subclass is instantiated,
  `on_plugin_load()` runs, the event is dispatched to `on_<event>`, `on_event`
  or `on_app_event`, then `on_plugin_unload()` runs once (best-effort);
  `create_settings()` is collected for the UI.

Shimmed modules: `base_plugin` (`BasePlugin`, `HookResult`, `HookStrategy`,
`AppEvent`, `MenuItemData`, `MenuItemType`), `ui.settings` (all documented row
classes, stored as plain dataclasses), `android_utils`, `client_utils`,
`file_utils`, `hook_utils`, `intents`, `extera_utils`.

What works and what does not:

| Surface | Fact |
|---|---|
| Metadata | Top-level constants are parsed at import; no metadata is re-exposed in the run payload. |
| Settings | `create_settings()` rows are returned in the run payload and rendered in the plugin card. Rows with a `key` are editable: switches toggle inline, selectors open their options, text/number inputs open a dialog. Edits run a `settings_apply` event, so `on_settings_reload()` fires and the refreshed values come back in the same payload. Values are stored by the host and survive restarts; the `storage` grant still only gates `ayu.kv_*`. |
| Load/unload | One plugin instance per run. `on_plugin_load()` then the handler then `on_plugin_unload()`; unload is best-effort and never replaces the handler result or error. |
| Menu | `add_menu_item` rows are returned in `menu` (sorted by priority) and shown as buttons in the plugin card. `menu_click` invokes `on_click`; unknown ids return a host error. |
| Hooks | `add_hook` records every name; only `on_send_message_hook` executes (DEFAULT/MODIFY/CANCEL for outgoing text). A failed hook is reported to the Rust crash budget and on the plugin card (`lastFailure`), and the chat shows a transient notice; the message still sends unless the hook cancels it. Other hooks are returned as names and are not run against real traffic. |
| Events | `on_event(event)` and `menu_click` run only through an explicit `run`. App events (`start`/`stop`/`pause`/`resume`) are not dispatched automatically; a manual event can still reach `on_app_event`. |
| Python limits | CPython runs in the app process: no hard timeout, no cancellation, no filesystem sandbox; `open()`/`os`/sockets are available, so process isolation would be required for a real sandbox. |
| Crash budget | Python exceptions and JSON `error` results increment the Rust crash counter; three consecutive failures disable the plugin. A later success resets the counter without re-enabling it. |
| Safe Mode | The Plugins screen has a Safe mode switch. Enabling disables every plugin and blocks enabling; disabling only removes the block and enables nothing. State is persisted. |
| `self.client(...)`, `client_utils.send_message`, media access | Raises `NotImplementedError` with an explicit message. |
| Reflection, Xposed hooks, Telegram Java classes | Not portable, by design. |

Bundled examples (install from **Plugins → download icon** or copy from
`android/app/src/main/assets/plugins/`): `ping.py`, `server_status.py` and
`settings_demo.py`. All three use only the portable subset and standard Python;
the demo shows the editable switch/selector/text settings bridge.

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
access. WebAssembly is a real sandbox: unknown imports are rejected before
execution and an infinite loop runs out of fuel. Python is not sandboxed at the
process level; a plugin that imports `org.telegram.*` still cannot run here
because those Java classes do not exist, but that is API incompatibility, not
isolation.
