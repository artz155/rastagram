package com.ayurust.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.app.BuildConfig
import com.ayurust.app.security.SecretStore
import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.QrLoginState
import com.ayurust.data.model.QrLoginStatus
import com.ayurust.data.model.TelegramAuthState
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LoginUiState(
    val auth: TelegramAuthState = TelegramAuthState(),
    val busy: Boolean = false,
    val error: String? = null,
    val needsCredentials: Boolean = false,
    val restoring: Boolean = false,
    val floodWaitSeconds: Int = 0,
    /** Non-null while the QR login panel is open. */
    val qr: QrLoginState? = null,
    val qrLoading: Boolean = false,
)

class LoginViewModel(
    private val repository: TelegramRepository,
    private val secrets: SecretStore,
    /** Account slot whose session file and key this login writes to. */
    private val slot: Int = 0,
) : ViewModel() {

    private val bundledApiId = BuildConfig.AYU_API_ID
    private val bundledApiHash = BuildConfig.AYU_API_HASH

    private val _state = MutableStateFlow(
        LoginUiState(
            needsCredentials = bundledApiId == 0 && !secrets.hasCredentials,
            restoring = bundledApiId != 0 || secrets.hasCredentials,
        ),
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()
    private var cooldownJob: Job? = null
    private var qrJob: Job? = null

    init {
        viewModelScope.launch {
            repository.state.collect { auth ->
                _state.update { current ->
                    current.copy(
                        auth = auth,
                        busy = if (auth.authorized) false else current.busy,
                    )
                }
            }
        }
    }

    fun saveCredentials(apiIdText: String, apiHashText: String) {
        val apiId = apiIdText.trim().toIntOrNull()
        val apiHash = apiHashText.trim()
        if (apiId == null || apiId <= 0) {
            _state.update { it.copy(error = "API ID must be a positive number") }
            return
        }
        if (apiHash.length < 16) {
            _state.update { it.copy(error = "API hash looks too short") }
            return
        }
        secrets.apiId = apiId
        secrets.apiHash = apiHash
        _state.update { it.copy(needsCredentials = false, error = null) }
        restore(apiId, apiHash)
    }

    fun sendCode(phone: String) = launch {
        repository.requestCode(phone).getOrThrow()
    }

    fun submitCode(code: String) = launch {
        repository.submitCode(code).getOrThrow()
    }

    fun submitPassword(password: String) = launch {
        repository.submitPassword(password).getOrThrow()
    }

    fun resendCode() {
        val phone = _state.value.auth.phone ?: return
        sendCode(phone)
    }

    /**
     * Opens the QR panel: exports a code, draws it, polls every
     * [QrLoginPolicy.POLL_INTERVAL_MS] and re-exports it five seconds before
     * `expires`. A confirmed login refreshes the native state, a 2FA account
     * switches to the password form, and a data-centre migration shows a notice
     * and starts the code again.
     */
    fun startQrLogin() {
        qrJob?.cancel()
        _state.update {
            it.copy(
                qr = QrLoginState(),
                qrLoading = true,
                error = null,
            )
        }
        qrJob = viewModelScope.launch { pollQrLogin() }
    }

    private suspend fun pollQrLogin() {
        var code = exportQrCode() ?: return
        while (viewModelScope.isActive) {
            val status = pollQrStatus(code) ?: return
            when {
                QrLoginPolicy.isTerminal(status) || status == QrLoginStatus.PASSWORD -> {
                    // The native state already moved on; mirror it so the screen
                    // switches to the signed-in or password step.
                    repository.refreshState().onFailure(::reportQrFailure)
                    return
                }

                QrLoginPolicy.needsRestart(status) -> {
                    // A DC migration owns the token until the import finishes;
                    // give it a moment, then start the code again. An expired
                    // code is replaced immediately.
                    if (status is QrLoginStatus.MIGRATE) {
                        delay(QrLoginPolicy.MIGRATE_RESTART_DELAY_MS)
                    }
                    code = exportQrCode() ?: return
                }

                else -> {
                    delay(QrLoginPolicy.POLL_INTERVAL_MS)
                    if (QrLoginPolicy.shouldRefresh(code.expiresAt, System.currentTimeMillis())) {
                        code = exportQrCode() ?: return
                    }
                }
            }
        }
    }

    /** Exports a code and stores it; `null` stops the loop after an error. */
    private suspend fun exportQrCode(): QrLoginCode? {
        _state.update { it.copy(qrLoading = it.qr?.code?.hasCode != true) }
        val result = repository.qrStart()
        return result.fold(
            onSuccess = { code ->
                _state.update { current ->
                    val qr = current.qr ?: QrLoginState()
                    current.copy(
                        qr = qr.copy(
                            code = code,
                            // A real code means a fresh round; an empty one is
                            // the migration placeholder, keep its notice.
                            status = if (code.hasCode) QrLoginStatus.WAITING else qr.status,
                        ),
                        qrLoading = false,
                        error = null,
                    )
                }
                code
            },
            onFailure = { error ->
                reportQrFailure(error)
                null
            },
        )
    }

    /** One poll; `null` stops the loop when polling cannot continue. */
    private suspend fun pollQrStatus(code: QrLoginCode): QrLoginStatus? {
        val result = repository.qrPoll(code.token)
        return result.fold(
            onSuccess = { raw ->
                val status = QrLoginStatus.fromWire(raw)
                _state.update { current ->
                    val qr = current.qr ?: QrLoginState()
                    current.copy(
                        qr = qr.copy(code = code, status = status),
                        qrLoading = false,
                    )
                }
                status
            },
            onFailure = { error ->
                reportQrFailure(error)
                null
            },
        )
    }

    private fun reportQrFailure(error: Throwable) {
        val seconds = floodWaitSeconds(error.message)
        if (seconds != null) {
            startCooldown(seconds)
            _state.update { it.copy(qrLoading = false) }
            return
        }
        _state.update {
            it.copy(
                qrLoading = false,
                error = error.message ?: "QR login failed",
            )
        }
    }

    fun stopQrLogin() {
        qrJob?.cancel()
        qrJob = null
        _state.update { it.copy(qr = null, qrLoading = false) }
    }

    fun retry() {
        // Inside the QR panel a retry means a fresh code, not a phone login.
        if (_state.value.qr != null) {
            startQrLogin()
            return
        }
        val apiId = bundledApiId.takeIf { it != 0 } ?: secrets.apiId ?: return
        val apiHash = bundledApiHash.takeIf { it.isNotBlank() } ?: secrets.apiHash ?: return
        restore(apiId, apiHash)
    }

    /** The native bridge opens asynchronously; retry once it is ready. */
    fun onBridgeReady() {
        val apiId = bundledApiId.takeIf { it != 0 } ?: secrets.apiId ?: return
        val apiHash = bundledApiHash.takeIf { it.isNotBlank() } ?: secrets.apiHash ?: return
        if (_state.value.auth.authorized) return
        restore(apiId, apiHash)
    }

    fun onBridgeUnavailable(reason: String) {
        cooldownJob?.cancel()
        _state.update {
            it.copy(restoring = false, busy = false, error = reason)
        }
    }

    fun resetCredentials() {
        qrJob?.cancel()
        qrJob = null
        secrets.clear(slot)
        _state.value = LoginUiState(needsCredentials = true)
    }

    private fun restore(apiId: Int, apiHash: String) = launch {
        repository.restore(apiId, apiHash, secrets.sessionKey(slot)).getOrThrow()
    }

    private fun launch(block: suspend () -> Unit) {
        if (_state.value.floodWaitSeconds > 0) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            try {
                block()
                _state.update { it.copy(busy = false, restoring = false, floodWaitSeconds = 0) }
            } catch (error: Throwable) {
                val seconds = floodWaitSeconds(error.message)
                if (seconds != null) {
                    startCooldown(seconds)
                }
                _state.update {
                    it.copy(
                        busy = false,
                        restoring = false,
                        error = if (seconds != null) {
                            "Telegram rate limit: retry in ${formatWait(seconds)}"
                        } else {
                            error.message ?: "Telegram request failed"
                        },
                    )
                }
            }
        }
    }

    private fun startCooldown(seconds: Int) {
        cooldownJob?.cancel()
        _state.update { it.copy(floodWaitSeconds = seconds) }
        cooldownJob = viewModelScope.launch {
            var remaining = seconds
            while (remaining > 0) {
                delay(1_000)
                remaining -= 1
                _state.update { current ->
                    if (current.floodWaitSeconds > 0) {
                        current.copy(floodWaitSeconds = remaining)
                    } else {
                        current
                    }
                }
            }
        }
    }

    private fun floodWaitSeconds(message: String?): Int? {
        val match = Regex("FLOOD_WAIT_(\\d+)").find(message.orEmpty()) ?: return null
        return match.groupValues[1].toIntOrNull()?.coerceIn(1, 24 * 60 * 60)
    }

    private fun formatWait(seconds: Int): String =
        if (seconds >= 60) "${seconds / 60}m ${seconds % 60}s" else "${seconds}s"

    class Factory(
        private val repository: TelegramRepository,
        private val secrets: SecretStore,
        private val slot: Int = 0,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LoginViewModel(repository, secrets, slot) as T
    }
}
