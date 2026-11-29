"""Smoke test for the exteraGram send-message hook support in ``ayu_host``.

Run on a development machine (CPython 3.8+), not on device::

    python android/app/src/main/python/selftest_send_hooks.py

It builds throw-away ``.plugin`` fixtures in a temporary directory, imports them
through the real host and exercises ``run_send_hooks``. No network, no Android
and no user data are involved. The script is part of the app's python source
folder because that is the only place the host tooling lives; it is never
imported by the app itself.
"""

import ast
import json
import os
import shutil
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import ayu_host  # noqa: E402 - after sys.path setup

SECRET = "секретный текст пользователя"

FIXTURES = {
    # Equivalent of the user's /sf plugin: metadata, BasePlugin subclass, the
    # hook registered in on_plugin_load, android_utils import, MODIFY result.
    "sonya.plugin": '''
__id__ = "sonya_sf"
__name__ = "Sonya Formatter"
__description__ = "Replaces /sf text with a randomly cased name"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"
__sdk_version__ = "1.4.4.3"

import random

from base_plugin import BasePlugin, HookStrategy, HookResult
from android_utils import run_on_ui_thread


def _random_case(text):
    return "".join(
        char.upper() if random.random() < 0.5 else char.lower()
        for char in text
    )


class SonyaPlugin(BasePlugin):
    def on_plugin_load(self):
        self.add_on_send_message_hook()
        run_on_ui_thread(lambda: None)

    def on_send_message_hook(self, account, params):
        parts = str(params.message or "").split()
        if not parts or parts[0] != "/sf":
            return HookResult()
        count = len(parts) - 1 or 1
        phrase = _random_case("Соня Фоменко")
        params.message = " ".join([phrase] * count)
        return HookResult(strategy=HookStrategy.MODIFY, params=params)
''',
    "append_a.plugin": '''
__id__ = "append_a"
__name__ = "Append A"
__description__ = "appends A"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"

from base_plugin import BasePlugin, HookStrategy, HookResult


class AppendA(BasePlugin):
    def on_plugin_load(self):
        self.add_on_send_message_hook(priority=50)

    def on_send_message_hook(self, account, params):
        params.message = str(params.message) + "A"
        return HookResult(strategy=HookStrategy.MODIFY, params=params)
''',
    "append_b.plugin": '''
__id__ = "append_b"
__name__ = "Append B"
__description__ = "appends B"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"

from base_plugin import BasePlugin, HookStrategy, HookResult


class AppendB(BasePlugin):
    def on_plugin_load(self):
        self.add_on_send_message_hook()

    def on_send_message_hook(self, account, params):
        params.message = str(params.message) + "B"
        return HookResult(strategy=HookStrategy.MODIFY, params=params)
''',
    "canceller.plugin": '''
__id__ = "canceller"
__name__ = "Canceller"
__description__ = "cancels /cancel"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"

from base_plugin import BasePlugin, HookStrategy, HookResult


class Canceller(BasePlugin):
    def on_plugin_load(self):
        self.add_on_send_message_hook(priority=10)

    def on_send_message_hook(self, account, params):
        if str(params.message) == "stop":
            return HookResult(strategy=HookStrategy.CANCEL)
        return HookResult()
''',
    "crasher.plugin": '''
__id__ = "crasher"
__name__ = "Crasher"
__description__ = "always raises"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"

from base_plugin import BasePlugin


class Crasher(BasePlugin):
    def on_plugin_load(self):
        self.add_on_send_message_hook(priority=20)

    def on_send_message_hook(self, account, params):
        raise ValueError(params.message)
''',
    # add_hook(name, priority) positionally, the shape real exteraGram's SDK
    # documents; priority 60 must beat append_a's 50.
    "positional.plugin": '''
__id__ = "positional"
__name__ = "Positional Priority"
__description__ = "uses add_hook(name, priority)"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"

from base_plugin import BasePlugin, HookStrategy, HookResult


class Positional(BasePlugin):
    def on_plugin_load(self):
        self.add_hook("on_send_message_hook", 60)

    def on_send_message_hook(self, account, params):
        params.message = str(params.message) + "P"
        return HookResult(strategy=HookStrategy.MODIFY, params=params)
''',
    # A plugin that fails before it can register anything: one bad file must not
    # stop the rest of the chain.
    "broken_import.plugin": '''
__id__ = "broken_import"
__name__ = "Broken import"
__version__ = "1.0.0"

from base_plugin import BasePlugin
from android_utils import this_name_does_not_matter

raise RuntimeError("import failed")
''',
    # Defines the method but never registers it: exteraGram semantics say it
    # must not run.
    "unregistered.plugin": '''__id__ = "unregistered"
__name__ = "Unregistered"
__description__ = "method without registration"
__author__ = "anon"
__version__ = "1.0.0"
__app_version__ = "12.5.1"

from base_plugin import BasePlugin, HookStrategy, HookResult


class Unregistered(BasePlugin):
    def on_plugin_load(self):
        pass

    def on_send_message_hook(self, account, params):
        params.message = "must not happen"
        return HookResult(strategy=HookStrategy.MODIFY, params=params)
''',
}

