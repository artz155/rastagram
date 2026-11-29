"""Server status — reports whether the Telegram DCs are reachable.

The plugin is a plain Python script; the AyuRust host provides the exteraGram
compatibility layer (BasePlugin, ui.settings) without any Telegram Java classes.
"""

import socket
import time

from concurrent.futures import ThreadPoolExecutor

from base_plugin import BasePlugin
from ui.settings import Header, Text

__id__ = "server_status"
__name__ = "Server status"
__description__ = "Checks which Telegram data centres are reachable right now."
__author__ = "AyuRust"
__version__ = "1.0.0"
__app_version__ = ">=0.1"
__category__ = "tools"

DATA_CENTRES = [
    ("DC1", "149.154.175.53"),
    ("DC2", "149.154.167.51"),
    ("DC3", "149.154.175.100"),
    ("DC4", "149.154.167.91"),
    ("DC5", "91.108.56.130"),
]


def reachable(host, port=443, timeout=2.0):
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


class ServerStatusPlugin(BasePlugin):
    def on_plugin_load(self):
        self.logger.info("server status ready")

    def create_settings(self):
        return [
            Header(text="Server status"),
            Text(text="Press Test to check reachability of every data centre."),
        ]

    def on_event(self, event):
        # Parallel probes keep a fully offline run inside one timeout window.
        with ThreadPoolExecutor(max_workers=len(DATA_CENTRES)) as pool:
            reachable_now = list(pool.map(lambda dc: reachable(dc[1]), DATA_CENTRES))
        servers = [
            {"dc": name, "host": host, "online": online}
            for (name, host), online in zip(DATA_CENTRES, reachable_now)
        ]
        online = sum(1 for server in servers if server["online"])
        return {
            "checkedAt": int(time.time()),
            "online": online,
            "total": len(servers),
            "servers": servers,
        }
