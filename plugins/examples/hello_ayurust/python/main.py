"""Hello AyuRust — example plugin for the AyuRust plugin host.

This file documents the *target* Level 2 surface. The Python runtime is not
implemented yet (see docs/ROADMAP.md); installing this package today only
validates its manifest and permissions.

The API is intentionally small and permission-checked. Plugin code never gets
the MTProto session, auth keys or the main database.
"""

from ayurust import BasePlugin, HookResult, MessageEvent, Permission  # type: ignore[import-not-found]

__id__ = "hello_ayurust"
__name__ = "Hello AyuRust"
__version__ = "1.0.0"
__author__ = "AyuRust contributors"
__description__ = "Logs incoming messages and adds a context-menu action."


class HelloAyuRust(BasePlugin):
    def on_plugin_load(self) -> None:
        # Explicit subscription; doing nothing here means no event work is paid.
        self.events.on_message_read(self.on_message)
        self.logger.info("Hello AyuRust loaded")

    def on_message(self, event: MessageEvent) -> HookResult:
        # `messages.read` is granted by the user; this is a read-only example.
        self.logger.debug("message %s in chat %s", event.message_id, event.chat_id)
        return HookResult.unchanged()

    def create_settings(self) -> list[object]:
        # Rendered by the host settings UI; values live in plugin-private storage.
        return [
            {"type": "switch", "key": "verbose", "title": "Verbose logging", "default": False},
        ]
