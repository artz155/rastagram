package com.ayurust.app.debug.td

import android.content.Context
import com.sun.jna.Pointer
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * Minimal TDLib session used to prove the JSON interface on a device before any
 * migration: parameters, phone/code/2FA login, chat list and a text message.
 *
 * The receive loop runs on its own thread exactly like TDLib's own examples; the
 * UI observes [state] and never touches the client directly.
 */
internal class TdSpikeController(private val context: Context) {

    data class ChatEntry(val id: Long, val title: String)

    data class State(
        val running: Boolean = false,
        val status: String = "Остановлен",
        val version: String? = null,
        val needsPhone: Boolean = false,
        val needsCode: Boolean = false,
        val needsPassword: Boolean = false,
        val ready: Boolean = false,
        val chats: List<ChatEntry> = emptyList(),
        val log: List<String> = emptyList(),
        val lastRoundTripMs: Long? = null,
        val fatal: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var library: TdJsonLibrary? = null
    private var client: Pointer? = null
    private var loop: Thread? = null

    @Volatile
    private var running = false

    private val sendTimes = mutableMapOf<Long, Long>()

    fun start(apiId: Int, apiHash: String) {
        if (running) return
        val lib = try {
            TdJsonLibrary.load()
        } catch (error: Throwable) {
            _state.update {
                it.copy(fatal = "libtdjson не загрузилась: ${error.message}", status = "Ошибка")
            }
            return
        }
        val created = lib.td_json_client_create()
        if (created == null) {
            _state.update { it.copy(fatal = "td_json_client_create вернул null") }
            return
        }
        library = lib
        client = created
        running = true
        val version = lib.td_json_client_execute(
            null,
            """{"@type":"getOption","name":"version"}""",
        ).let(TdJsonLibrary::takeString)
            ?.let { runCatching { JSONObject(it).optString("value") }.getOrNull() }
        _state.update {
            it.copy(
                running = true,
                status = "Запускается",
                version = version,
                log = listOf("TDLib $version, ABI загружен"),
            )
        }
        send(
            JSONObject()
                .put("@type", "setLogVerbosityLevel")
                .put("new_verbosity_level", 1)
                .toString(),
        )
        val root = File(context.filesDir, "tdlib-spike").apply { mkdirs() }
        send(
            JSONObject()
                .put("@type", "setTdlibParameters")
                .put("database_directory", File(root, "db").apply { mkdirs() }.absolutePath)
                .put("files_directory", File(root, "files").apply { mkdirs() }.absolutePath)
                .put("database_encryption_key", "")
                .put("use_message_database", true)
                .put("use_secret_chats", true)
                .put("use_chat_info_database", true)
                .put("use_file_database", true)
                .put("api_id", apiId)
                .put("api_hash", apiHash)
                .put("system_language_code", "ru")
                .put("device_model", "AyuRust TDLib spike")
                .put("system_version", android.os.Build.VERSION.RELEASE ?: "Android")
                .put("application_version", "spike")
                .toString(),
        )
        loop = Thread({ receiveLoop(lib, created) }, "td-spike").apply {
            isDaemon = true
            start()
        }
    }

    fun submitPhone(phone: String) {
        send(
            JSONObject()
                .put("@type", "setAuthenticationPhoneNumber")
                .put("phone_number", phone.trim())
                .put(
                    "settings",
                    JSONObject()
                        .put("@type", "phoneNumberAuthenticationSettings")
                        .put("allow_flash_call", false)
                        .put("is_current_phone_number", true)
                        .put("allow_sms_retriever_api", false),
                )
                .toString(),
        )
        _state.update { it.copy(needsPhone = false, status = "Код отправлен") }
    }

    fun submitCode(code: String) {
        send(
            JSONObject()
                .put("@type", "checkAuthenticationCode")
                .put("code", code.trim())
                .toString(),
        )
        _state.update { it.copy(needsCode = false, status = "Проверяем код") }
    }

    fun submitPassword(password: String) {
        send(
            JSONObject()
                .put("@type", "checkAuthenticationPassword")
                .put("password", password)
                .toString(),
        )
        _state.update { it.copy(needsPassword = false, status = "Проверяем пароль") }
    }

    fun requestChats() {
        send("""{"@type":"loadChats","chat_list":{"@type":"chatListMain"},"limit":100}""")
        send("""{"@type":"getChats","chat_list":{"@type":"chatListMain"},"limit":100}""")
    }

    /** Sends one text message and records the round trip reported by TDLib. */
    fun sendText(chatId: Long, text: String) {
        sendTimes[chatId] = System.currentTimeMillis()
        send(
            JSONObject()
                .put("@type", "sendMessage")
                .put("chat_id", chatId)
                .put(
                    "input_message_content",
                    JSONObject()
                        .put("@type", "inputMessageText")
                        .put(
                            "text",
                            JSONObject()
                                .put("@type", "formattedText")
                                .put("text", text),
                        ),
                )
                .toString(),
        )
        append("→ sendMessage chat=$chatId")
    }

    fun stop() {
        running = false
        client?.let { pointer -> runCatching { library?.td_json_client_destroy(pointer) } }
        client = null
        loop?.interrupt()
        loop = null
        _state.update { it.copy(running = false, ready = false, status = "Остановлен") }
    }

    private fun send(json: String) {
        val pointer = client ?: return
        library?.td_json_client_send(pointer, json)
    }

    private fun receiveLoop(lib: TdJsonLibrary, pointer: Pointer) {
        while (running) {
            val raw = TdJsonLibrary.takeString(
                lib.td_json_client_receive(pointer, 1.0),
            ) ?: continue
            runCatching { JSONObject(raw) }
                .onSuccess(::handleUpdate)
                .onFailure { append("Некорректный JSON: ${it.message}") }
        }
    }

    private fun handleUpdate(update: JSONObject) {
        when (val type = update.optString("@type")) {
            "updateAuthorizationState" -> handleAuthorization(update.getJSONObject("authorization_state"))
            "updateNewChat" -> {
                val chat = update.getJSONObject("chat")
                addChat(chat.optLong("id"), chat.optString("title"))
            }
            "updateChatTitle" -> addChat(update.optLong("chat_id"), update.optString("title"))
            "updateMessageSendSucceeded" -> {
                val message = update.getJSONObject("message")
                val chatId = message.optLong("chat_id")
                val started = sendTimes.remove(chatId)
                val rtt = started?.let { System.currentTimeMillis() - it }
                _state.update { it.copy(lastRoundTripMs = rtt) }
                append("✓ отправлено в chat=$chatId" + (rtt?.let { " за ${it} мс" } ?: ""))
            }
            "updateMessageSendFailed" -> {
                append("✗ отправка не удалась: " + update.optJSONObject("error")?.optString("message"))
            }
            "updateConnectionState" -> {
                val connection = update.optJSONObject("state")?.optString("@type").orEmpty()
                append("соединение: $connection")
            }
            "error" -> {
                val message = update.optString("message")
                append("ошибка $type: $message")
                _state.update { it.copy(fatal = message) }
            }
        }
    }

    private fun handleAuthorization(state: JSONObject) {
        when (val type = state.optString("@type")) {
            "authorizationStateWaitPhoneNumber" -> {
                _state.update {
                    it.copy(needsPhone = true, status = "Введите номер телефона")
                }
                append("ждём номер телефона")
            }
            "authorizationStateWaitCode" -> {
                _state.update { it.copy(needsCode = true, status = "Введите код из Telegram") }
                append("ждём код подтверждения")
            }
            "authorizationStateWaitPassword" -> {
                _state.update { it.copy(needsPassword = true, status = "Введите пароль 2FA") }
                append("ждём пароль 2FA")
            }
            "authorizationStateReady" -> {
                _state.update {
                    it.copy(
                        ready = true,
                        needsPhone = false,
                        needsCode = false,
                        needsPassword = false,
                        status = "Авторизован",
                    )
                }
                append("авторизация готова")
                requestChats()
            }
            "authorizationStateClosed" -> {
                _state.update { it.copy(ready = false, status = "Сессия закрыта") }
                append("сессия закрыта")
            }
            else -> append("состояние авторизации: $type")
        }
    }

    private fun addChat(id: Long, title: String) {
        if (id == 0L) return
        _state.update { current ->
            val existing = current.chats.indexOfFirst { it.id == id }
            val entry = ChatEntry(id, title.ifBlank { "Чат $id" })
            val chats = if (existing >= 0) {
                current.chats.toMutableList().also { it[existing] = entry }
            } else {
                current.chats + entry
            }
            current.copy(chats = chats.sortedBy { it.title.lowercase() })
        }
    }

    private fun append(line: String) {
        _state.update { current ->
            current.copy(log = (current.log + line).takeLast(200))
        }
    }
}
