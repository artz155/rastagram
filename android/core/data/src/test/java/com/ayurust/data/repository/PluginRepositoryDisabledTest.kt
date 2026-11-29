package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.PluginInfo
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Disabled plugins must not be reachable through programmatic run paths. */
class PluginRepositoryDisabledTest {

    private var bridgeRunCalls = 0
    private var pythonCalls = 0

    private fun plugin(enabled: Boolean, runtime: String) = PluginInfo(
        id = "plugin",
        name = "Plugin",
        version = "1.0",
        author = "tests",
        description = "",
        runtime = runtime,
        enabled = enabled,
        trust = "approved",
        permissions = emptyList(),
        granted = emptyList(),
        crashCount = 0,
        lastFailure = null,
    )

    private fun repository(enabled: Boolean, runtime: String): PluginRepository {
        val value = plugin(enabled, runtime)
        val bridge = Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> listOf(value)
                "pluginRun" -> {
                    bridgeRunCalls += 1
                    """{"ok":true}"""
                }
                "pluginPythonScript" -> com.ayurust.data.model.PluginScript("pkg", "main.py", false)
                else -> throw UnsupportedOperationException(method.name)
            }
        } as AyuBridge
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return PluginRepository(provider, Dispatchers.Unconfined)
    }

    private fun pythonRuntime() {
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ): String {
                pythonCalls += 1
                return """{"ok":true}"""
            }
        }
    }

    @After
    fun clearRuntime() {
        PythonRuntimeProvider.runtime = null
    }

    @Test
    fun disabledPythonPluginDoesNotReachRuntimeOrBridge() = runBlocking {
        val repository = repository(enabled = false, runtime = "python")
        repository.refresh()
        pythonRuntime()

        val result = repository.run("plugin", "{}")

        assertTrue(result.isFailure)
        assertEquals("plugin is disabled", result.exceptionOrNull()?.message)
        assertEquals(0, pythonCalls)
        assertEquals(0, bridgeRunCalls)
    }

    @Test
    fun disabledWasmPluginBlocksRunMenuActionAndSaveSettings() = runBlocking {
        val repository = repository(enabled = false, runtime = "wasm")
        repository.refresh()

        val direct = repository.run("plugin", "{}")
        val menu = repository.runMenuAction("plugin", "item")
        val settings = repository.saveSettings("plugin", mapOf("key" to "value"))

        listOf(direct, menu, settings).forEach { result ->
            assertTrue(result.isFailure)
            assertEquals("plugin is disabled", result.exceptionOrNull()?.message)
        }
        assertEquals(0, bridgeRunCalls)
    }

    @Test
    fun enabledWasmPluginStillRuns() = runBlocking {
        val repository = repository(enabled = true, runtime = "wasm")
        repository.refresh()

        val result = repository.run("plugin", "{}")

        assertTrue(result.isSuccess)
        assertEquals("""{"ok":true}""", result.getOrThrow())
        assertEquals(1, bridgeRunCalls)
    }
}
