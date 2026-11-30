package com.ayurust.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import com.ayurust.app.account.AccountSlots
import com.ayurust.app.fonts.loadFontFamily
import com.ayurust.app.update.UpdateScheduler
import com.ayurust.ui.theme.AyuTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : androidx.fragment.app.FragmentActivity() {

    private var openChatId by mutableLongStateOf(0L)
    private var openChatTitle by mutableStateOf("")
    private var openNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        DisplayRefresh.requestHighest(this)
        UpdateScheduler.schedule(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        consumeNotificationIntent(intent)
        val container = (application as AyuApplication).containerFor(
            AccountSlots(this).activeSlot,
        )
        setContent {
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val darkTheme = container.appearance.isDark(systemDark)
            val fontPath = if (container.appearance.useSystemFonts) {
                null
            } else {
                container.appearance.customFontPath
            }
            // Reading the file happens off the main thread and only when the
            // path or the stored copy changes; a broken font quietly falls back
            // to the system one. The producer assigns `value`; the checker
            // misfires under K2 UAST resolution (b/349411310).
            @Suppress("ProduceStateDoesNotAssignValue")
            val fontFamily by produceState<FontFamily?>(
                initialValue = null,
                key1 = fontPath,
                key2 = container.appearance.customFontVersion,
            ) {
                value = fontPath?.let { path ->
                    withContext(Dispatchers.IO) { loadFontFamily(path) }
                }
            }
            AyuTheme(
                darkTheme = darkTheme,
                textScale = container.appearance.textScale,
                accent = container.appearance.accent,
                importedTheme = container.appearance.importedTheme?.let { imported ->
                    com.ayurust.ui.theme.telegramThemePalette(imported.theme)
                },
                fontFamily = fontFamily,
            ) {
                com.ayurust.app.ui.ProvideUiStrings(
                    language = container.language.language.collectAsState().value,
                ) {
                    if (container.appLock.locked) {
                        com.ayurust.app.ui.LockScreen(
                            lock = container.appLock,
                            onUnlocked = {},
                            onBiometricUnlock = if (canUseBiometrics()) {
                                { promptBiometric(container) }
                            } else {
                                null
                            },
                        )
                    } else {
                        AyuApp(
                            container = container,
                            initialChatId = openChatId,
                            initialChatTitle = openChatTitle,
                            openNonce = openNonce,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNotificationIntent(intent)
    }

    private fun canUseBiometrics(): Boolean =
        androidx.biometric.BiometricManager.from(this).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK,
        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS

    private fun promptBiometric(container: AppContainer) {
        val token = container.generation
        val executor = androidx.core.content.ContextCompat.getMainExecutor(this)
        val prompt = androidx.biometric.BiometricPrompt(
            this,
            executor,
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: androidx.biometric.BiometricPrompt.AuthenticationResult,
                ) {
                    // The account may have been switched while the prompt was
                    // open; never unlock the replacement container's gate.
                    if (container.isCurrent(token)) container.appLock.unlock()
                }
            },
        )
        prompt.authenticate(
            androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock AyuRust")
                .setSubtitle("Confirm your fingerprint")
                .setNegativeButtonText("Use PIN")
                .setAllowedAuthenticators(
                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK,
                )
                .build(),
        )
    }

    private fun consumeNotificationIntent(intent: Intent?) {
        val chatId = intent?.getLongExtra(UpdateService.EXTRA_CHAT_ID, 0L) ?: 0L
        if (chatId == 0L) return
        openChatId = chatId
        // Never trust a title supplied by an external intent; the real title is
        // resolved from the local chat repository in AyuApp.
        openChatTitle = ""
        openNonce += 1
        intent?.removeExtra(UpdateService.EXTRA_CHAT_ID)
        intent?.removeExtra(UpdateService.EXTRA_CHAT_TITLE)
    }
}
