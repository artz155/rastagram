"""Tests for the Python plugin host's editable settings bridge.

Runs the real ``ayu_host.run`` entry with a temporary fixture plugin, without
Chaquopy: the host module only needs the standard library.
"""

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

HOST = Path(__file__).resolve().parents[1] / "android/app/src/main/python/ayu_host.py"

FIXTURE = '''
import os

from base_plugin import BasePlugin, HookResult, HookStrategy
from ui.settings import Header, Input, Selector, Switch, Text

__id__ = "settings_fixture"
__name__ = "Settings fixture"
__version__ = "1.0.0"


class SettingsFixture(BasePlugin):
    def on_plugin_load(self):
        self.logger.info("fixture loaded")
        self.add_on_send_message_hook()

    def on_send_message_hook(self, account, params):
        params.message = "{} {}".format(
            self.get_setting("greeting", "Ayu"), params.message,
        )
        return HookResult(strategy=HookStrategy.MODIFY, params=params)

    def create_settings(self):
        return [
            Header(text="Fixture"),
            Switch(key="enabled", text="Enabled", default=True),
            Selector(
                key="mode",
                text="Mode",
                items=[("Fast", "fast"), ("Safe", "safe")],
                default="fast",
            ),
            Input(key="max_retries", text="Retries", default=3),
            Input(key="label", text="Label", default="Ayu"),
            Text(text="Read-only note"),
        ]

    def on_settings_reload(self):
        # Settings are applied before the reload callback; wrong types here
        # would make the apply run return a host error.
        enabled = self.get_setting("enabled", None)
        retries = self.get_setting("max_retries", None)
        assert enabled is None or isinstance(enabled, bool)
        assert retries is None or isinstance(retries, int)

    def on_event(self, event):
        return {
            "enabled": self.get_setting("enabled", True),
            "mode": self.get_setting("mode", "fast"),
            "max_retries": self.get_setting("max_retries", 3),
            "label": self.get_setting("label", "Ayu"),
        }
'''


def load_host():
    spec = importlib.util.spec_from_file_location("ayu_host_test", HOST)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class PluginSettingsTest(unittest.TestCase):
    def setUp(self):
        self.host = load_host()
        temp = self.enterContext(tempfile.TemporaryDirectory())
        self.directory = Path(temp)
        self.plugin = self.directory / "fixture.py"
        self.plugin.write_text(FIXTURE, encoding="utf-8")
        self.kv = self.directory / "kv"
        self.kv.mkdir()

    def run_plugin(self, event=None, storage=False):
        return json.loads(
            self.host.run(
                "settings_fixture",
                str(self.plugin),
                "",
                json.dumps(event or {}),
                str(self.kv),
                storage,
            )
        )

    def settings_by_key(self, payload):
        return {
            row["key"]: row
            for row in payload["settings"]
            if isinstance(row, dict) and "key" in row
        }

    def test_rows_expose_keys_values_and_selector_options(self):
        payload = self.run_plugin()
        rows = self.settings_by_key(payload)

        self.assertEqual({"enabled", "mode", "max_retries", "label"}, set(rows))
        self.assertEqual(True, rows["enabled"]["value"])
        self.assertEqual("fast", rows["mode"]["value"])
        self.assertEqual(
            [
                {"text": "Fast", "value": "fast"},
                {"text": "Safe", "value": "safe"},
            ],
            rows["mode"]["options"],
        )
        self.assertEqual(3, rows["max_retries"]["value"])
        self.assertEqual("Ayu", rows["label"]["value"])

    def test_apply_coerces_strings_to_the_plugin_type_and_refreshes_values(self):
        payload = self.run_plugin(
            {
                "event": "settings_apply",
                "args": [{"enabled": "false", "max_retries": "7", "label": 42}],
            }
        )

        self.assertNotIn("error", payload)
        self.assertEqual(
            {"enabled": False, "max_retries": 7, "label": "42"},
            payload["result"]["applied"],
        )
        rows = self.settings_by_key(payload)
        self.assertEqual(False, rows["enabled"]["value"])
        self.assertEqual(7, rows["max_retries"]["value"])
        self.assertEqual("42", rows["label"]["value"])

    def test_send_hook_reads_persisted_settings_without_storage_grant(self):
        self.run_plugin(
            {"event": "settings_apply", "args": [{"greeting": "Hi"}]},
            storage=False,
        )
        self.host.register_send_hook_plugin(
            "settings_fixture",
            str(self.plugin),
            "",
            str(self.kv),
            False,
        )

        payload = self.host.run_send_hooks_map(0, "world")

        self.assertEqual("modify", payload["strategy"])
        self.assertEqual("Hi world", payload["message"])
        self.assertEqual([], payload["errors"])

    def test_settings_persist_without_the_storage_grant(self):
        self.run_plugin(
            {
                "event": "settings_apply",
                "args": [{"enabled": False, "mode": "safe", "max_retries": 9}],
            },
            storage=False,
        )

        payload = self.run_plugin({"event": "snapshot"}, storage=False)
        self.assertEqual(
            {
                "enabled": False,
                "mode": "safe",
                "max_retries": 9,
                "label": "Ayu",
            },
            payload["result"],
        )
        self.assertTrue((self.kv / "settings_fixture.json").is_file())

    def test_unknown_keys_are_stored_but_not_invented_in_the_schema(self):
        payload = self.run_plugin(
            {"event": "settings_apply", "args": [{"extra": "value"}]}
        )
        self.assertEqual({"extra": "value"}, payload["result"]["applied"])
        self.assertNotIn("extra", self.settings_by_key(payload))

    def test_malformed_apply_payload_returns_an_error(self):
        payload = self.run_plugin({"event": "settings_apply", "args": ["nope"]})
        self.assertIn("error", payload)
        self.assertIn("settings_apply requires an object", payload["error"])

    def test_apply_requires_an_object_in_args(self):
        payload = self.run_plugin({"event": "settings_apply"})
        self.assertIn("error", payload)


if __name__ == "__main__":
    unittest.main()
