"""Host process for AyuRust Python plugins.

Chaquopy runs CPython inside the app process. This module is deliberately the
only bridge: plugins never receive Android objects, they get a tiny `ayu`
module (log + key/value storage) and one entry point, `on_event(event)`.

The Kotlin side calls :func:`run` on an IO thread and treats any exception as a
plugin crash (the registry disables a plugin after repeated failures).
"""

import json
import os
import sys
import traceback

# Per-run state, filled by run() and read by the `ayu` module.
_state = {"plugin_id": "", "storage_allowed": False, "kv_dir": ""}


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
    import types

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


def _load_plugin(path, entry):
    module_name = "ayu_plugin"
    if os.path.isdir(path):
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

    spec = importlib.util.spec_from_file_location(module_name, source)
    module = importlib.util.module_from_spec(spec)
    sys.modules[module_name] = module
    spec.loader.exec_module(module)
    return module


def run(plugin_id, path, entry, event_json, kv_dir, storage_allowed):
    """Execute one event for a plugin and return the result as JSON text."""
    _state["plugin_id"] = str(plugin_id)
    _state["storage_allowed"] = bool(storage_allowed)
    _state["kv_dir"] = str(kv_dir)
    sys.modules["ayu"] = _make_ayu_module()
    try:
        module = _load_plugin(str(path), entry or "")
        event = json.loads(event_json or "{}")
        handler = getattr(module, "on_event", None)
        if handler is None:
            return json.dumps({"error": "plugin has no on_event(event) function"})
        result = handler(event)
        return json.dumps({"result": result if result is not None else None})
    except Exception as error:  # noqa: BLE001 - plugin failures are reported, not raised
        return json.dumps(
            {
                "error": "{}: {}".format(type(error).__name__, error),
                "trace": traceback.format_exc(limit=3),
            }
        )
