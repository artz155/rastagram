"""Settings demo — shows the editable plugin settings bridge.

Install it from the download icon on the Plugins screen, press Test once, then
change the switch, the selector or the greeting. Every change is persisted by
the host and survives an app restart.
"""

from base_plugin import BasePlugin
from ui.settings import Header, Input, Selector, Switch, Text

__id__ = "settings_demo"
__name__ = "Settings demo"
__description__ = "Editable switch, selector and text settings for plugin authors."
__author__ = "AyuRust"
__version__ = "1.0.0"
__app_version__ = ">=0.1"
__category__ = "examples"


class SettingsDemoPlugin(BasePlugin):
    def on_plugin_load(self):
        self.logger.info("settings demo ready")

    def create_settings(self):
        return [
            Header(text="Demo settings"),
            Text(text="These rows are interactive in the plugin card."),
            Switch(
                key="enabled",
                text="Enabled",
                subtitle="A boolean setting",
                default=True,
            ),
            Selector(
                key="mode",
                text="Mode",
                subtitle="Choose one option",
                items=[("Compact", "compact"), ("Comfortable", "comfortable")],
                default="compact",
            ),
            Input(
                key="greeting",
                text="Greeting",
                subtitle="Free-form text",
                default="Hello",
            ),
        ]

    def on_event(self, event):
        return {
            "enabled": self.get_setting("enabled", True),
            "mode": self.get_setting("mode", "compact"),
            "greeting": self.get_setting("greeting", "Hello"),
        }
