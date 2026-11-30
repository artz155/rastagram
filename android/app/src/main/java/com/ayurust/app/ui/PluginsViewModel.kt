package com.ayurust.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.model.PluginRunOutput
import com.ayurust.data.model.PluginRunParser
import com.ayurust.data.repository.PluginRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PluginsUiState(
    val plugins: List<PluginInfo> = emptyList(),
    val safeMode: Boolean = false,
    val inspection: PluginInspection? = null,
    val inspectPath: String? = null,
    val testOutput: String? = null,
    val runs: Map<String, PluginRunOutput> = emptyMap(),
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
        loadSafeMode()
    }

    fun refresh() = run {
        repository.refresh().onFailure(::report)
    }

    private fun loadSafeMode() = run {
        repository.safeMode()
            .onSuccess { active -> _state.update { it.copy(safeMode = active) } }
            .onFailure(::report)
    }

    fun setSafeMode(enabled: Boolean) = run {
        repository.setSafeMode(enabled)
            .onSuccess { active -> _state.update { it.copy(safeMode = active) } }
            .onFailure(::report)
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

    /** Installs a bundled example without a permission dialog (none are declared). */
    fun installBundled(path: String) = run {
        repository.inspect(path)
            .onSuccess { inspection ->
                repository.install(
                    path = path,
                    approved = true,
                    grants = inspection.permissions.map { it.name },
                )
                    .onSuccess { plugin ->
                        _state.update { it.copy(testOutput = "${plugin.name}: installed") }
                    }
                    .onFailure(::report)
            }
            .onFailure(::report)
    }

    fun test(id: String) = run {
        repository.run(id, "{}")
            .onSuccess { output ->
                saveRun(id, output)
            }
            .onFailure(::report)
    }

    fun runMenuItem(id: String, itemId: String) = run {
        repository.runMenuAction(id, itemId)
            .onSuccess { output -> saveRun(id, output.raw, output) }
            .onFailure(::report)
    }

    /**
     * Saves one editable plugin setting. [value] keeps its JSON type: switches
     * send booleans, selectors and inputs send strings; the Python host coerces
     * strings to the type the plugin already stores.
     */
    fun updateSetting(id: String, key: String, value: Any?) = run {
        repository.saveSettings(id, mapOf(key to value))
            .onSuccess { output ->
                _state.update {
                    it.copy(runs = it.runs + (id to output), error = null)
                }
            }
            .onFailure(::report)
    }

    private fun saveRun(id: String, raw: String, parsed: PluginRunOutput = PluginRunParser.parse(raw)) {
        _state.update {
            it.copy(
                testOutput = "$id -> $raw",
                runs = it.runs + (id to parsed),
            )
        }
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

    /** Shows a copy/inspection failure that happened outside the repository. */
    fun showError(message: String) {
        _state.update { it.copy(error = message) }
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
