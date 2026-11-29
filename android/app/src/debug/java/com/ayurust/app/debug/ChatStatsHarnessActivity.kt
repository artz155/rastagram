package com.ayurust.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.ayurust.app.ui.ChatStatsScreen
import com.ayurust.data.model.ChatStats
import com.ayurust.data.model.PostInteractions
import com.ayurust.data.model.StatValue
import com.ayurust.data.model.TopAdmin
import com.ayurust.data.model.TopInviter
import com.ayurust.data.model.TopPoster
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme
import java.time.LocalDate
import java.time.ZoneOffset

/** Debug-only statistics screen backed by a synthetic broadcast report. */
class ChatStatsHarnessActivity : ComponentActivity() {

    @Volatile
    var openedMessageId: Long? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stats = fakeStats()
        setContent {
            AyuTheme(darkTheme = false) {
                ProvideUiStrings(language = "en") {
                    ChatStatsScreen(
                        chatTitle = "Ayu News",
                        onBack = {},
                        onOpenMessage = { messageId -> openedMessageId = messageId },
                        loadStats = { Result.success(stats) },
                    )
                }
            }
        }
    }

    private fun fakeStats(): ChatStats = ChatStats(
        broadcast = true,
        periodMinDate = epoch(2026, 11, 1),
        periodMaxDate = epoch(2026, 11, 30),
        followers = StatValue(current = 12_300.0, previous = 11_000.0, growthPercent = 11.8),
        viewsPerPost = StatValue(current = 2_100.0, previous = 1_800.0, growthPercent = 16.7),
        sharesPerPost = StatValue(current = 84.0, previous = 90.0, growthPercent = -6.7),
        reactionsPerPost = StatValue(current = 640.0, previous = 600.0, growthPercent = 6.7),
        enabledNotificationsPercent = 78.5,
        recentPosts = listOf(
            PostInteractions(messageId = 101, views = 1_980, shares = 84, reactions = 640),
            PostInteractions(messageId = 102, views = 1_640, shares = 52, reactions = 410),
            PostInteractions(messageId = 103, views = 990, shares = 20, reactions = 128),
        ),
        topPosters = listOf(
            TopPoster(userId = 1L, name = "Anna", messages = 128, avgChars = 96),
            TopPoster(userId = 2L, name = "Boris", messages = 84, avgChars = 120),
        ),
        topAdmins = listOf(
            TopAdmin(userId = 1L, name = "Anna", deleted = 3, kicked = 1, banned = 0),
            TopAdmin(userId = 2L, name = "Boris", deleted = 0, kicked = 2, banned = 1),
        ),
        topInviters = listOf(
            TopInviter(userId = 3L, name = "Clara", invited = 14),
            TopInviter(userId = 4L, name = "Dmitri", invited = 9),
        ),
    )

    private fun epoch(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
}
