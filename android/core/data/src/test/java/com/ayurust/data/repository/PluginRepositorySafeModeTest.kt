package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.PluginInfo
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Safe Mode is a switch over the Rust registry; the fake bridge mirrors it. */
class PluginRepositorySafeModeTest {

    private var safe = false
    private var setCalls = 0
    private var bridgeFails = false

    private val plugin = PluginInfo(
        id = "demo",
        name = "Demo",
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

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> listOf(plugin.copy(enabled = !safe))
                "pluginSafeMode" -> safe
                "pluginSetSafeMode" -> {
                    setCalls += 1
                    if (bridgeFails) throw IllegalStateException("bridge down")
                    safe = args[0] as Boolean
                    safe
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

    @Test
    fun enablingSafeModeCallsBridgeAndDisablesPlugins() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()
        assertFalse(repository.safeMode().getOrThrow())
        assertTrue(repository.plugins.value.single().enabled)

        assertTrue(repository.setSafeMode(true).getOrThrow())

        assertEquals(1, setCalls)
        assertTrue(safe)
        assertFalse(repository.plugins.value.single().enabled)
    }

    @Test
    fun bridgeFailureIsReturnedAndStateStaysUnchanged() = runBlocking {
        val repository = repository(bridge())
        repository.refresh()
        bridgeFails = true

        val result = repository.setSafeMode(true)

        assertTrue(result.isFailure)
        assertEquals("bridge down", result.exceptionOrNull()?.message)
        assertFalse(safe)
        assertTrue(repository.plugins.value.single().enabled)
    }
}
