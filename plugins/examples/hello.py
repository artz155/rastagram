__id__ = "hello_world"
__name__ = "Hello world"
__description__ = "Minimal AyuRust Python plugin: logs the event and echoes it back."
__author__ = "AyuRust"
__version__ = "1.0"
__app_version__ = ">=0.1"

import ayu


def on_event(event):
    """Called for every plugin event dispatched by the app."""
    ayu.log("hello_world received: {}".format(event))
    return {"echo": event, "answer": 42}
