package com.ayurust.app.python

import android.content.Context
import com.ayurust.data.repository.PythonPluginRuntime
import com.ayurust.data.repository.SendHookOutcome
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
class ChaquopyPythonRuntime(
    private val context: Context,
    private val accountSlot: Int = 0,
) : PythonPluginRuntime {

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
        // Slot 0 keeps the historical path; additional accounts get an
        // isolated settings/KV directory so equal plugin ids cannot read each
        // other's data.
        val root = File(context.filesDir, "python_kv")
        val kvDir = if (accountSlot == 0) root else File(root, "slot-$accountSlot")
        kvDir.mkdirs()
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

    /** Runs the registered send hooks and maps the Python dict to Kotlin. */
    override fun sendHooks(account: Long, message: String): SendHookOutcome? {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context))
        }
        val map = Python.getInstance()
            .getModule("ayu_host")
            .callAttr("run_send_hooks_map", account, message)
            .toJava(java.util.Map::class.java)
            ?: return null
        val strategy = map["strategy"]?.toString() ?: return null
        val text = map["message"]?.toString() ?: message
        val errors = (map["errors"] as? List<*>)
            ?.mapNotNull { it?.toString() }
            .orEmpty()
        return SendHookOutcome(cancelled = strategy == "cancel", text = text, errors = errors)
    }

    override fun unregisterHooks(pluginId: String) {
        if (!Python.isStarted()) return
        runCatching {
            Python.getInstance().getModule("ayu_host").callAttr(
                "unregister_send_hook_plugin",
                pluginId,
            )
        }
    }

    override fun clearHooks() {
        if (!Python.isStarted()) return
        runCatching {
            Python.getInstance().getModule("ayu_host").callAttr("clear_send_hook_plugins")
        }
    }
}
