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

    /**
     * Runs every registered `on_send_message_hook` for an outgoing text.
     * Returns null when the host is unavailable or the plugin registry is empty;
     * plugin failures inside the chain never throw.
     */
    fun sendHooks(account: Long, message: String): SendHookOutcome? = null

    /**
     * Removes a plugin's registered hooks from the process registry. Called when
     * the plugin is disabled, uninstalled or fails its crash budget, so a
     * disabled plugin cannot keep modifying messages until restart.
     */
    fun unregisterHooks(pluginId: String) {}

    /** Drops every registered hook (safe mode, uninstall-all, tests). */
    fun clearHooks() {}
}

/** Result of the plugin send-hook chain for one outgoing message. */
data class SendHookOutcome(
    /** The plugin asked not to send the message at all. */
    val cancelled: Boolean,
    /** Final text after every MODIFY hook. */
    val text: String,
    /** `pluginId: ExceptionType` for hooks that failed; already counted. */
    val errors: List<String> = emptyList(),
)

/** Process-wide hook installed by the app module at startup. */
object PythonRuntimeProvider {
    @Volatile
    var runtime: PythonPluginRuntime? = null
}
