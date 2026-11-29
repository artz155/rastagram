package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.Folder
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRepositoryFolderPersistenceTest {

    private var saved: String? = null

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "getSetting" -> saved
                "setSetting" -> {
                    saved = args[1] as String
                    Unit
                }
                "listDialogs", "listDialogsInFolder" -> emptyList<com.ayurust.data.model.Chat>()
                "folders" -> listOf(Folder(7, "Work", null, 0))
                "draft" -> null
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        return Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
    }

    private fun repository(): ChatRepository {
        val provider = AyuBridgeProvider { bridge() }
        runBlocking { provider.initialize() }
        return ChatRepository(provider, Dispatchers.Unconfined)
    }

    @Test
    fun selectedFolderSurvivesARepositoryRestart() = runBlocking {
        val first = repository()
        first.refresh()
        assertNull(first.state.value.folderId)

        first.selectFolder(7)
        assertEquals("7", saved)
        assertEquals(7L, first.state.value.folderId)

        val restarted = repository()
        restarted.refresh()
        assertEquals(7L, restarted.state.value.folderId)

        restarted.selectFolder(null)
        assertEquals("", saved)
        assertNull(restarted.state.value.folderId)
    }

    @Test
    fun missingOrStalePreferenceFallsBackToAllChats() = runBlocking {
        saved = "999"
        val repository = repository()
        repository.refresh()
        assertNull(repository.state.value.folderId)
    }
}
