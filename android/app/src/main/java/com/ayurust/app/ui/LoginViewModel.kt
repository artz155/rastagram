package com.ayurust.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.app.BuildConfig
import com.ayurust.app.security.SecretStore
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
    val qr: com.ayurust.data.model.QrLoginState? = null,
    val qrLoading: Boolean = false,
)

class LoginViewModel(
    private val repository: TelegramRepository,
    private val secrets: SecretStore,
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
     * Opens the QR panel and polls Telegram until the phone confirms the login
     * or the account needs its 2FA password (then the normal password form is
     * used and polling pauses).
     */
    fun startQrLogin() {
        qrJob?.cancel()
        _state.update {
            it.copy(
                qr = com.ayurust.data.model.QrLoginState(),
                qrLoading = true,
                error = null,
            )
        }
        qrJob = viewModelScope.launch {
            while (isActive) {
                val awaitingPassword = _state.value.qr?.auth?.step ==
                    com.ayurust.data.model.TelegramLoginStep.AWAITING_PASSWORD
                if (awaitingPassword) {
                    // The password form drives the rest; polling would only
                    // repeat SESSION_PASSWORD_NEEDED.
                    delay(1_000)
                    continue
                }
                val result = repository.qrLogin(emptyList())
                result.onSuccess { qr ->
                    _state.update {
                        it.copy(qr = qr, qrLoading = false, error = null)
                    }
                    if (qr.auth.authorized) {
                        qrJob = null
                        return@launch
                    }
                }.onFailure { error ->
                    val seconds = floodWaitSeconds(error.message)
                    if (seconds != null) {
                        startCooldown(seconds)
                        _state.update { it.copy(qrLoading = false) }
                        return@launch
                    }
                    _state.update { current ->
                        val keepUrl = current.qr?.auth?.step !=
                            com.ayurust.data.model.TelegramLoginStep.AWAITING_PASSWORD
                        current.copy(
                            qr = current.qr?.copy(url = if (keepUrl) current.qr?.url else null),
                            qrLoading = false,
                            error = error.message ?: "QR login failed",
                        )
                    }
                }
                delay(2_000)
            }
        }
    }

    fun stopQrLogin() {
        qrJob?.cancel()
        qrJob = null
        _state.update { it.copy(qr = null, qrLoading = false) }
    }

    fun retry() {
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
        secrets.clear()
        _state.value = LoginUiState(needsCredentials = true)
    }

    private fun restore(apiId: Int, apiHash: String) = launch {
        repository.restore(apiId, apiHash, secrets.sessionKey()).getOrThrow()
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
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LoginViewModel(repository, secrets) as T
    }
}
