"""Host process for AyuRust Python plugins.

Chaquopy runs CPython inside the app process. This module is deliberately the
only bridge: plugins never receive Android objects. Two plugin shapes are
supported:

* native AyuRust plugins with ``def on_event(event)`` and the tiny ``ayu``
  module (log + per-plugin key/value storage);
* exteraGram/AyuGram style plugins with metadata constants and one
  ``BasePlugin`` subclass, provided by the compatibility shims installed here.

The shims cover the pure-Python part of the exteraGram SDK: lifecycle
(``on_plugin_load``/``on_plugin_unload``), settings through
``create_settings()`` and ``get_setting``/``set_setting``, menu registration
(returned in the ``menu`` payload and executable through ``menu_click``) and the
``ui.settings`` dataclasses. A single-file plugin keeps its on-disk extension,
including ``.plugin``: the loader names the source loader explicitly instead of
guessing from the suffix.

Send-message hooks are the one hook kind the host executes: ``run_send_hooks``
(JSON text) and ``run_send_hooks_map`` (ready dict for Chaquopy) build a fresh
plugin instance for every registered plugin, run
``on_send_message_hook(account, params)`` in priority order and fold
``HookResult`` MODIFY/CANCEL into a plain ``{"strategy", "message"}`` answer that
the Kotlin side can apply before sending. Every other hook is recorded only.
Anything that needs Telegram's Java classes or a real hook is not emulated and
raises an explicit error when used, instead of silently doing nothing.
"""

import json
import os
import sys
import threading
import traceback
import types
import inspect
import hashlib
import tempfile
import zipfile

# Per-run state, filled by run() and read by the `ayu` module.
_state = {"plugin_id": "", "storage_allowed": False, "kv_dir": ""}
_memory_settings = {}


def _kv_path(plugin_id):
    return os.path.join(_state["kv_dir"], plugin_id.replace("/", "_") + ".json")


def _load_kv(plugin_id):
    path = _kv_path(plugin_id)
    try:
        with open(path, "r", encoding="utf-8") as handle:
            data = json.load(handle)
            return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _save_kv(plugin_id, values):
    path = _kv_path(plugin_id)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(values, handle, ensure_ascii=False)


def _make_ayu_module():
    module = types.ModuleType("ayu")

    def log(message):
        print("[plugin:{}] {}".format(_state["plugin_id"], message), flush=True)

    def kv_get(key, default=None):
        if not _state["storage_allowed"]:
            raise PermissionError("storage permission is not granted")
        return _load_kv(_state["plugin_id"]).get(str(key), default)

    def kv_set(key, value):
        if not _state["storage_allowed"]:
            raise PermissionError("storage permission is not granted")
        values = _load_kv(_state["plugin_id"])
        values[str(key)] = value
        _save_kv(_state["plugin_id"], values)
        return True

    module.log = log
    module.kv_get = kv_get
    module.kv_set = kv_set
    return module


# --------------------------------------------------------------------------- #
# exteraGram compatibility shims
# --------------------------------------------------------------------------- #


def _settings_persistable():
    return bool(str(_state.get("kv_dir") or ""))


def _setting_store():
    """Host-owned settings store, independent of the plugin storage grant.

    Settings are part of the compatibility layer, not of ``ayu.kv_*``: without
    the grant a plugin cannot read arbitrary key/value data through ``ayu``,
    while editable settings still survive a restart.
    """
    if _settings_persistable():
        return _load_kv(_state["plugin_id"])

    plugin_id = _state["plugin_id"]
    return _memory_settings.setdefault(plugin_id, {})


def _save_setting(key, value):
    if _settings_persistable():
        values = _load_kv(_state["plugin_id"])
        values[str(key)] = value
        _save_kv(_state["plugin_id"], values)
    else:
        _memory_settings.setdefault(_state["plugin_id"], {})[str(key)] = value


class _PluginLogger:
    def __init__(self, plugin_id):
        self._plugin_id = plugin_id

    def _write(self, level, message, *args):
        try:
            text = message % args if args else str(message)
        except (TypeError, ValueError):
            text = " ".join([str(message)] + [str(arg) for arg in args])
        print("[plugin:{}][{}] {}".format(self._plugin_id, level, text), flush=True)

    def debug(self, message, *args):
        self._write("debug", message, *args)

    def info(self, message, *args):
        self._write("info", message, *args)

    def warning(self, message, *args):
        self._write("warning", message, *args)

    def error(self, message, *args):
        self._write("error", message, *args)

    def exception(self, message="", *args):
        self._write("error", message, *args)
        traceback.print_exc()

    def dump(self, value):
        self._write("debug", repr(value))


