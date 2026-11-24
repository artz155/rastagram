package com.ayurust.data.repository

/**
 * Executes CPython plugins. The implementation lives in the app module because
 * Chaquopy can only be applied to an application module; the repository only
 * depends on this interface so it stays unit-testable on the JVM.
 */
interface PythonPluginRuntime {
    /**
     * Runs one event for [pluginId] and returns the plugin's JSON result.
     * Implementations must never throw for plugin errors: the JSON contains an
     * `error` field so the caller can count a crash and show a message.
     */
    fun run(
        pluginId: String,
        path: String,
        entry: String,
        eventJson: String,
        storageAllowed: Boolean,
    ): String
}

/** Process-wide hook installed by the app module at startup. */
object PythonRuntimeProvider {
    @Volatile
    var runtime: PythonPluginRuntime? = null
}
