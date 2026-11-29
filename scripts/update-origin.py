"""Local origin for exactly one update manifest and one APK."""

import argparse
from contextlib import ExitStack, contextmanager
from functools import partial
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from ipaddress import IPv4Address, IPv4Network
import os
from pathlib import Path
import re
import socket
from socketserver import TCPServer
import stat


HOST = "127.0.0.1"
MANIFEST = "update.json"
APK_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]*(?:\.[A-Za-z0-9][A-Za-z0-9_-]*)*\.apk")
WINDOWS_DEVICE = re.compile(r"CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]", re.IGNORECASE)
PRIVATE_NETWORKS = tuple(IPv4Network(cidr) for cidr in (
    "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
))


def validate_bind(value):
    error = "--bind must be a literal loopback or RFC 1918 IPv4 address"
    try:
        address = IPv4Address(value)
    except ValueError as exc:
        raise ValueError(error) from exc
    if not (address.is_loopback or any(address in network for network in PRIVATE_NETWORKS)):
        raise ValueError(error)
    return str(address)


def validate_apk_name(name):
    if (len(name) > 128 or not APK_NAME.fullmatch(name)
            or WINDOWS_DEVICE.fullmatch(name.split(".", 1)[0])):
        raise ValueError("APK name must be a plain, safe ASCII filename ending in .apk")


if os.name == "nt":
    import ctypes
    from ctypes import wintypes
    import msvcrt

    class FileAttributeTagInfo(ctypes.Structure):
        _fields_ = [("attributes", wintypes.DWORD), ("reparse_tag", wintypes.DWORD)]

    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    create_file = kernel32.CreateFileW
    create_file.argtypes = (
        wintypes.LPCWSTR, wintypes.DWORD, wintypes.DWORD, wintypes.LPVOID,
        wintypes.DWORD, wintypes.DWORD, wintypes.HANDLE,
    )
    create_file.restype = wintypes.HANDLE
    get_file_info = kernel32.GetFileInformationByHandleEx
    get_file_info.argtypes = (
        wintypes.HANDLE, ctypes.c_int, wintypes.LPVOID, wintypes.DWORD,
    )
    get_file_info.restype = wintypes.BOOL
    close_handle = kernel32.CloseHandle
    close_handle.argtypes = (wintypes.HANDLE,)
    close_handle.restype = wintypes.BOOL

    @contextmanager
    def windows_handle(path, *, directory):
        access = 0x80 if directory else 0x80000000  # FILE_READ_ATTRIBUTES or GENERIC_READ
        flags = 0x00200000  # FILE_FLAG_OPEN_REPARSE_POINT
        if directory:
            flags |= 0x02000000  # FILE_FLAG_BACKUP_SEMANTICS
        # Share reads only: pin checked components against writes, renames and
        # deletions until the response completes. Never follow a reparse point.
        share_read, open_existing = 1, 3
        handle = create_file(
            "\\\\?\\" + str(path), access, share_read, None, open_existing, flags, None,
        )
        if handle == wintypes.HANDLE(-1).value:
            raise ctypes.WinError(ctypes.get_last_error())
        try:
            info = FileAttributeTagInfo()
            attribute_tag_info = 9
            if not get_file_info(handle, attribute_tag_info, ctypes.byref(info), ctypes.sizeof(info)):
                raise ctypes.WinError(ctypes.get_last_error())
            if info.attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT:
                raise OSError("reparse points are not allowed")
            if bool(info.attributes & stat.FILE_ATTRIBUTE_DIRECTORY) != directory:
                raise OSError("unexpected filesystem object type")
            if directory:
                yield
            else:
                fd = msvcrt.open_osfhandle(handle, os.O_RDONLY | os.O_BINARY)
                handle = None  # The CRT descriptor now owns the handle.
                try:
                    yield fd
                finally:
                    os.close(fd)
        finally:
            if handle is not None:
                close_handle(handle)