class HookStrategy:
    DEFAULT = "DEFAULT"
    CANCEL = "CANCEL"
    MODIFY = "MODIFY"
    MODIFY_FINAL = "MODIFY_FINAL"


class AppEvent:
    START = "START"
    STOP = "STOP"
    PAUSE = "PAUSE"
    RESUME = "RESUME"


class MenuItemType:
    MESSAGE_CONTEXT_MENU = "message_context"
    DRAWER_MENU = "drawer"
    MAIN_MENU = "main"
    CHAT_ACTION_MENU = "chat_action"
    PROFILE_ACTION_MENU = "profile_action"


class HookResult:
    """Result of a hook; only plain data, no Java objects."""

    def __init__(self, strategy=HookStrategy.DEFAULT, request=None, response=None,
                 update=None, updates=None, params=None):
        self.strategy = strategy
        self.request = request
        self.response = response
        self.update = update
        self.updates = updates
        self.params = params


class MenuItemData:
    def __init__(self, menu_type, text, on_click, item_id=None, icon=None,
                 subtext=None, condition=None, priority=0):
        self.menu_type = menu_type
        self.text = text
        self.on_click = on_click
        self.item_id = item_id
        self.icon = icon
        self.subtext = subtext
        self.condition = condition
        self.priority = priority

    def to_dict(self):
        return {
            "menuType": str(self.menu_type),
            "text": str(self.text),
            "itemId": self.item_id,
            "subtext": self.subtext,
            "priority": self.priority,
        }


class BasePlugin:
    """Documented exteraGram plugin base, reduced to the portable surface."""

    def __init__(self):
        self.logger = _PluginLogger(_state["plugin_id"])
        self._hooks = []
        self._menu_items = {}
        self._next_menu_id = 0

    # Lifecycle -----------------------------------------------------------
    def on_plugin_load(self):
        pass

    def on_plugin_unload(self):
        pass

    def on_app_event(self, event_type):
        pass

    # Registration (recorded for introspection; not executed) -------------
    def add_hook(self, name, match_substring=False, priority=0):
        # exteraGram's signature is add_hook(name, priority=0); a positional
        # integer in the second slot is a priority, not a match flag.
        if isinstance(match_substring, int) and not isinstance(match_substring, bool):
            priority = match_substring
            match_substring = False
        self._hooks.append((str(name), bool(match_substring), int(priority)))

    def add_on_send_message_hook(self, priority=0):
        self.add_hook("on_send_message_hook", priority=priority)

    def add_menu_item(self, data):
        self._next_menu_id += 1
        item_id = data.item_id or "item-{}".format(self._next_menu_id)
        self._menu_items[item_id] = data
        return item_id

    def remove_menu_item(self, item_id):
        self._menu_items.pop(item_id, None)

    # Settings ------------------------------------------------------------
    def get_setting(self, key, default=None):
        return _setting_store().get(str(key), default)

    def set_setting(self, key, value, reload_settings=False):
        _save_setting(key, value)
        if reload_settings:
            self.on_settings_reload()

    def export_settings(self):
        return dict(_setting_store())

    def import_settings(self, settings, reload_settings=True):
        for key, value in dict(settings).items():
            _save_setting(key, value)
        if reload_settings:
            self.on_settings_reload()

    def on_settings_reload(self):
        pass

    def create_settings(self):
        return []

    # Legacy --------------------------------------------------------------
    def log(self, message):
        self.logger.info("%s", message)

    def client(self, account=0):
        return _ClientProxy(account)


class _ClientProxy:
    """Placeholder for ``self.client(account)``; message access is not wired."""

    def __init__(self, account):
        self.account = account

    def __getattr__(self, name):
        def unsupported(*args, **kwargs):
            raise NotImplementedError(
                "client.%s() is not available in AyuRust yet; "
                "use the native plugin API instead" % name
            )
        return unsupported


