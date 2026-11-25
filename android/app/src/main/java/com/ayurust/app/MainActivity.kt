package com.ayurust.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ayurust.ui.theme.AyuTheme

class MainActivity : ComponentActivity() {

    private var openChatId by mutableLongStateOf(0L)
    private var openChatTitle by mutableStateOf("")
    private var openNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        consumeNotificationIntent(intent)
        val container = (application as AyuApplication).container
        setContent {
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val darkTheme = container.appearance.isDark(systemDark)
            AyuTheme(
                darkTheme = darkTheme,
                textScale = container.appearance.textScale,
            ) {
                com.ayurust.app.ui.ProvideUiStrings {
                    if (container.appLock.locked) {
                        com.ayurust.app.ui.LockScreen(
                            lock = container.appLock,
                            onUnlocked = {},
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

    private fun consumeNotificationIntent(intent: Intent?) {
        val chatId = intent?.getLongExtra(UpdateService.EXTRA_CHAT_ID, 0L) ?: 0L
        if (chatId == 0L) return
        openChatId = chatId
        openChatTitle = intent?.getStringExtra(UpdateService.EXTRA_CHAT_TITLE).orEmpty()
        openNonce += 1
        intent?.removeExtra(UpdateService.EXTRA_CHAT_ID)
        intent?.removeExtra(UpdateService.EXTRA_CHAT_TITLE)
    }
}
