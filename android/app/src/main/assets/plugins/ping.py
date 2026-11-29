"""Ping — measures raw TCP latency to Telegram data centres.

Runs on the AyuRust Python host through the exteraGram compatibility layer: only
standard Python and the portable BasePlugin surface are used, no Telegram Java
classes.
"""

import socket
import time

from concurrent.futures import ThreadPoolExecutor

from base_plugin import BasePlugin
from ui.settings import Header, Text

__id__ = "ping"
__name__ = "Ping"
__description__ = "Measures TCP latency to Telegram data centres."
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


def probe(host, port=443, timeout=2.0):
    """Returns the TCP handshake time in milliseconds, or None on failure."""
    started = time.perf_counter()
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return int(round((time.perf_counter() - started) * 1000))
    except OSError:
        return None


class PingPlugin(BasePlugin):
    def on_plugin_load(self):
        self.logger.info("ping ready")

    def create_settings(self):
        return [
            Header(text="Ping"),
            Text(text="Press Test to measure latency to every data centre."),
        ]

    def on_event(self, event):
        # Probes run in parallel: five unreachable DCs would otherwise block the
        # run for ten seconds instead of one timeout window.
        with ThreadPoolExecutor(max_workers=len(DATA_CENTRES)) as pool:
            latencies = list(pool.map(lambda dc: probe(dc[1]), DATA_CENTRES))
        results = [
            {
                "dc": name,
                "host": host,
                "ok": latency is not None,
                "latencyMs": latency,
            }
            for (name, host), latency in zip(DATA_CENTRES, latencies)
        ]
        return {"checkedAt": int(time.time()), "results": results}