def _make_setting_item(name):
    class SettingItem:
        kind = name

        def __init__(self, *args, **kwargs):
            self.args = args
            self.kwargs = kwargs

        def __repr__(self):
            fields = ", ".join("{}={!r}".format(k, v) for k, v in self.kwargs.items())
            return "{}({})".format(name, fields)

        def to_dict(self):
            return {"kind": name, **{k: v for k, v in self.kwargs.items()
                                     if isinstance(v, (str, int, float, bool, type(None)))}}

    SettingItem.__name__ = name
    return SettingItem


class _DynamicModule(types.ModuleType):
    """Module whose unknown attributes become stubs, for SDK import parity."""

    def __init__(self, name, factory=None):
        super().__init__(name)
        self._factory = factory or (lambda attr: _make_setting_item(attr))

    def __getattr__(self, attr):
        if attr.startswith("__"):
            raise AttributeError(attr)
        value = self._factory(attr)
        setattr(self, attr, value)
        return value


def _make_android_utils_module():
    """``android_utils`` shim.

    AyuRust has no Java UI bridge yet, so nothing can be posted to another
    thread. ``run_on_ui_thread`` therefore runs the callback immediately in the
    calling thread and returns its value; callers must not assume it is
    deferred. Unknown names keep falling back to inert stubs, so imports from
    real plugins do not fail.
    """
    module = _DynamicModule("android_utils")

    def run_on_ui_thread(callback):
        """Run ``callback`` now, in the calling thread (no UI bridge yet).

        exteraGram posts this callback to the Android main thread. The AyuRust
        host has no UI bridge, so the call is synchronous: it executes
        immediately, on whatever thread is calling, and returns the callback's
        result. Blocking UI work must not be done here.
        """
        if not callable(callback):
            raise TypeError("run_on_ui_thread expects a callable")
        return callback()

    module.run_on_ui_thread = run_on_ui_thread
    # Older plugins use the long name; it means the same thing here.
    module.run_on_main_thread = run_on_ui_thread
    return module


def _install_shims():
    base = types.ModuleType("base_plugin")
    base.BasePlugin = BasePlugin
    base.HookResult = HookResult
    base.HookStrategy = HookStrategy
    base.AppEvent = AppEvent
    base.MenuItemData = MenuItemData
    base.MenuItemType = MenuItemType
    sys.modules["base_plugin"] = base

    ui = _DynamicModule("ui", factory=lambda attr: _DynamicModule("ui." + attr))
    settings = _DynamicModule("ui.settings", factory=_make_setting_item)
    ui.settings = settings
    sys.modules["ui"] = ui
    sys.modules["ui.settings"] = settings

    for name in ("client_utils", "file_utils", "hook_utils",
                 "intents", "extera_utils", "logging_utils"):
        sys.modules[name] = _DynamicModule(name)
    sys.modules["android_utils"] = _make_android_utils_module()


def _json_safe(value):
    try:
        json.dumps(value)
        return value
    except (TypeError, ValueError):
        return repr(value)


def _setting_options(value):
    """Normalizes Selector items to ``[{"text", "value"}, ...]``."""
    if not isinstance(value, (list, tuple)):
        return []
    options = []
    for item in value:
        if isinstance(item, dict):
            text = item.get("text", item.get("label", item.get("value")))
            option_value = item.get("value", item.get("id", text))
        elif isinstance(item, (list, tuple)) and len(item) >= 2:
            text, option_value = item[0], item[1]
        else:
            text = item
            option_value = item
        if text is None and option_value is None:
            continue
        options.append({
            "text": str(text if text is not None else option_value),
            "value": _json_safe(option_value),
        })
    return options


def _settings_summary(plugin):
    try:
        items = plugin.create_settings() or []
    except Exception:  # noqa: BLE001 - a broken settings page must not crash the run
        return []
    summary = []
    for item in items:
        if not hasattr(item, "to_dict"):
            summary.append({"kind": type(item).__name__, "repr": repr(item)})
            continue
        data = item.to_dict()
        kwargs = getattr(item, "kwargs", {}) or {}
        key = kwargs.get("key")
        if key is not None:
            default = kwargs.get("default")
            try:
                value = plugin.get_setting(str(key), default)
            except Exception:  # noqa: BLE001 - a broken getter falls back to default
                value = default
            data["key"] = str(key)
            data["value"] = _json_safe(value)
            options = _setting_options(kwargs.get("items"))
            if options:
                data["options"] = options
        summary.append(data)
    return summary


