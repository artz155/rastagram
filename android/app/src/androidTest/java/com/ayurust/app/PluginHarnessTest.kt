package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.PluginHarnessActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Renders the real plugin card and verifies its setting/menu callbacks. */
@RunWith(AndroidJUnit4::class)
class PluginHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<PluginHarnessActivity>()

    @Test
    fun cardShowsIdentitySettingsAndMenu() {
        compose.onNodeWithText("Harness Plugin").assertIsDisplayed()
        compose.onNodeWithText("v1.0 · python · approved").assertIsDisplayed()
        compose.onNodeWithText("Synthetic plugin card").assertIsDisplayed()
        compose.onNodeWithTag("plugin-switch-enabled").assertIsDisplayed().assertIsOn()
        compose.onNodeWithText("Safe  ›").assertIsDisplayed()
        compose.onNodeWithText("Hello  ›").assertIsDisplayed()
        compose.onNodeWithTag("plugin-menu-run").assertIsDisplayed()
    }

    @Test
    fun switchReportsTheNewValue() {
        compose.onNodeWithTag("plugin-switch-enabled").performClick()
        compose.waitForIdle()

        assertEquals("enabled", compose.activity.lastSettingKey)
        assertEquals("false", compose.activity.lastSettingValue)
    }

    @Test
    fun selectorDialogAppliesSafe() {
        compose.onNodeWithTag("plugin-row-mode").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Mode").assertIsDisplayed()

        compose.onNodeWithText("Safe").performClick()
        compose.waitForIdle()

        assertEquals("mode", compose.activity.lastSettingKey)
        assertEquals("safe", compose.activity.lastSettingValue)
    }

    @Test
    fun inputDialogSavesEditedGreeting() {
        compose.onNodeWithTag("plugin-row-greeting").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("Hi")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        assertEquals("greeting", compose.activity.lastSettingKey)
        assertEquals("Hi", compose.activity.lastSettingValue)
    }

    @Test
    fun menuTestAndUninstallButtonsReportClicks() {
        compose.onNodeWithTag("plugin-menu-run").performClick()
        compose.onNodeWithTag("plugin-test").performClick()
        compose.onNodeWithTag("plugin-uninstall").performClick()
        compose.waitForIdle()

        assertTrue(compose.activity.menuClicks == 1)
        assertTrue(compose.activity.testClicks == 1)
        assertTrue(compose.activity.uninstallClicks == 1)
    }
}