@contextmanager
def release_file(directory, name):
    # `name` is a validated startup setting or the constant MANIFEST, never
    # derived from any portion of an HTTP request.
    with ExitStack() as stack:
        if os.name == "nt":
            for component in (*reversed(directory.parents), directory):
                stack.enter_context(windows_handle(component, directory=True))
            fd = stack.enter_context(windows_handle(directory / name, directory=False))
        else:
            dir_flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
            dir_fd = os.open(directory.anchor, dir_flags)
            stack.callback(os.close, dir_fd)
            for component in directory.parts[1:]:
                dir_fd = os.open(component, dir_flags, dir_fd=dir_fd)
                stack.callback(os.close, dir_fd)
            fd = os.open(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=dir_fd)
            stack.callback(os.close, fd)
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
            raise OSError("only regular files with a single link are allowed")
        with os.fdopen(fd, "rb", closefd=False) as stream:
            yield stream, info.st_size


class UpdateHandler(BaseHTTPRequestHandler):
    timeout = 15

    def __init__(self, *args, directory, routes, **kwargs):
        self.directory = directory
        self.routes = routes
        super().__init__(*args, **kwargs)

    def do_GET(self):
        self.serve_release(send_body=True)

    def do_HEAD(self):
        self.serve_release(send_body=False)

    def send_error(self, code, message=None, explain=None):
        if code != 501:
            return super().send_error(code, message, explain)
        self.send_response(405)
        self.send_header("Allow", "GET, HEAD")
        self.send_header("Content-Length", "0")
        self.send_header("Connection", "close")
        self.close_connection = True
        self.end_headers()

    def serve_release(self, *, send_body):
        # BaseHTTPRequestHandler normalizes leading // in self.path. Match
        # the original target, without URL decoding or query stripping.
        target = self.requestline.split()[1]
        route = self.routes.get(target)
        with ExitStack() as stack:
            try:
                if route is None:
                    raise FileNotFoundError
                name, content_type = route
                stream, size = stack.enter_context(release_file(self.directory, name))
            except OSError:
                self.send_response(404)
                self.send_header("Content-Length", "0")
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                return
            self.send_response(200)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(size))
            self.send_header("X-Content-Type-Options", "nosniff")
            if name == MANIFEST:
                self.send_header("Cache-Control", "no-store")
            self.end_headers()
            if send_body:
                remaining = size
                while remaining:
                    chunk = stream.read(min(65536, remaining))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    remaining -= len(chunk)


class UpdateServer(ThreadingHTTPServer):
    allow_reuse_address = False
    allow_reuse_port = False

    def server_bind(self):
        if os.name == "nt":
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        # Skip HTTPServer's reverse-DNS lookup; keep the literal bound address.
        TCPServer.server_bind(self)
        self.server_name, self.server_port = self.server_address


def make_server(directory, apk_name, port=18099, *, bind=HOST):
    bind = validate_bind(bind)
    validate_apk_name(apk_name)
    directory = Path(os.path.abspath(directory))
    if os.name == "nt" and (
        not re.fullmatch(r"[A-Za-z]:", directory.drive)
        or any(part.endswith((".", " ")) or ":" in part for part in directory.parts[1:])
    ):
        raise ValueError("use an ordinary local drive path without ambiguous components")
    if directory == directory.parent:
        raise ValueError("use a dedicated directory, not a filesystem root")

    routes = {
        "/update.json": (MANIFEST, "application/json"),
        f"/{apk_name}": (apk_name, "application/vnd.android.package-archive"),
    }
    for name, _ in routes.values():
        try:
            with release_file(directory, name):
                pass
        except OSError as exc:
            raise ValueError(f"cannot safely open {name}: {exc}") from exc
    handler = partial(UpdateHandler, directory=directory, routes=routes)
    return UpdateServer((bind, port), handler)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", required=True, help="dedicated directory for update files")
    parser.add_argument("--apk", required=True, help="exact allowed APK filename")
    parser.add_argument("--port", type=int, default=18099, help="local TCP port (default: 18099)")
    parser.add_argument("--bind", default=HOST, help=f"loopback or private IPv4 (default: {HOST})")
    args = parser.parse_args()
    if not 1 <= args.port <= 65535:
        parser.error("--port must be in 1..65535")
    try:
        server = make_server(args.directory, args.apk, args.port, bind=args.bind)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    with server:
        print(f"Update origin: http://{server.server_name}:{server.server_port}/update.json",
              flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