def _coerce_setting(raw, current):
    """Keeps a setting's Python type when the UI sends strings back."""
    if isinstance(current, bool):
        if isinstance(raw, str):
            lowered = raw.strip().lower()
            if lowered in ("true", "1", "yes", "on"):
                return True
            if lowered in ("false", "0", "no", "off"):
                return False
        return bool(raw)
    if isinstance(current, int) and not isinstance(current, bool):
        try:
            return int(raw)
        except (TypeError, ValueError):
            return current
    if isinstance(current, float):
        try:
            return float(raw)
        except (TypeError, ValueError):
            return current
    if isinstance(current, str):
        return "" if raw is None else str(raw)
    return raw


def _setting_defaults(plugin):
    """Defaults declared by ``create_settings``, keyed by setting name."""
    defaults = {}
    try:
        items = plugin.create_settings() or []
    except Exception:  # noqa: BLE001 - apply must work with a broken settings page
        return defaults
    for item in items:
        kwargs = getattr(item, "kwargs", {}) or {}
        key = kwargs.get("key")
        if key is not None:
            defaults[str(key)] = kwargs.get("default")
    return defaults


def _apply_settings(plugin, event):
    """Applies a ``{"event":"settings_apply","args":[values]}`` payload."""
    args = event.get("args") if isinstance(event, dict) else None
    values = args[0] if isinstance(args, list) and args else args
    if not isinstance(values, dict):
        raise ValueError("settings_apply requires an object in args[0]")
    defaults = _setting_defaults(plugin)
    applied = {}
    for key, raw in values.items():
        name = str(key)
        current = plugin.get_setting(name, defaults.get(name))
        value = _coerce_setting(raw, current)
        plugin.set_setting(name, value)
        applied[name] = value
    plugin.on_settings_reload()
    return {"applied": applied}


def _menu_payload(plugin):
    """Menu items visible to the UI, ordered by priority."""
    items = []
    for item_id, data in sorted(
        getattr(plugin, "_menu_items", {}).items(),
        key=lambda pair: pair[1].priority,
    ):
        items.append(
            {
                "id": item_id,
                "text": str(data.text),
                "menuType": str(data.menu_type),
                "subtext": data.subtext,
                "priority": data.priority,
            }
        )
    return items


def _accepts_positional(handler):
    try:
        signature = inspect.signature(handler)
    except (TypeError, ValueError):
        return True
    positional = (
        inspect.Parameter.POSITIONAL_ONLY,
        inspect.Parameter.POSITIONAL_OR_KEYWORD,
        inspect.Parameter.VAR_POSITIONAL,
    )
    return any(parameter.kind in positional for parameter in signature.parameters.values())


def _menu_click(plugin, event):
    args = event.get("args") if isinstance(event, dict) else None
    if not isinstance(args, list) or not args:
        raise LookupError("menu_click requires the item id in args[0]")
    requested = args[0]
    items = getattr(plugin, "_menu_items", {})
    if requested in items:
        data = items[requested]
    else:
        data = next(
            (item for key, item in items.items() if str(key) == str(requested)),
            None,
        )
    if data is None:
        raise LookupError("menu item not found: {}".format(requested))
    if _accepts_positional(data.on_click):
        return data.on_click(data)
    return data.on_click()


def _find_plugin_class(module):
    for value in module.__dict__.values():
        if (
            isinstance(value, type)
            and issubclass(value, BasePlugin)
            and value is not BasePlugin
            and value.__module__ == module.__name__
        ):
            return value
    return None


