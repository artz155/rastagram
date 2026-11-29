"""Tests for Python plugins installed from .ayup/.elyx archives."""

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

HOST = Path(__file__).resolve().parents[1] / "android/app/src/main/python/ayu_host.py"

PLUGIN = '''
from base_plugin import BasePlugin

__id__ = "archive_fixture"
__name__ = "Archive fixture"


class ArchiveFixture(BasePlugin):
    def on_event(self, event):
        return {"archive": True}
'''


def load_host():
    spec = importlib.util.spec_from_file_location("ayu_host_archive_test", HOST)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class PluginArchiveTest(unittest.TestCase):
    def setUp(self):
        self.host = load_host()
        temp = self.enterContext(tempfile.TemporaryDirectory())
        self.directory = Path(temp)
        self.kv = self.directory / "kv"
        self.kv.mkdir()
        self.archive = self.directory / "fixture.elyx"
        with zipfile.ZipFile(self.archive, "w") as package:
            package.writestr("main.py", PLUGIN)
            package.writestr("assets/note.txt", "hello")

    def run_archive(self):
        return json.loads(
            self.host.run(
                "archive_fixture",
                str(self.archive),
                "main.py",
                "{}",
                str(self.kv),
                False,
            )
        )

    def test_archive_entry_is_extracted_and_executed(self):
        payload = self.run_archive()
        self.assertNotIn("error", payload)
        self.assertEqual({"archive": True}, payload["result"])
        self.assertTrue((self.kv / "_packages").is_dir())

        # A second run reuses the extracted copy instead of unpacking again.
        before = sorted(path.name for path in (self.kv / "_packages").iterdir())
        again = self.run_archive()
        after = sorted(path.name for path in (self.kv / "_packages").iterdir())
        self.assertNotIn("error", again)
        self.assertEqual(before, after)

    def test_unsafe_archive_entry_is_rejected(self):
        with zipfile.ZipFile(self.archive, "a") as package:
            package.writestr("../escape.py", "raise SystemExit(1)")

        payload = self.run_archive()

        self.assertIn("error", payload)
        self.assertIn("unsafe archive entry", payload["error"])
        self.assertFalse((self.directory / "escape.py").exists())

    def test_missing_entry_falls_back_to_main_py(self):
        payload = json.loads(
            self.host.run(
                "archive_fixture",
                str(self.archive),
                "missing.py",
                "{}",
                str(self.kv),
                False,
            )
        )
        self.assertNotIn("error", payload)
        self.assertEqual({"archive": True}, payload["result"])


if __name__ == "__main__":
    unittest.main()
