package com.ayurust.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayurust.app.ui.ProfileInfo
import com.ayurust.app.ui.ProfileMusicCard
import com.ayurust.app.ui.ProfileQuickActions
import com.ayurust.app.music.MusicPlayerState
import com.ayurust.ui.components.AyuBottomBarItem
import com.ayurust.ui.components.AyuFloatingBottomBar
import com.ayurust.ui.components.PixelGlyph
import com.ayurust.app.ui.components.TelegramProfileHeader
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuAccent
import com.ayurust.ui.theme.AyuTheme

/**
 * Debug-only visual harness for the signed-out test emulator: it renders the
 * production profile header/actions and floating navigation with sample data so
 * the design can be checked without a Telegram session. It is not shipped in
 * release builds.
 */
class DesignHarnessActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AyuTheme(darkTheme = true, accent = AyuAccent.RED) {
                ProvideUiStrings("ru") {
                    DesignHarnessScreen()
                }
            }
        }
    }
}

@Composable
private fun DesignHarnessScreen() {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            AyuFloatingBottomBar(
                items = listOf(
                    AyuBottomBarItem(PixelGlyph.CHATS, "Чаты", false, enabled = true) {},
                    AyuBottomBarItem(PixelGlyph.SETTINGS, "Настройки", false, enabled = true) {},
                    AyuBottomBarItem(PixelGlyph.PROFILE, "Профиль", true, enabled = true) {},
                ),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState()),
        ) {
            TelegramProfileHeader(
                title = "Ви",
                username = "@ARTZ155",
                subtitle = "+7 (921) 655-29-40",
            ) {
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "В",
                        color = Color.White,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            ProfileQuickActions(
                onChangePhoto = {},
                onEdit = {},
                onSettings = {},
            )
            ProfileMusicCard(
                state = MusicPlayerState(),
                onOpen = {},
                onToggle = {},
            )
            ProfileInfo(
                phone = "+7 (921) 655-29-40",
                bio = "У меня нет постоянки значит я не изменяю",
                username = "ARTZ155",
            )
        }
    }
}