def _extract_plugin_archive(path, entry):
    """Extracts an .ayup/.elyx/.eaf archive with zip-slip protection.

    The Rust installer stores the package as a single file; CPython cannot
    execute ZIP bytes as source. Keeping the extracted copy under the host's
    package cache makes subsequent runs cheap while a changed archive gets a
    different hash directory.
    """
    with open(path, "rb") as handle:
        digest = hashlib.sha256(handle.read()).hexdigest()[:16]
    cache_root = os.path.join(_state.get("kv_dir") or tempfile.gettempdir(), "_packages")
    target_dir = os.path.join(cache_root, digest)
    if not os.path.isdir(target_dir):
        os.makedirs(target_dir, exist_ok=True)
        root = os.path.realpath(target_dir)
        with zipfile.ZipFile(path) as archive:
            for member in archive.infolist():
                name = member.filename.replace("\\", "/")
                if not name or name.endswith("/"):
                    continue
                if name.startswith("/") or ".." in name.split("/"):
                    raise ValueError("unsafe archive entry: " + name)
                destination = os.path.realpath(os.path.join(target_dir, name))
                if not destination.startswith(root + os.sep):
                    raise ValueError("archive entry escapes package directory")
                os.makedirs(os.path.dirname(destination), exist_ok=True)
                with archive.open(member) as source, open(destination, "wb") as output:
                    output.write(source.read())
    source = entry or "main.py"
    source_path = os.path.realpath(os.path.join(target_dir, source))
    if not source_path.startswith(os.path.realpath(target_dir) + os.sep):
        raise ValueError("archive entry escapes package directory")
    if not os.path.isfile(source_path):
        for candidate in ("main.py", "plugin.py", "__init__.py"):
            fallback = os.path.join(target_dir, candidate)
            if os.path.isfile(fallback):
                source_path = fallback
                break
    if not os.path.isfile(source_path):
        raise FileNotFoundError("plugin archive entry not found: " + source)
    return source_path, target_dir


def _load_plugin(path, entry):
    module_name = "ayu_plugin"
    if os.path.isfile(path) and zipfile.is_zipfile(path):
        source, base = _extract_plugin_archive(path, entry)
    elif os.path.isdir(path):
        source = os.path.join(path, entry or "main.py")
        base = path
    else:
        source = path
        base = os.path.dirname(path)
    if not os.path.isfile(source):
        raise FileNotFoundError("plugin entry not found: " + source)

    if base not in sys.path:
        sys.path.insert(0, base)
    import importlib.util
    from importlib.machinery import SourceFileLoader

    # Always reload: plugins keep no state between runs, and edits on disk must
    # be picked up without restarting the app.
    sys.modules.pop(module_name, None)
    # exteraGram ships ``.plugin`` files, and ``spec_from_file_location`` only
    # picks a loader for the suffixes importlib knows (`.py`, `.pyc`, `.so`).
    # Naming the source loader explicitly is what makes the real format load.
    loader = SourceFileLoader(module_name, source)
    spec = importlib.util.spec_from_file_location(module_name, source, loader=loader)
    module = importlib.util.module_from_spec(spec)
    sys.modules[module_name] = module
    spec.loader.exec_module(module)
    return module


def _dispatch(plugin, event):
    """Calls the most specific handler the plugin defines for this event."""
    name = ""
    if isinstance(event, dict):
        name = str(event.get("event") or event.get("name") or "")

    if name:
        for candidate in ("on_" + name, "on_" + name + "_hook"):
            handler = getattr(plugin, candidate, None)
            if callable(handler):
                return handler(*_event_args(event, candidate))

    if name in ("start", "stop", "pause", "resume"):
        handler = getattr(plugin, "on_app_event", None)
        if callable(handler):
            return handler(name.upper())

    handler = getattr(plugin, "on_event", None)
    if callable(handler):
        return handler(event)
    return None


def _event_args(event, candidate):
    if isinstance(event, dict):
        args = event.get("args")
        if isinstance(args, list):
            return args
        if candidate.endswith("_hook"):
            return ()
    return (event,)


# --------------------------------------------------------------------------- #
# Send-message hooks
# --------------------------------------------------------------------------- #

# Plugins the host may call ``on_send_message_hook`` on, keyed by plugin id.
# Kotlin owns enable/disable, so an id removed there must also be removed with
# ``unregister_send_hook_plugin`` (or the whole map cleared); otherwise a
# disabled plugin keeps its entry until a later ``run`` for that id.
_send_specs = {}
_hook_crashes = {}
_send_lock = threading.Lock()
# Sends run one at a time: plugin import and the `ayu`/settings state are
# process-global (as in `run`), so overlapping calls would cross-talk.
_send_run_lock = threading.RLock()


class _SendMessageParams:
    """Portable stand-in for the exteraGram send-message hook params.

    Only ``message`` is meaningful to the host: a MODIFY result replaces it.
    The other attributes exist so hooks that read or write them do not fail on
    an AttributeError. No Java or Telegram object is exposed.
    """

    def __init__(self, message):
        self.message = message
        self.entities = None
        self.reply_to_msg_id = None


