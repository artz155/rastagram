package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Send-hook plumbing between the repository and the Python runtime. The runtime
 * and bridge are fakes; no CPython, socket or account is involved.
 */
class SendHooksTest {

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> emptyList<Any>()
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        return Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
    }

    private fun repository(): PluginRepository {
        val provider = AyuBridgeProvider { bridge() }
        runBlocking { provider.initialize() }
        return PluginRepository(provider)
    }

    @After
    fun tearDown() {
        PythonRuntimeProvider.runtime = null
    }

    @Test
    fun modifiedAndCancelledOutcomesReachTheCaller() = runBlocking {
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ) = "{}"

            override fun sendHooks(account: Long, message: String) =
                SendHookOutcome(cancelled = false, text = "changed:$message")
        }
        assertEquals("changed:/sf", repository().applySendHooks(0, "/sf")?.text)

        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ) = "{}"

            override fun sendHooks(account: Long, message: String) =
                SendHookOutcome(cancelled = true, text = message)
        }
        assertEquals(true, repository().applySendHooks(0, "hello")?.cancelled)
    }

    @Test
    fun missingOrFailingRuntimeNeverBlocksSending() = runBlocking {
        PythonRuntimeProvider.runtime = null
        assertNull(repository().applySendHooks(0, "hello"))

        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ) = "{}"

            override fun sendHooks(account: Long, message: String): SendHookOutcome? =
                throw IllegalStateException("host crashed")
        }
        assertNull(repository().applySendHooks(0, "hello"))
    }

    @Test
    fun hookErrorsAreReportedToThePluginRegistry() = runBlocking {
        var reported: Pair<String, String>? = null
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> emptyList<Any>()
                "pluginReportFailure" -> {
                    val id = args!![0] as String
                    val error = args[1] as String
                    reported = id to error
                    com.ayurust.data.model.PluginInfo(
                        id = id,
                        name = "plugin",
                        version = "1",
                        author = "",
                        description = "",
                        runtime = "python",
                        enabled = false,
                        trust = "approved",
                        permissions = emptyList(),
                        granted = emptyList(),
                        crashCount = 1,
                        lastFailure = error,
                    )
                }
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        val bridge = Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ) = "{}"

            override fun sendHooks(account: Long, message: String) = SendHookOutcome(
                cancelled = false,
                text = message,
                errors = listOf("py_plugin: RuntimeError"),
            )
        }

        val outcome = PluginRepository(provider).applySendHooks(0, "hello")

        assertEquals(listOf("py_plugin: RuntimeError"), outcome?.errors)
        assertEquals("py_plugin" to "py_plugin: RuntimeError", reported)
    }

    @Test
    fun pluginWithoutMessagesModifyIsNotWarmedForSendHooks() = runBlocking {
        var runs = 0
        val plugin = com.ayurust.data.model.PluginInfo(
            id = "py_plugin",
            name = "plugin",
            version = "1",
            author = "",
            description = "",
            runtime = "python",
            enabled = true,
            trust = "approved",
            permissions = emptyList(),
            granted = emptyList(),
            crashCount = 0,
            lastFailure = null,
        )
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> listOf(plugin)
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        val bridge = Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ): String {
                runs += 1
                return "{}"
            }

            override fun sendHooks(account: Long, message: String) =
                SendHookOutcome(cancelled = false, text = message)
        }

        PluginRepository(provider).applySendHooks(0, "hello")

        assertEquals(0, runs)
    }

    @Test
    fun disablingAPluginUnregistersItsHooks() = runBlocking {
        val unregistered = mutableListOf<String>()
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "plugins" -> emptyList<Any>()
                "setPluginEnabled" -> com.ayurust.data.model.PluginInfo(
                    id = args!![0] as String,
                    name = "plugin",
                    version = "1",
                    author = "",
                    description = "",
                    runtime = "python",
                    enabled = args[1] as Boolean,
                    trust = "approved",
                    permissions = emptyList(),
                    granted = emptyList(),
                    crashCount = 0,
                    lastFailure = null,
                )
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        val bridge = Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        val repository = PluginRepository(provider)
        PythonRuntimeProvider.runtime = object : PythonPluginRuntime {
            override fun run(
                pluginId: String,
                path: String,
                entry: String,
                eventJson: String,
                storageAllowed: Boolean,
            ) = "{}"

            override fun unregisterHooks(pluginId: String) {
                unregistered += pluginId
            }
        }
        val result = repository.setEnabled("py_plugin", false)
        assertTrue(
            "unexpected failure: ${result.exceptionOrNull()}",
            result.isSuccess,
        )
        assertEquals(listOf("py_plugin"), unregistered)
    }
}
