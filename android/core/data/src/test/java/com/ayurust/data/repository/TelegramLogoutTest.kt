package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.TelegramAuthState
import com.ayurust.data.model.TelegramLoginStep
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the account logout path. The bridge is a controlled fake
 * returning synthetic responses; no socket, session or Telegram account is
 * involved. Files below are throw-away fixtures, not app data.
 */
class TelegramLogoutTest {

    private val authorized = TelegramAuthState(
        step = TelegramLoginStep.AUTHORIZED,
        authorized = true,
        me = "Synthetic User",
    )
    private val signedOut = TelegramAuthState(
        step = TelegramLoginStep.IDLE,
        authorized = false,
        me = null,
    )

    private fun fakeBridge(
        open: TelegramAuthState = authorized,
        logout: () -> TelegramAuthState = { signedOut },
    ): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getVersion" -> "test"
                "telegramOpen" -> open
                "telegramIsAuthorized" -> open
                "telegramLogout" -> logout()
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        return Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
    }

    private fun repository(bridge: AyuBridge, dir: File): TelegramRepository {
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    private fun fixtureDir(): File =
        java.nio.file.Files.createTempDirectory("ayu-logout-test-").toFile()
            .also { it.deleteOnExit() }

    @Test
    fun successfulLogoutPublishesSignedOutStateWithoutProfileAndKeepsLocalFiles() = runBlocking {
        val dir = fixtureDir()
        val session = File(dir, "telegram.session").apply { writeText("synthetic session") }
        val database = File(dir, "messages.sqlite").apply { writeText("synthetic db") }
        val repository = repository(fakeBridge(), dir)

        assertEquals(authorized, repository.restore(1, "hash", ByteArray(32)).getOrThrow())
        assertEquals(authorized, repository.state.value)

        val result = repository.logout()

        assertTrue(result.isSuccess)
        assertEquals(signedOut, result.getOrThrow())
        assertEquals(signedOut, repository.state.value)
        assertFalse(repository.state.value.authorized)
        assertNull(repository.state.value.me)

        // The logout call itself does not erase the local session file or the
        // shared cache database; this test pins down that boundary.
        assertTrue(session.exists())
        assertTrue(database.exists())
        assertEquals("synthetic session", session.readText())
        assertEquals("synthetic db", database.readText())
    }

    @Test
    fun failedLogoutReportsFailureAndKeepsAuthorizedState() = runBlocking {
        val dir = fixtureDir()
        val repository = repository(
            fakeBridge(
                logout = { throw IllegalStateException("network down") },
            ),
            dir,
        )
        assertEquals(authorized, repository.restore(1, "hash", ByteArray(32)).getOrThrow())

        val result = repository.logout()

        assertTrue(result.isFailure)
        assertEquals("network down", result.exceptionOrNull()?.message)
        assertEquals(authorized, repository.state.value)
        assertTrue(repository.state.value.authorized)
        assertEquals("Synthetic User", repository.state.value.me)
    }

    @Test
    fun logoutWithoutABridgeCannotPretendToSucceed() = runBlocking {
        val dir = fixtureDir()
        val provider = AyuBridgeProvider { error("not initialized") }
        val repository = TelegramRepository(provider, File(dir, "telegram.session"))

        val result = repository.logout()

        assertTrue(result.isFailure)
        assertFalse(result.isSuccess)
        assertFalse(repository.state.value.authorized)
        assertNull(repository.state.value.me)
    }
}