def _normalize_send_spec(plugin_id, path, entry="", kv_dir="", storage_allowed=False):
    """Validates one plugin spec; raises ``ValueError`` when unusable."""
    pid = str(plugin_id or "").strip()
    source = str(path or "").strip()
    if not pid or not source:
        raise ValueError("a send hook plugin needs an id and a path")
    directory = str(kv_dir or "")
    # The directory backs both the grant-gated `ayu.kv_*` module and the
    # host-owned editable settings store; only the former needs the grant.
    allowed = bool(storage_allowed)
    return {
        "id": pid,
        "path": source,
        "entry": str(entry or ""),
        "kv_dir": directory,
        "storage_allowed": allowed,
    }


def register_send_hook_plugin(plugin_id, path, entry="", kv_dir="",
                              storage_allowed=False):
    """Makes a plugin available to ``run_send_hooks``.

    ``path`` is the plugin file as stored on device (``.py`` or ``.plugin``),
    ``entry`` is the manifest entry point (ignored for a single file). The
    registration only stores plain data; the plugin is imported fresh for every
    send, so a plugin update on disk is picked up without restarting.
    """
    spec = _normalize_send_spec(plugin_id, path, entry, kv_dir, storage_allowed)
    with _send_lock:
        _send_specs[spec["id"]] = spec
    return True


def unregister_send_hook_plugin(plugin_id):
    """Forgets a plugin; returns True when an entry was removed."""
    with _send_lock:
        return _send_specs.pop(str(plugin_id), None) is not None


def clear_send_hook_plugins():
    """Forgets every registered plugin; returns how many were removed."""
    with _send_lock:
        count = len(_send_specs)
        _send_specs.clear()
    return count


def list_send_hook_plugins():
    """JSON list of the plugin ids currently registered for send hooks."""
    with _send_lock:
        return json.dumps(sorted(_send_specs))


def _activate_plugin_state(spec):
    """Points the `ayu` module and settings store at one plugin."""
    _state["plugin_id"] = spec["id"]
    _state["storage_allowed"] = spec["storage_allowed"]
    _state["kv_dir"] = spec["kv_dir"]
    sys.modules["ayu"] = _make_ayu_module()


def _remember_send_spec(plugin_id, path, entry, kv_dir, storage_allowed):
    try:
        spec = _normalize_send_spec(plugin_id, path, entry, kv_dir, storage_allowed)
    except ValueError:
        return
    with _send_lock:
        _send_specs[spec["id"]] = spec


def _forget_send_spec(plugin_id):
    with _send_lock:
        _send_specs.pop(str(plugin_id), None)


def _record_hook_error(plugin_id, error):
    """Counts a hook crash and describes it with the exception type only.

    Returns one ``"<plugin id>: <ExceptionType>"`` string per failed hook.
    Message text is never logged or returned: a plugin exception may quote the
    message being sent. The count is process-local; Kotlin can feed the entry
    into the Rust crash budget through ``pluginReportFailure``.
    """
    count = _hook_crashes.get(plugin_id, 0) + 1
    with _send_lock:
        _hook_crashes[plugin_id] = count
    _PluginLogger(plugin_id).error(
        "send hook error: %s", type(error).__name__
    )
    return "{}: {}".format(plugin_id, type(error).__name__)


def _crash_snapshot():
    with _send_lock:
        return dict(_hook_crashes)


def _call_send_hook(handler, account, params):
    """Calls ``handler`` with the documented ``(account, params)`` shape.

    Real exteraGram hooks take two arguments. Plugins written against smaller
    variants (one argument: params; none) still run; the arity is read from the
    bound method, so ``self`` is already excluded.
    """
    try:
        signature = inspect.signature(handler)
    except (TypeError, ValueError):
        return handler(account, params)
    positional_kinds = (
        inspect.Parameter.POSITIONAL_ONLY,
        inspect.Parameter.POSITIONAL_OR_KEYWORD,
    )
    positional = [
        parameter
        for parameter in signature.parameters.values()
        if parameter.kind in positional_kinds
    ]
    has_varargs = any(
        parameter.kind is inspect.Parameter.VAR_POSITIONAL
        for parameter in signature.parameters.values()
    )
    if has_varargs or len(positional) >= 2:
        return handler(account, params)
    if len(positional) == 1:
        return handler(params)
    return handler()


def _strategy_name(value):
    """Upper-case strategy token, tolerating enums and class constants."""
    name = getattr(value, "name", value)
    return str(name or "").strip().upper()