failures = []
checks = 0


def check(condition, label, detail=""):
    global checks
    checks += 1
    if condition:
        print("PASS  " + label)
    else:
        print("FAIL  " + label + (("  -> " + detail) if detail else ""))
        failures.append(label)


def call_hooks(account, message):
    return json.loads(ayu_host.run_send_hooks(account, message))


def call_hooks_map(account, message):
    return ayu_host.run_send_hooks_map(account, message)


def main():
    workspace = tempfile.mkdtemp(prefix="ayu_hooks_")
    kv_dir = os.path.join(workspace, "kv")
    os.makedirs(kv_dir)
    try:
        paths = {}
        for name, source in FIXTURES.items():
            path = os.path.join(workspace, name)
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(source)
            paths[name] = path

        # 0. Source must stay valid Python 3.8: Chaquopy ships 3.8 in this app.
        with open(os.path.join(HERE, "ayu_host.py"), "r", encoding="utf-8") as handle:
            source = handle.read()
        try:
            ast.parse(source, filename="ayu_host.py", feature_version=(3, 8))
            check(True, "ayu_host.py parses with the Python 3.8 grammar")
        except SyntaxError as error:
            check(False, "ayu_host.py parses with the Python 3.8 grammar", str(error))

        # 1. android_utils behaves synchronously and imports cleanly.
        # The host installs the shims at the start of every run/run_send_hooks;
        # do the same here before importing the module directly.
        ayu_host._install_shims()
        import android_utils

        calls = []
        result = android_utils.run_on_ui_thread(lambda: calls.append(1) or 42)
        check(result == 42 and calls == [1],
              "android_utils.run_on_ui_thread runs inline and returns its value")
        from android_utils import get_android_context  # noqa: F401 - import parity
        check(True, "unknown android_utils names still import")

        # 2. A real .plugin loads, registers the hook, runs load/unload.
        ayu_host.clear_send_hook_plugins()
        raw_run = ayu_host.run(
            "sonya_sf", paths["sonya.plugin"], "sonya.plugin", "{}", kv_dir, False
        )
        run_payload = json.loads(raw_run)
        check("error" not in run_payload, ".plugin imports without ImportError", raw_run)
        check("on_send_message_hook" in run_payload.get("hooks", []),
              "add_on_send_message_hook() registers on_send_message_hook", raw_run)
        check(run_payload.get("lifecycle") == {"load": True, "unload": True},
              "on_plugin_load/on_plugin_unload bracket the run", raw_run)
        check(json.loads(ayu_host.list_send_hook_plugins()) == ["sonya_sf"],
              "a plugin that registered the hook becomes addressable by run_send_hooks")

        # 3. The core requirement: /sf with two words -> two modified phrases.
        payload = call_hooks(0, "/sf привет мир")
        check(payload["strategy"] == "modify", "/sf returns MODIFY", json.dumps(payload))
        check(payload["message"].lower() == "соня фоменко соня фоменко",
              "/sf repeats the phrase once per following word", payload["message"])

        payload = call_hooks(0, "/sf")
        check(payload["strategy"] == "modify"
              and payload["message"].lower() == "соня фоменко",
              "/sf without words repeats the phrase once", json.dumps(payload))

        payload = call_hooks(0, "привет")
        check(payload["strategy"] == "default" and payload["message"] == "привет",
              "an unrelated message stays DEFAULT and untouched", json.dumps(payload))

        # 4. Priority: higher first, MODIFY visible to the next hook.
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("append_a", paths["append_a.plugin"],
                                           "append_a.plugin", kv_dir, False)
        ayu_host.register_send_hook_plugin("append_b", paths["append_b.plugin"],
                                           "append_b.plugin", kv_dir, False)
        payload = call_hooks(0, "x")
        check(payload["message"] == "xAB",
              "hooks run in descending priority and see earlier MODIFY",
              json.dumps(payload))

        ayu_host.register_send_hook_plugin("positional", paths["positional.plugin"],
                                           "positional.plugin", kv_dir, False)
        payload = call_hooks(0, "x")
        check(payload["message"] == "xPAB",
              "add_hook(name, priority) positionally sets the priority",
              json.dumps(payload))

        # 5. Registration is what enables a method (implementing alone is inert).
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("unregistered", paths["unregistered.plugin"],
                                           "unregistered.plugin", kv_dir, False)
        payload = call_hooks(0, "x")
        check(payload["strategy"] == "default" and payload["message"] == "x",
              "an unregistered on_send_message_hook is not called", json.dumps(payload))

        # 6. CANCEL stops the chain and means "do not send".
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("canceller", paths["canceller.plugin"],
                                           "canceller.plugin", kv_dir, False)
        ayu_host.register_send_hook_plugin("sonya_sf", paths["sonya.plugin"],
                                           "sonya.plugin", kv_dir, False)
        payload = call_hooks(0, "stop")
        check(payload["strategy"] == "cancel" and payload["message"] == "stop",
              "CANCEL stops the chain before lower-priority hooks", json.dumps(payload))

        # 7. A crashing hook is counted and skipped; its text never leaks.
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("crasher", paths["crasher.plugin"],
                                           "crasher.plugin", kv_dir, False)
        ayu_host.register_send_hook_plugin("sonya_sf", paths["sonya.plugin"],
                                           "sonya.plugin", kv_dir, False)
        raw = ayu_host.run_send_hooks(0, SECRET)
        payload = json.loads(raw)
        check(payload["strategy"] == "default" and payload["message"] == SECRET,
              "a crashing hook leaves the message untouched", raw)
        check(payload.get("errors") == ["crasher: ValueError"],
              "a crashing hook is reported by plugin id and type", raw)
        check(payload.get("crashes", {}).get("crasher") == "1",
              "a crashing hook increments the crash tally", raw)
        check(SECRET not in json.dumps(payload["errors"], ensure_ascii=False),
              "the message text never appears in the error list or logs", raw)

        mapped = call_hooks_map(0, SECRET)
        check(mapped["errors"] == ["crasher: ValueError"],
              "the map variant reports a crashed hook as a string", repr(mapped))
        check(all(isinstance(key, str) and isinstance(value, str)
                  for key, value in mapped["crashes"].items()),
              "map crash counts are id -> string", repr(mapped))

        # 8. A plugin that fails to import is counted and skipped, not fatal.
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("broken_import", paths["broken_import.plugin"],
                                           "broken_import.plugin", kv_dir, False)
        ayu_host.register_send_hook_plugin("sonya_sf", paths["sonya.plugin"],
                                           "sonya.plugin", kv_dir, False)
        payload = call_hooks(0, "/sf раз")
        check(payload["strategy"] == "modify"
              and payload["message"].lower() == "соня фоменко",
              "an import failure does not stop other plugins", json.dumps(payload))
        check("broken_import: RuntimeError" in payload["errors"],
              "an import failure is reported by plugin id and type",
              json.dumps(payload))

        # 9. No plugins registered -> no-op DEFAULT.
        ayu_host.clear_send_hook_plugins()
        payload = call_hooks(7, "привет")
        check(payload["strategy"] == "default" and payload["message"] == "привет",
              "run_send_hooks without plugins is a no-op", json.dumps(payload))

        # 10. Explicit registration works without a prior run.
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("sonya_sf", paths["sonya.plugin"],
                                           "sonya.plugin", kv_dir, False)
        payload = call_hooks(1, "/sf раз")
        check(payload["strategy"] == "modify"
              and payload["message"].lower() == "соня фоменко",
              "register_send_hook_plugin is enough to run a hook", json.dumps(payload))
        check(ayu_host.unregister_send_hook_plugin("sonya_sf") is True,
              "unregister_send_hook_plugin removes the entry")
        check(call_hooks(1, "/sf раз")["strategy"] == "default",
              "an unregistered plugin no longer runs")

        # 11. run_send_hooks_map: the same run as a ready dict for Chaquopy.
        ayu_host.clear_send_hook_plugins()
        ayu_host.register_send_hook_plugin("sonya_sf", paths["sonya.plugin"],
                                           "sonya.plugin", kv_dir, False)
        mapped = call_hooks_map(0, "/sf привет мир")
        check(isinstance(mapped, dict),
              "run_send_hooks_map returns a dict, not JSON text", repr(mapped))
        check(mapped.get("strategy") == "modify"
              and mapped.get("message", "").lower() == "соня фоменко соня фоменко",
              "the map variant carries both modified phrases", repr(mapped))
        check(isinstance(mapped.get("errors"), list)
              and isinstance(mapped.get("crashes"), dict),
              "the map variant exposes errors as a list and crashes as a dict",
              repr(mapped))

        mapped = call_hooks_map(0, "привет")
        check(mapped["strategy"] == "default" and mapped["message"] == "привет",
              "the map variant leaves plain text untouched", repr(mapped))

        ayu_host.register_send_hook_plugin("canceller", paths["canceller.plugin"],
                                           "canceller.plugin", kv_dir, False)
        mapped = call_hooks_map(0, "stop")
        check(mapped["strategy"] == "cancel" and mapped["message"] == "stop",
              "the map variant reports CANCEL", repr(mapped))
        ayu_host.unregister_send_hook_plugin("canceller")

        # Quotes and line breaks must survive both return shapes exactly.
        exact = 'Он сказал "привет"\nи ушёл\n\t— и точка'
        mapped = call_hooks_map(0, exact)
        check(mapped["strategy"] == "default" and mapped["message"] == exact,
              "the map variant preserves quotes and line breaks", repr(mapped))
        raw = ayu_host.run_send_hooks(0, exact)
        check(json.loads(raw)["message"] == exact,
              "the JSON variant round-trips quotes and line breaks", raw)
        check("\n" not in raw and "\t" not in raw,
              "control characters stay escaped, so the JSON is valid", raw)

        # ensure_ascii=False keeps Cyrillic literal while staying valid JSON.
        raw = ayu_host.run_send_hooks(0, "/sf привет мир")
        check("\\u" not in raw,
              "run_send_hooks writes Cyrillic as UTF-8, not \\uXXXX escapes", raw)
        check(json.loads(raw)["strategy"] == "modify",
              "the non-ASCII JSON output still parses", raw)
    finally:
        ayu_host.clear_send_hook_plugins()
        shutil.rmtree(workspace, ignore_errors=True)

    print("\n{} checks, {} failed".format(checks, len(failures)))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
