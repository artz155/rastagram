package com.ayurust.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.ayurust.data.model.StickerItem
import com.ayurust.data.model.StickerPreview
import com.ayurust.feature.chats.StickerSetsScreen
import com.ayurust.feature.chats.StickerSetsUiState
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme

/**
 * Debug-only sticker-set manager wired to a fake link loader, so the
 * "Open by link" flow and the preview screen can be driven offline.
 */
class StickerLinkHarnessActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AyuTheme(darkTheme = false) {
                ProvideUiStrings(language = "en") {
                    StickerSetsScreen(
                        state = StickerSetsUiState(),
                        onBack = {},
                        onRetry = {},
                        onUninstall = {},
                        onMove = { _, _ -> },
                        linkPreviewLoader = { name ->
                            if (name == "cats") {
                                Result.success(
                                    StickerPreview(
                                        id = 77u,
                                        accessHash = 1L,
                                        title = "Cats",
                                        shortName = "cats",
                                        setType = "regular",
                                        count = 2,
                                        archived = false,
                                        stickers = listOf(
                                            StickerItem(1L, 1L, "\uD83D\uDE00", "image/webp", 512, 512),
                                            StickerItem(2L, 1L, "\uD83D\uDE01", "image/webp", 512, 512),
                                        ),
                                    ),
                                )
                            } else {
                                Result.failure(IllegalStateException("not found"))
                            }
                        },
                    )
                }
            }
        }
    }
}