def _hook_strategy(value):
    """Normalises a HookStrategy constant to ``default``/``modify``/``cancel``."""
    name = _strategy_name(value)
    if "CANCEL" in name:
        return "cancel"
    if "MODIFY" in name:
        return "modify"
    return "default"


def _params_message(params):
    """Reads ``message`` from an object, mapping or plain string params."""
    if isinstance(params, str):
        return params
    if isinstance(params, dict):
        value = params.get("message")
    else:
        value = getattr(params, "message", None)
    return value if isinstance(value, str) else None


def _apply_send_result(result, params, text):
    """Returns ``(decision, text, stop_chain)`` for one hook result.

    DEFAULT leaves the text alone (a plugin that mutates ``params`` in place but
    returns DEFAULT is not honoured). MODIFY replaces the text for the following
    hooks; MODIFY_FINAL does the same and ends the chain, which is the portable
    reading of "final" without Java ordering hooks. CANCEL ends the chain and
    means "do not send".
    """
    if result is None:
        return "default", text, False

    if isinstance(result, dict):
        raw_strategy = result.get("strategy")
        override = result.get("params")
        explicit = result.get("message")
    else:
        raw_strategy = getattr(result, "strategy", None)
        override = getattr(result, "params", None)
        explicit = None

    final = _strategy_name(raw_strategy) == "MODIFY_FINAL"
    decision = _hook_strategy(raw_strategy)
    if decision != "modify":
        return decision, text, decision == "cancel"

    candidate = _params_message(override)
    if candidate is None and isinstance(explicit, str):
        candidate = explicit
    if candidate is None:
        # No replacement params: the handler may have mutated the shared object.
        candidate = _params_message(params)
    new_text = candidate if isinstance(candidate, str) else text
    return "modify", new_text, final


def run_send_hooks(account: int, message: str) -> str:
    """Runs registered ``on_send_message_hook`` handlers for one send.

    Returns JSON with the same payload as ``run_send_hooks_map``:
    ``{"strategy": "default"|"modify"|"cancel", "message": "<text>",
    "errors": ["<plugin id>: <ExceptionType>", ...], "crashes": {"<id>": "<n>"}}``.
    The text is written as UTF-8 (``ensure_ascii=False``) so Cyrillic stays
    readable in logs; quotes and newlines are still escaped by ``json.dumps``
    and the output remains valid JSON.

    Hooks run in descending priority order (highest first, ties broken by plugin
    id and registration order), so a MODIFY is visible to every following hook.
    CANCEL stops the chain; the returned text is then the text so far, and the
    caller must not send.

    A failing plugin never breaks the host: the exception is counted and the
    hook is skipped. Only the exception type and plugin id leave this function
    (``errors``/``crashes``) — message text is never logged. Plugins are
    imported and instantiated fresh per call, and ``on_plugin_load`` /
    ``on_plugin_unload`` bracket the run, matching a normal ``run``.

    The plugin set comes from ``register_send_hook_plugin`` plus the plugins a
    previous ``run`` observed registering this hook. With no plugins registered
    the call is a no-op returning ``default`` and the unchanged message.
    """
    return json.dumps(run_send_hooks_map(account, message), ensure_ascii=False)


def run_send_hooks_map(account: int, message: str) -> dict:
    """Same run as ``run_send_hooks``, but as a ready dict for Chaquopy.

    Returns ``{"strategy": str, "message": str, "errors": [str, ...],
    "crashes": {str: str}}``. Chaquopy converts it to a ``java.util.Map``
    (``HashMap`` with ``String`` keys/values), so Kotlin does not need to parse
    JSON and the message keeps its exact quotes and line breaks. ``errors`` has
    one ``"<plugin id>: <ExceptionType>"`` entry per failed hook and ``crashes``
    maps a plugin id to its process-local crash count as a string.
    """
    with _send_run_lock:
        return _run_send_hooks(account, message)


