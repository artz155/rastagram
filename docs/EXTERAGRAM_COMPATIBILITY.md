# exteraGram compatibility

AyuRust aims for **maximum practical compatibility** with the exteraGram plugin
ecosystem, measured in explicit levels — not a blanket claim that every existing
plugin will work.

Research source: the official exteraGram plugin documentation
(<https://plugins.exteragram.app/docs>, accessed 2026-11-24) and the public
repository metadata. No exteraGram source code is copied into this project.

## Verified facts about the exteraGram plugin system

* Plugins are Python and run in-app through a plugin engine built on
  **Chaquopy v16**, **Python 3.11**, plus Xposed-style method hooking.
* Current SDK baseline at the time of research: **1.4.4.3**; recommended app
  version **12.5.1+**. Older hosts enter Safe Mode and refuse plugin init.
* A single-file plugin is a `.py` file on device (distributed as `.plugin` in
  some repositories) containing:
  * metadata as **plain top-level assignments**: `__id__`, `__name__`,
    `__description__`, `__author__`, `__version__`, `__icon__`,
    `__app_version__`, `__sdk_version__`, `__requirements__`, `__category__`,
    legacy `__min_version__`.
  * one class inheriting `BasePlugin` from `base_plugin`.
* The loader parses metadata with Python's **AST**; dynamically computed
  metadata is not metadata.
* `__id__` rules: 2–32 chars, starts with a latin letter, then latin letters,
  digits, `_` or `-`. `__name__` is the only other required field.
* Hooks must be registered (e.g. `add_on_send_message_hook()`); implementing a
  method alone does nothing.
* Settings UI comes from `ui.settings` dataclasses (`Header`, `Switch`, `Input`,
  `Text`, …), persisted by the host.
* Rich API modules: `base_plugin`, `android_utils`, `client_utils`, `file_utils`,
  `hook_utils`, `ui.*`, `extera_utils.*`.
* **Elyx** is the structured archive format: a ZIP-compatible `.elyx`/`.eaf`
  with `refmap.yml` pointing to `metainfo.yml`, `main.py`, assets, locales and
  wheels. Its metadata is YAML/JSON outside the source.
* Plugin files live under the app's private `files/plugins/` directory; the
  development server listens on `127.0.0.1:42690`.
* exteraGram is a Telegram Android fork licensed **GPL-2.0**; the GitHub
  repository is archived (development continues elsewhere). The plugin SDK is
  documented independently at plugins.exteragram.app.

## Compatibility levels

### Level 1 — metadata and packaging (implemented)

* Parse `.py` / `.plugin` metadata statically without executing code
  (`ayu-plugins::python_metadata`), including lists for requirements/categories
  and legacy `__min_version__`.
* Convert to a versioned manifest; validate id/version/entry point; never grant
  permissions implicitly.
* Inspect `.ayup` ZIP packages: manifest, entry point, limits, traversal
  rejection, signature presence.
* Inspect Elyx `.elyx`/`.eaf`/`.elyx.zip` archives: discover `refmap.yml`
  (YAML or JSON), resolve `metainfo`/`main`, parse YAML/JSON metadata,
  requirements and plugin dependencies, and map them to a native manifest.
* Install/import UI and version/dependency display.

Limits: Elyx assets, localization and wheels are not installed yet; `.ayup` is
the native package format, import of legacy single files is metadata-only until
the Python runtime exists.

### Level 2 — Python SDK surface (partially implemented)

Implemented clean-room against the documented API:

* `BasePlugin` lifecycle: load/unload once per run, `AppEvent`, settings persistence;
* `create_settings()` rows parsed into JSON and rendered in the plugin card as
  editable Compose rows (switch, selector, text input); values persist through
  the host-owned settings store;
* hook registration recorded and reported (execution pending); menu items are
  returned in the run payload and `menu_click` invokes their handler;
* plugin-private key/value storage through the registry grant;
* per-plugin crash budget, including Python failures; auto-disable after three
  consecutive crashes.

Still missing:

* executing hooks against real MTProto traffic and outgoing messages;
* `client_utils` (send/edit message, dialog/message DTOs);
* rendering the remaining exotic settings row kinds (sliders, colour pickers);
* network egress gating (CPython sockets are currently available to plugins);
* a hard timeout or cancellation for a running Python plugin;
* a filesystem sandbox for CPython.

Constraints:

* Python runs **in-process** through Chaquopy. The `ayu` module exposes only
  log/key-value, but CPython retains the standard library: `open()`, `os` and
  sockets work, and app-private files are reachable by path. This is not a
  process sandbox and requires process isolation to fix.
* The `network` permission is declared but not enforced against raw CPython
  sockets; `requests`-style proxying is not implemented.
* A plugin that expects host Java classes will not run unmodified.

### Level 3 — Java reflection / Xposed-style hooks (not promised)

exteraGram plugins can reflect into Telegram's Java classes, replace methods and
proxy classes (`class proxy`, Xposed-style hooks). AyuRust is a different client
with a different UI and no Telegram Java classes, so those hooks have no target.

We will provide **safe analogues** where the intent can be expressed as a
documented AyuRust event (e.g. message transform hooks, custom settings rows),
and we will not fabricate compatibility. Plugins that depend on
`org.telegram.*` internals must be considered incompatible until ported to the
AyuRust Plugin API.

## Installation formats

| Format | Level | Status |
|---|---|---|
| `.ayup` (native) | 1 | Inspection + manifest validation + installer UI implemented |
| `.py` / `.plugin` (single file) | 2 (portable subset) | Metadata, per-run lifecycle, editable settings, menu clicks, hook registration; `on_send_message_hook` executes for outgoing text, other hooks are recorded only |
| `.elyx` / `.eaf` (Elyx) | 1 metadata | `refmap`/`metainfo` import implemented; assets/wheels/execution TODO |
| exteraGram plugin repository index (`extera-plugins.json`) | 1 | Not implemented; schema known (id/name/version/file/sha256/size) |

## Security posture for imported plugins

* Importing does not execute code.
* No permission is granted by import; the install dialog must show every
  requested capability with its risk level.
* `account.read` is never granted to an untrusted package.
* Ed25519 signatures are verified over all entries; trust in the signer is a
  separate explicit user decision. Unsigned/invalid packages are labelled and
  still require capability grants.
* Three crashes disable a plugin; the crash budget covers both Python and WASM.
  Safe Mode is available from the Plugins screen: it disables every plugin and
  blocks enabling them; leaving it only removes the block.
* Plugin key/value data is namespaced. Uninstall clears the SQLite entries; the
  Python host's `python_kv/*.json` file is not removed by uninstall today.

## Licensing and legal constraints

* exteraGram is GPL-2.0. AyuRust is GPL-3.0-or-later. **GPL-2.0-only code cannot
  be copied into this project** without changing the license or obtaining
  permission.
* This repository contains only original code derived from public documentation
  and observed file formats; the metadata parser and manifest model are
  independent implementations.
* Do not redistribute third-party plugin files or Telegram assets without the
  author's license.
* Plugin authors own their code; the installer must display the author and a
  permission summary before enabling anything.

## Honest compatibility statement

At this commit:

* **Level 1 metadata**: works for documented single-file plugins (tested parser).
* **Level 1 packaging**: works for `.ayup` and Elyx metadata/refmap; repository
  index import pending.
* **Level 2**: the portable Python subset runs — `BasePlugin` plugins load,
  settings are persisted and `create_settings()` is parsed. Hooks and
  `client_utils` are not executed yet, so plugins that depend on them do not do
  their work.
* **Level 3**: intentionally unsupported.

Any claim of "runs every exteraGram plugin" would be false until hooks and the
client utilities are implemented and tested against real plugins.
