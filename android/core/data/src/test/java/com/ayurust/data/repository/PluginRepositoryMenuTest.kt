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
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRepositoryMenuTest {

    private var capturedEvent: String? = null
    private var bridgeError: Throwable? = null
    private var runtime = "wasm"

    private val payload = """
        {"result":"clicked","menu":[{"id":"item-1","text":"Run","menuType":"chat","priority":1}],
         "settings":[{"kind":"Switch","title":"Toggle"}]}
    """.trimIndent()

    private fun plugin(): PluginInfo = PluginInfo(
        id = "demo",
        name = "Demo",
        version = "1.0",
        author = "tests",
        description = "",
        runtime = runtime,
        enabled = true,
        trust = "approved",
        permissions = emptyList(),
        granted = emptyList(),
        crashCount = 0,
        lastFailure = null,
    )

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> listOf(plugin())
                "pluginRun" -> {
                    capturedEvent = args[1] as String
                    bridgeError?.let { throw it }
                    payload
                }
                "pluginPythonScript" -> PluginScript("pkg", "main.py", false)
                "pluginReportSuccess" -> plugin()
                "pluginReportFailure" -> plugin()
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

    @After
    fun clearRuntime() {
        PythonRuntimeProvider.runtime = null
    }

    @Test
    fun wasmMenuClickSendsExactEventAndParsesOutput() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()

        val output = repository.runMenuAction("demo", "item-1").getOrThrow()

        assertEquals("""{"event":"menu_click","args":["item-1"]}""", capturedEvent)
        assertEquals("clicked", output.result)
        assertEquals("Run", output.menu.single().text)
        assertEquals("Switch", output.settings.single().kind)
    }

    @Test
    fun pythonMenuClickUsesTheSameEvent() = runBlocking {
        runtime = "python"
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ): String {
                capturedEvent = eventJson
                return payload
            }
        }
        val repository = repository(bridge())
        repository.refresh()

        val output = repository.runMenuAction("demo", "item-1").getOrThrow()

        assertEquals("""{"event":"menu_click","args":["item-1"]}""", capturedEvent)
        assertEquals("clicked", output.result)
    }

    @Test
    fun bridgeErrorIsPropagated() = runBlocking {
        bridgeError = IllegalStateException("plugin down")
        val repository = repository(bridge())
        repository.refresh()

        val result = repository.runMenuAction("demo", "item-1")

        assertTrue(result.isFailure)
        assertEquals("plugin down", result.exceptionOrNull()?.message)
    }
}