def _run_send_hooks(account, message):
    text = message if isinstance(message, str) else ("" if message is None else str(message))
    _install_shims()
    strategy = "default"
    errors = []
    loaded = []
    chain = []
    with _send_lock:
        specs = sorted(_send_specs.values(), key=lambda item: item["id"])

    for spec in specs:
        plugin_id = spec["id"]
        _activate_plugin_state(spec)
        try:
            module = _load_plugin(spec["path"], spec["entry"])
            plugin_class = _find_plugin_class(module)
            if plugin_class is None:
                # Not a BasePlugin module (native `on_event` shape); it cannot
                # own a send hook, so it is simply not called.
                continue
            plugin = plugin_class()
            plugin.on_plugin_load()
        except Exception as error:  # noqa: BLE001 - one plugin must not stop others
            errors.append(_record_hook_error(plugin_id, error))
            continue

        loaded.append((spec, plugin))
        for name, _match, priority in getattr(plugin, "_hooks", []):
            if name != "on_send_message_hook":
                continue
            handler = getattr(plugin, "on_send_message_hook", None)
            if callable(handler):
                chain.append((int(priority), len(chain), spec, handler))

    chain.sort(key=lambda item: (-item[0], item[1]))
    params = _SendMessageParams(text)
    try:
        for _priority, _order, spec, handler in chain:
            _activate_plugin_state(spec)
            try:
                result = _call_send_hook(handler, account, params)
            except Exception as error:  # noqa: BLE001 - reported, hook skipped
                errors.append(_record_hook_error(spec["id"], error))
                continue
            decision, new_text, stop = _apply_send_result(result, params, text)
            text = new_text
            params.message = text
            if decision == "cancel":
                strategy = "cancel"
                break
            if decision == "modify":
                strategy = "modify"
                if stop:
                    break
    finally:
        for spec, plugin in loaded:
            _activate_plugin_state(spec)
            try:
                plugin.on_plugin_unload()
            except Exception:  # noqa: BLE001 - best effort, never replaces the result
                pass

    return {
        "strategy": strategy,
        "message": text,
        "errors": errors,
        "crashes": {
            plugin_id: str(count)
            for plugin_id, count in _crash_snapshot().items()
        },
    }


def run(plugin_id, path, entry, event_json, kv_dir, storage_allowed):
    """Execute one event for a plugin and return the result as JSON text."""
    _state["plugin_id"] = str(plugin_id)
    _state["storage_allowed"] = bool(storage_allowed)
    _state["kv_dir"] = str(kv_dir)
    sys.modules["ayu"] = _make_ayu_module()
    _install_shims()
    try:
        module = _load_plugin(str(path), entry or "")
        event = json.loads(event_json or "{}")
        plugin_class = _find_plugin_class(module)
        if plugin_class is not None:
            plugin = plugin_class()
            loaded = False
            unloaded = False
            try:
                plugin.on_plugin_load()
                loaded = True
                event_name = event.get("event") if isinstance(event, dict) else None
                if event_name == "menu_click":
                    result = _menu_click(plugin, event)
                elif event_name == "settings_apply":
                    result = _apply_settings(plugin, event)
                else:
                    result = _dispatch(plugin, event)
                # Snapshot the observable payload before unload: an unload that
                # mutates menu/settings or raises must not change it.
                settings = _settings_summary(plugin)
                menu = _menu_payload(plugin)
                hooks = [hook[0] for hook in getattr(plugin, "_hooks", [])]
                # Keep the id addressable by a later `run_send_hooks` only while
                # it still registers the hook; a plugin update that drops it is
                # forgotten, so a stale entry cannot keep editing messages.
                if "on_send_message_hook" in hooks:
                    _remember_send_spec(
                        str(plugin_id), str(path), entry or "",
                        str(kv_dir), bool(storage_allowed),
                    )
                else:
                    _forget_send_spec(str(plugin_id))
            finally:
                if loaded:
                    try:
                        plugin.on_plugin_unload()
                    except Exception:  # noqa: BLE001 - best effort, preserve result
                        pass
                    unloaded = True
            return json.dumps(
                {
                    "result": _json_safe(result),
                    "settings": settings,
                    "hooks": hooks,
                    "menu": menu,
                    "lifecycle": {"load": loaded, "unload": unloaded},
                    "compat": "exteragram",
                }
            )

        handler = getattr(module, "on_event", None)
        if handler is None:
            return json.dumps(
                {"error": "plugin defines neither on_event(event) nor a BasePlugin subclass"}
            )
        result = handler(event)
        return json.dumps(
            {"result": _json_safe(result if result is not None else None), "menu": []}
        )
    except Exception as error:  # noqa: BLE001 - plugin failures are reported, not raised
        return json.dumps(
            {
                "error": "{}: {}".format(type(error).__name__, error),
                "trace": traceback.format_exc(limit=3),
            }
        )
