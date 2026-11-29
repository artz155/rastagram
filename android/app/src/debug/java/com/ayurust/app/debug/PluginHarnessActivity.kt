package com.ayurust.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ayurust.app.ui.PluginCard
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginMenuRow
import com.ayurust.data.model.PluginRunOutput
import com.ayurust.data.model.PluginSettingOption
import com.ayurust.data.model.PluginSettingRow
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme

/** Debug-only rendering of the real plugin card with synthetic observations. */
class PluginHarnessActivity : ComponentActivity() {

    @Volatile
    var lastSettingKey: String? = null
        private set

    @Volatile
    var lastSettingValue: String? = null
        private set

    @Volatile
    var menuClicks: Int = 0
        private set

    @Volatile
    var testClicks: Int = 0
        private set

    @Volatile
    var uninstallClicks: Int = 0
        private set

    private var runState by mutableStateOf(initialRun())

    private fun initialRun() = PluginRunOutput(
        raw = "{}",
        result = "ok",
        settings = listOf(
            PluginSettingRow(
                kind = "Switch",
                fields = mapOf("title" to "Enabled", "key" to "enabled"),
                key = "enabled",
                value = "true",
            ),
            PluginSettingRow(
                kind = "Selector",
                fields = mapOf("title" to "Mode", "key" to "mode"),
                key = "mode",
                value = "safe",
                options = listOf(
                    PluginSettingOption("Fast", "fast"),
                    PluginSettingOption("Safe", "safe"),
                ),
            ),
            PluginSettingRow(
                kind = "Input",
                fields = mapOf("title" to "Greeting", "key" to "greeting"),
                key = "greeting",
                value = "Hello",
            ),
        ),
        menu = listOf(PluginMenuRow(id = "run", text = "Run")),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val plugin = PluginInfo(
            id = "harness",
            name = "Harness Plugin",
            version = "1.0",
            author = "tests",
            description = "Synthetic plugin card",
            runtime = "python",
            enabled = true,
            trust = "approved",
            permissions = emptyList(),
            granted = emptyList(),
            crashCount = 0,
            lastFailure = null,
        )
        setContent {
            AyuTheme(darkTheme = false) {
                ProvideUiStrings(language = "en") {
                    PluginCard(
                        plugin = plugin,
                        run = runState,
                        busy = false,
                        onToggle = {},
                        onGrant = { _, _ -> },
                        onUninstall = {
                            uninstallClicks += 1
                        },
                        onTest = {
                            testClicks += 1
                        },
                        onMenuClick = {
                            menuClicks += 1
                        },
                        onSetting = { key, value ->
                            lastSettingKey = key
                            lastSettingValue = value?.toString()
                            runState = runState.copy(
                                settings = runState.settings.map { row ->
                                    if (row.key == key) row.copy(value = value?.toString()) else row
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}
