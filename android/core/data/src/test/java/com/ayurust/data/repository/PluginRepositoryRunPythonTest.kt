package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginScript
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Python-host failures must reach the Rust crash counter without changing the
 * Result the caller already relied on. The bridge is a managed fake.
 */
class PluginRepositoryRunPythonTest {

    private val plugin = PluginInfo(
        id = "py_plugin",
        name = "Python plugin",
        version = "1.0",
        author = "tests",
        description = "",
        runtime = "python",
        enabled = true,
        trust = "approved",
        permissions = emptyList(),
        granted = emptyList(),
        crashCount = 0,
        lastFailure = null,
    )

    private val failures = mutableListOf<String>()
    private var successes = 0
    private var reportThrows = false

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> listOf(plugin)
                "pluginPythonScript" -> PluginScript("pkg", "main.py", false)
                "pluginReportFailure" -> {
                    if (reportThrows) throw IllegalStateException("report down")
                    val error = args[1] as String
                    failures += error
                    plugin.copy(
                        enabled = false,
                        crashCount = failures.size,
                        lastFailure = error,
                    )
                }
                "pluginReportSuccess" -> {
                    if (reportThrows) throw IllegalStateException("report down")
                    successes += 1
                    plugin.copy(crashCount = 0, lastFailure = null)
                }
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        return Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
    }

    private fun repository(bridge: AyuBridge): PluginRepository {
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return PluginRepository(provider, Dispatchers.Unconfined)
    }

    private fun runtime(result: () -> String) {
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ): String = result()
        }
    }

    @After
    fun clearRuntime() {
        PythonRuntimeProvider.runtime = null
    }

    @Test
    fun runtimeExceptionReportsFailureAndKeepsOriginalError() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()
        runtime { throw IllegalArgumentException("python exploded") }

        val result = repository.run(plugin.id, "{}")

        assertTrue(result.isFailure)
        assertEquals("python exploded", result.exceptionOrNull()?.message)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        val updated = repository.plugins.value.first()
        assertFalse(updated.enabled)
        assertEquals("python exploded", updated.lastFailure)
        assertEquals(listOf("python exploded"), failures)
    }

    @Test
    fun jsonErrorFieldReportsFailureAndKeepsItsText() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()
        runtime { """{"error":"bad input"}""" }

        val result = repository.run(plugin.id, "{}")

        assertTrue(result.isFailure)
        assertEquals("bad input", result.exceptionOrNull()?.message)
        assertEquals(listOf("bad input"), failures)
    }

    @Test
    fun successReportsSuccessAndKeepsRawResult() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()
        runtime { """{"ok":true}""" }

        val result = repository.run(plugin.id, "{}")

        assertTrue(result.isSuccess)
        assertEquals("""{"ok":true}""", result.getOrThrow())
        assertEquals(1, successes)
        assertTrue(failures.isEmpty())
        assertEquals(0, repository.plugins.value.first().crashCount)
        assertNull(repository.plugins.value.first().lastFailure)
    }

    @Test
    fun brokenReportDoesNotHideTheOriginalFailure() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()
        reportThrows = true
        runtime { throw IllegalStateException("plugin reality") }

        val result = repository.run(plugin.id, "{}")

        assertTrue(result.isFailure)
        assertEquals("plugin reality", result.exceptionOrNull()?.message)
        assertNull(repository.plugins.value.firstOrNull()?.lastFailure)
    }
}
