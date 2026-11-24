package com.ayurust.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.repository.PluginRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PluginsUiState(
    val plugins: List<PluginInfo> = emptyList(),
    val inspection: PluginInspection? = null,
    val inspectPath: String? = null,
    val testOutput: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

class PluginsViewModel(private val repository: PluginRepository) : ViewModel() {
    private val _state = MutableStateFlow(PluginsUiState())
    val state: StateFlow<PluginsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.plugins.collect { plugins ->
                _state.update { it.copy(plugins = plugins) }
            }
        }
        refresh()
    }

    fun refresh() = run {
        repository.refresh().onFailure(::report)
    }

    fun inspect(path: String) = run {
        repository.inspect(path)
            .onSuccess { inspection ->
                _state.update { it.copy(inspection = inspection, inspectPath = path) }
            }
            .onFailure(::report)
    }

    fun install(approved: Boolean, grants: List<String>) {
        val path = _state.value.inspectPath ?: return
        run {
            repository.install(path, approved, grants)
                .onSuccess {
                    _state.update {
                        it.copy(inspection = null, inspectPath = null)
                    }
                }
                .onFailure(::report)
        }
    }

    fun dismissInspection() {
        _state.update { it.copy(inspection = null, inspectPath = null) }
    }

    fun setEnabled(id: String, enabled: Boolean) = run {
        repository.setEnabled(id, enabled).onFailure(::report)
    }

    fun setGrant(id: String, permission: String, granted: Boolean) = run {
        repository.setGrant(id, permission, granted).onFailure(::report)
    }

    fun uninstall(id: String) = run {
        repository.uninstall(id).onFailure(::report)
    }

    fun test(id: String) = run {
        repository.run(id, "{}")
            .onSuccess { output ->
                _state.update { it.copy(testOutput = "$id -> $output") }
            }
            .onFailure(::report)
    }

    fun trustSigner(key: String) = run {
        repository.trustSigner(key)
            .onSuccess {
                val path = _state.value.inspectPath
                if (path != null) {
                    repository.inspect(path).onSuccess { inspection ->
                        _state.update {
                            it.copy(inspection = inspection, error = null)
                        }
                    }
                }
            }
            .onFailure(::report)
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            try {
                block()
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun report(error: Throwable) {
        _state.update {
            it.copy(error = error.message ?: "plugin operation failed")
        }
    }

    class Factory(private val repository: PluginRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PluginsViewModel(repository) as T
    }
}
