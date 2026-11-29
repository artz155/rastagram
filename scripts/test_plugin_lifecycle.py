"""Reproducible lifecycle, menu, settings and hook checks for the Python host."""

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parents[1]
HOST_PATH = REPO_ROOT / "android" / "app" / "src" / "main" / "python" / "ayu_host.py"

PLUGIN_SOURCE = '''
import os

from base_plugin import (
    BasePlugin,
    HookResult,
    HookStrategy,
    MenuItemData,
    MenuItemType,
)
from ui.settings import Input


def record(line):
    with open(__file__ + ".log", "a", encoding="utf-8") as handle:
        handle.write(line + "\\n")


class DemoPlugin(BasePlugin):
    def on_plugin_load(self):
        record("load")
        self.add_menu_item(MenuItemData(
            MenuItemType.MAIN_MENU, "Second", lambda: "second-clicked",
            item_id="second", priority=5,
        ))
        self.add_menu_item(MenuItemData(
            MenuItemType.MAIN_MENU, "First", lambda: "first-clicked",
            item_id="first", priority=1,
        ))
        self.add_hook("on_send_message_hook", priority=0)

    def on_plugin_unload(self):
        record("unload")
        raise RuntimeError("unload exploded")

    def on_event(self, event):
        record("handler")
        return {"observed": event.get("mode"), "greeting": self.get_setting("greeting", "hello")}

    def create_settings(self):
        return [Input(key="greeting", default="hello", text="Greeting")]

    def on_send_message_hook(self, account, params):
        return HookResult(strategy=HookStrategy.CANCEL)
'''

NO_HOOK_SOURCE = '''
from base_plugin import BasePlugin


class DemoPlugin(BasePlugin):
    def on_event(self, event):
        return {"observed": "no-hook"}
'''


def load_host():
    spec = importlib.util.spec_from_file_location("ayu_host_lifecycle", HOST_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class PluginLifecycleTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.host = load_host()

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.kv_dir = self.root / "kv"
        self.plugin = self.root / "demo_plugin.py"
        self.plugin.write_text(PLUGIN_SOURCE, encoding="utf-8")
        self.hookless = self.root / "hookless_plugin.py"
        self.hookless.write_text(NO_HOOK_SOURCE, encoding="utf-8")

    def tearDown(self):
        self.temp.cleanup()

    def run_plugin(self, path, event, storage_allowed=False, plugin_id="lifecycle_plugin"):
        raw = self.host.run(
            plugin_id,
            str(path),
            Path(path).name,
            json.dumps(event),
            str(self.kv_dir),
            storage_allowed,
        )
        return json.loads(raw)

    def test_lifecycle_runs_once_and_unload_exception_is_contained(self):
        payload = self.run_plugin(self.plugin, {"mode": "probe"})

        self.assertNotIn("error", payload, payload)
        self.assertEqual("probe", payload["result"]["observed"])
        self.assertEqual({"load": True, "unload": True}, payload["lifecycle"])
        lines = (self.root / "demo_plugin.py.log").read_text(encoding="utf-8").splitlines()
        self.assertEqual(["load", "handler", "unload"], lines)

    def test_menu_is_sorted_and_click_returns_result(self):
        payload = self.run_plugin(self.plugin, {"mode": "probe"})

        self.assertEqual(["First", "Second"], [item["text"] for item in payload["menu"]])
        self.assertEqual([1, 5], [item["priority"] for item in payload["menu"]])

        clicked = self.run_plugin(self.plugin, {"event": "menu_click", "args": ["second"]})
        self.assertEqual("second-clicked", clicked["result"])

        missing = self.run_plugin(self.plugin, {"event": "menu_click", "args": ["missing"]})
        self.assertIn("error", missing)
        self.assertIn("menu item not found: missing", missing["error"])

    def test_settings_apply_updates_rows_and_get_setting(self):
        applied = self.run_plugin(
            self.plugin,
            {"event": "settings_apply", "args": [{"greeting": "world"}]},
            storage_allowed=True,
        )

        self.assertEqual({"greeting": "world"}, applied["result"]["applied"])
        self.assertEqual("greeting", applied["settings"][0]["key"])
        self.assertEqual("world", applied["settings"][0]["value"])

        reread = self.run_plugin(self.plugin, {"mode": "probe"}, storage_allowed=True)
        self.assertEqual("world", reread["result"]["greeting"])

    def test_hook_is_reported_and_removed_after_hookless_rerun(self):
        first = self.run_plugin(self.plugin, {"mode": "probe"})
        self.assertEqual(["on_send_message_hook"], first["hooks"])

        cancelled = json.loads(self.host.run_send_hooks(1, "hello"))
        self.assertEqual("cancel", cancelled["strategy"])

        second = self.run_plugin(self.hookless, {"mode": "probe"})
        self.assertEqual([], second["hooks"])

        unchanged = json.loads(self.host.run_send_hooks(1, "hello"))
        self.assertEqual("default", unchanged["strategy"])
        self.assertEqual("hello", unchanged["message"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
