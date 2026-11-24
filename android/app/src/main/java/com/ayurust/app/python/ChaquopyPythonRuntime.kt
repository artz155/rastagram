package com.ayurust.app.python

import android.content.Context
import com.ayurust.data.repository.PythonPluginRuntime
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

/**
 * CPython plugin host. Chaquopy embeds CPython in the app process; plugins get
 * only the `ayu` module (log + key/value storage) and an `on_event` entry, so
 * they never see Android objects or the MTProto session.
 *
 * The runtime starts lazily on the first Python plugin run: apps that never
 * install a Python plugin do not pay the interpreter start-up cost.
 */
class ChaquopyPythonRuntime(private val context: Context) : PythonPluginRuntime {

    override fun run(
        pluginId: String,
        path: String,
        entry: String,
        eventJson: String,
        storageAllowed: Boolean,
    ): String {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context))
        }
        val kvDir = File(context.filesDir, "python_kv").apply { mkdirs() }
        return Python.getInstance()
            .getModule("ayu_host")
            .callAttr(
                "run",
                pluginId,
                path,
                entry,
                eventJson,
                kvDir.absolutePath,
                storageAllowed,
            )
            .toString()
    }
}
