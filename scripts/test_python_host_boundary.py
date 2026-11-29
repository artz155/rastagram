"""Reproducible boundary checks for the CPython plugin host (stdlib only)."""

import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parents[1]
HOST_PATH = REPO_ROOT / "android" / "app" / "src" / "main" / "python" / "ayu_host.py"

PLUGIN_SOURCE = '''
def on_event(event):
    import ayu

    public = sorted(name for name in dir(ayu) if not name.startswith("_"))
    result = {
        "public": public,
        "forbidden": {
            name: hasattr(ayu, name)
            for name in ("session", "db", "path", "telegram")
        },
    }
    mode = event.get("mode")
    if mode == "read":
        try:
            result["read"] = ayu.kv_get("answer", "missing")
        except PermissionError:
            result["read_error"] = "PermissionError"
    if mode == "write":
        try:
            result["write"] = ayu.kv_set("answer", 42)
        except PermissionError:
            result["write_error"] = "PermissionError"
        try:
            result["read"] = ayu.kv_get("answer", "missing")
        except PermissionError:
            result["read_error"] = "PermissionError"
    return result
'''


def load_host():
    spec = importlib.util.spec_from_file_location("ayu_host_boundary", HOST_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class PythonHostBoundaryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.host = load_host()

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.kv_dir = self.root / "kv"
        self.plugin = self.root / "boundary_plugin.py"
        self.plugin.write_text(PLUGIN_SOURCE, encoding="utf-8")

    def tearDown(self):
        self.temp.cleanup()

    def run_plugin(self, mode, storage_allowed, plugin_id="boundary_plugin"):
        raw = self.host.run(
            plugin_id,
            str(self.plugin),
            "boundary_plugin.py",
            json.dumps({"mode": mode}),
            str(self.kv_dir),
            storage_allowed,
        )
        payload = json.loads(raw)
        self.assertNotIn("error", payload, payload)
        return payload["result"]

    def test_module_exposes_only_documented_helpers(self):
        result = self.run_plugin("probe", storage_allowed=False)

        self.assertEqual(["kv_get", "kv_set", "log"], result["public"])
        self.assertEqual(
            {"session": False, "db": False, "path": False, "telegram": False},
            result["forbidden"],
        )

    def test_denied_storage_raises_and_creates_no_file(self):
        result = self.run_plugin("write", storage_allowed=False)

        self.assertEqual("PermissionError", result.get("write_error"))
        self.assertEqual("PermissionError", result.get("read_error"))
        self.assertFalse(self.kv_dir.exists())

    def test_allowed_storage_writes_only_inside_kv_dir(self):
        result = self.run_plugin("write", storage_allowed=True)

        self.assertTrue(result.get("write"))
        self.assertEqual(42, result.get("read"))
        expected = self.kv_dir / "boundary_plugin.json"
        self.assertTrue(expected.is_file())
        self.assertEqual([expected], list(self.kv_dir.iterdir()))
        self.assertEqual({"answer": 42}, json.loads(expected.read_text(encoding="utf-8")))
        outside = [path for path in self.root.rglob("*.json") if path != expected]
        self.assertEqual([], outside)

    def test_disable_after_write_denies_read_but_keeps_data(self):
        self.run_plugin("write", storage_allowed=True)
        stored = self.kv_dir / "boundary_plugin.json"
        before = stored.read_text(encoding="utf-8")

        result = self.run_plugin("read", storage_allowed=False)

        self.assertEqual("PermissionError", result.get("read_error"))
        self.assertTrue(stored.is_file())
        self.assertEqual(before, stored.read_text(encoding="utf-8"))
        self.assertEqual({"answer": 42}, json.loads(before))


if __name__ == "__main__":
    unittest.main(verbosity=2)
