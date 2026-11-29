"""stdlib integration tests against an ephemeral loopback HTTP server."""

from contextlib import contextmanager
from http.client import HTTPConnection
from importlib.util import module_from_spec, spec_from_file_location
import os
from pathlib import Path
import socket
import subprocess
import tempfile
from threading import Thread
import unittest
from unittest.mock import patch


spec = spec_from_file_location("update_origin", Path(__file__).with_name("update-origin.py"))
origin = module_from_spec(spec)
spec.loader.exec_module(origin)

APK_NAME = "AyuRust-0.1.1.apk"
APK = b"synthetic APK\x00\xff" * 5000
MANIFEST = b'{"versionCode":2,"versionName":"0.1.1","url":"https://example.test/AyuRust-0.1.1.apk"}'


class UpdateOriginTest(unittest.TestCase):
    def setUp(self):
        temp = self.enterContext(tempfile.TemporaryDirectory())
        self.base = Path(temp).resolve()
        self.directory = self.base / "Allowlist"
        self.directory.mkdir()
        self.write_release(self.directory)
        (self.directory / "other.apk").write_bytes(b"not allowlisted")
        (self.base / "outside.apk").write_bytes(b"outside the origin")

    @staticmethod
    def write_release(directory):
        (directory / "update.json").write_bytes(MANIFEST)
        (directory / APK_NAME).write_bytes(APK)

    @contextmanager
    def running(self):
        with patch.object(origin.UpdateHandler, "log_message"), origin.make_server(
            self.directory, APK_NAME, 0,
        ) as server:
            thread = Thread(target=server.serve_forever, kwargs={"poll_interval": 0.02})
            thread.start()
            try:
                self.assertEqual(server.socket.getsockname()[0], "127.0.0.1")
                self.assertGreater(server.server_port, 0)
                yield server.server_port
            finally:
                server.shutdown()
                thread.join()

    def request(self, port, method, target):
        conn = HTTPConnection("127.0.0.1", port, timeout=3)
        try:
            conn.request(method, target)
            with conn.getresponse() as response:
                return response.status, response.headers, response.read()
        finally:
            conn.close()

    def test_get_and_head(self):
        cases = (
            ("/update.json", "application/json", MANIFEST),
            (f"/{APK_NAME}", "application/vnd.android.package-archive", APK),
        )
        with self.running() as port:
            for path, mime, payload in cases:
                for method in ("GET", "HEAD"):
                    with self.subTest(method=method, path=path):
                        status, headers, body = self.request(port, method, path)
                        self.assertEqual(status, 200)
                        self.assertEqual(headers["Content-Type"], mime)
                        self.assertEqual(headers["Content-Length"], str(len(payload)))
                        self.assertEqual(headers["Cache-Control"],
                                         "no-store" if path == "/update.json" else None)
                        self.assertEqual(body, payload if method == "GET" else b"")
                # http.client hides a HEAD body even if the server sends one.
                with socket.create_connection(("127.0.0.1", port), timeout=3) as conn:
                    conn.sendall(f"HEAD {path} HTTP/1.0\r\n\r\n".encode("ascii"))
                    with conn.makefile("rb") as reader:
                        self.assertEqual(reader.read().split(b"\r\n\r\n", 1)[1], b"")

    def test_exact_paths_only(self):
        with self.running() as port:
            for path in (
                "/", "/other.apk", "/../outside.apk", "/%2e%2e/outside.apk",
                "/%2e%2e%2foutside.apk", r"/..\outside.apk", r"/.\update.json",
                "/./update.json", "//update.json", "/%75pdate.json", "/UPDATE.JSON",
                "/update.json/", "/update.json?v=2", "/update.json#x",
                "/update.json:secret", "http://127.0.0.1/update.json",
            ):
                with self.subTest(path=path):
                    status, _, body = self.request(port, "GET", path)
                    self.assertEqual((status, body), (404, b""))

    def test_methods(self):
        with self.running() as port:
            for method in ("POST", "PUT", "DELETE", "PATCH", "OPTIONS", "TRACE", "CONNECT"):
                with self.subTest(method=method):
                    status, headers, body = self.request(port, method, "/update.json")
                    self.assertEqual(status, 405)
                    self.assertEqual(headers["Allow"], "GET, HEAD")
                    self.assertEqual(body, b"")
            self.assertEqual((self.directory / "update.json").read_bytes(), MANIFEST)

    def test_unsafe_apk_names(self):
        for name in ("../release.apk", "sub/release.apk", r"sub\release.apk",
                     "C:release.apk", "a.apk:ads", "a%2fb.apk", "a.apk ", "a..b.apk",
                     "CON.apk", "com1.test.apk", "а.apk", "release.zip"):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "safe ASCII"):
                origin.make_server(self.directory, name, 0)

    def test_bind_accepts_only_explicit_local_ipv4(self):
        for address in ("127.0.0.1", "127.0.0.2", "10.3.4.5", "172.16.0.1",
                        "172.31.255.254", "192.168.1.52"):
            with self.subTest(address=address), patch.object(origin, "UpdateServer") as server:
                origin.make_server(self.directory, APK_NAME, 0, bind=address)
                self.assertEqual(server.call_args.args[0], (address, 0))
        for address in ("", "localhost", "192.168.1.52:18099", "192.168.1.52/24",
                        "192.168.001.52", "0.0.0.0", "8.8.8.8", "100.64.0.1",
                        "100.127.255.254", "169.254.1.1", "172.15.0.1", "172.32.0.1",
                        "192.0.2.1", "224.0.0.1", "255.255.255.255", "::", "::1",
                        "::ffff:192.168.1.52", "fd7a:115c:a1e0::1"):
            with self.subTest(address=address), patch.object(origin, "UpdateServer") as server:
                with self.assertRaisesRegex(ValueError, "RFC 1918 IPv4"):
                    origin.make_server(self.directory, APK_NAME, 0, bind=address)
                server.assert_not_called()

    def test_missing_and_non_regular_files(self):
        with self.running() as port:
            target = self.directory / APK_NAME
            target.unlink()
            self.assertEqual(self.request(port, "GET", f"/{APK_NAME}")[0], 404)
            target.mkdir()
            self.assertEqual(self.request(port, "HEAD", f"/{APK_NAME}")[0], 404)
        with self.assertRaisesRegex(ValueError, "cannot safely open"):
            origin.make_server(self.directory, APK_NAME, 0)

    def test_rejects_hard_link_after_startup(self):
        with self.running() as port:
            target = self.directory / APK_NAME
            target.unlink()
            try:
                os.link(self.base / "outside.apk", target)
            except OSError as exc:
                self.skipTest(f"filesystem does not permit hard links: {exc}")
            self.assertEqual(self.request(port, "GET", f"/{APK_NAME}")[0], 404)

    def test_rejects_file_symlink_after_startup(self):
        with self.running() as port:
            target = self.directory / APK_NAME
            target.unlink()
            try:
                target.symlink_to(self.base / "outside.apk")
            except OSError as exc:
                if os.name != "nt" or getattr(exc, "winerror", None) != 1314:
                    raise
                self.skipTest("Windows does not grant permission to create file symlinks")
            self.assertEqual(self.request(port, "GET", f"/{APK_NAME}")[0], 404)

    def test_rejects_directory_links_at_startup_and_afterwards(self):
        outside = self.base / "outside"
        outside.mkdir()
        self.write_release(outside)
        with self.running() as port:
            self.directory.rename(self.base / "original")
            if os.name == "nt":
                subprocess.run(
                    ["cmd.exe", "/d", "/c", "mklink", "/J", str(self.directory), str(outside)],
                    check=True, capture_output=True, timeout=5,
                )
            else:
                self.directory.symlink_to(outside, target_is_directory=True)
            self.assertEqual(self.request(port, "GET", "/update.json")[0], 404)
            self.assertEqual(self.request(port, "HEAD", f"/{APK_NAME}")[0], 404)
        with self.assertRaisesRegex(ValueError, "cannot safely open"):
            origin.make_server(self.directory, APK_NAME, 0)
        nested = outside / "nested"
        nested.mkdir()
        self.write_release(nested)
        with self.assertRaisesRegex(ValueError, "cannot safely open"):
            origin.make_server(self.directory / "nested", APK_NAME, 0)


if __name__ == "__main__":
    unittest.main()
