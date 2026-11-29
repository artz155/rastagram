package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.data.model.ChatStats
import com.ayurust.data.model.PostInteractions
import com.ayurust.data.model.StatValue
import com.ayurust.data.model.TopAdmin
import com.ayurust.data.model.TopInviter
import com.ayurust.data.model.TopPoster
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings
import kotlinx.coroutines.CancellationException

private const val MIDDLE_DOT = " \u00B7 "

/**
 * Statistics of a channel or megagroup.
 *
 * The report is loaded once per [ChatStatsScreen] entry; retry re-runs the
 * loader without leaving the screen. Everything is rendered by a single
 * [LazyColumn] so lists do not nest.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatStatsScreen(
    chatTitle: String,
    onBack: () -> Unit,
    onOpenMessage: (Long) -> Unit,
    loadStats: suspend () -> Result<ChatStats>,
) {
    val strings = LocalUiStrings.current
    var reload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var stats by remember { mutableStateOf<ChatStats?>(null) }

    LaunchedEffect(reload) {
        loading = true
        error = null
        val result = try {
            loadStats()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
        stats = result.getOrNull()
        error = if (result.isFailure) {
            result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: ""
        } else {
            null
        }
        loading = false
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(strings.chatStats)
                        if (chatTitle.isNotBlank()) {
                            Text(
                                text = chatTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                        )
                    }
                },
            )
        },
    ) { padding ->
        val body = Modifier.fillMaxSize().padding(padding)
        when {
            loading && stats == null -> LoadingBox(body)
            error != null && stats == null -> ErrorBox(body, error.orEmpty(), strings) {
                reload += 1
            }
            stats == null -> EmptyBox(body, strings)
            else -> StatsContent(
                modifier = body,
                stats = stats!!,
                strings = strings,
                onOpenMessage = onOpenMessage,
            )
        }
    }
}

@Composable
private fun StatsContent(
    modifier: Modifier,
    stats: ChatStats,
    strings: UiStrings,
    onOpenMessage: (Long) -> Unit,
) {
    val cards = metricCards(stats, strings)
    val notifications = stats.enabledNotificationsPercent
    val hasData = cards.isNotEmpty() ||
        notifications != null ||
        stats.recentPosts.isNotEmpty() ||
        stats.topPosters.isNotEmpty() ||
        stats.topAdmins.isNotEmpty() ||
        stats.topInviters.isNotEmpty()

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (stats.periodMinDate > 0L || stats.periodMaxDate > 0L) {
            item(key = "period") {
                Column {
                    TelegramSectionHeader(strings.chatStatsPeriod)
                    Text(
                        text = ChatStatsLogic.periodLabel(
                            stats.periodMinDate,
                            stats.periodMaxDate,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        if (!hasData) {
            item(key = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Filled.BarChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.chatStatsNoData,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            if (cards.isNotEmpty()) {
                item(key = "cards-gap") { TelegramSectionGap() }
                cards.chunked(2).forEachIndexed { index, row ->
                    item(key = "card-row-$index") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { (title, value) ->
                                StatCard(title, value, Modifier.weight(1f))
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (notifications != null) {
                item(key = "notifications") {
                    NotificationCard(
                        title = strings.chatStatsNotifications,
                        percent = notifications,
                    )
                }
            }

            if (stats.recentPosts.isNotEmpty()) {
                item(key = "recent-header") {
                    Column {
                        TelegramSectionGap()
                        TelegramSectionHeader(strings.chatStatsRecentPosts)
                    }
                }
                itemsIndexed(
                    items = stats.recentPosts,
                    key = { _, post -> "post-${post.messageId}" },
                ) { index, post ->
                    PostRow(
                        post = post,
                        strings = strings,
                        divider = index != stats.recentPosts.lastIndex,
                        onOpenMessage = onOpenMessage,
                    )
                }
            }

            if (stats.topPosters.isNotEmpty()) {
                item(key = "posters-header") {
                    Column {
                        TelegramSectionGap()
                        TelegramSectionHeader(strings.chatStatsTopPosters)
                    }
                }
                itemsIndexed(
                    items = stats.topPosters,
                    key = { _, poster -> "poster-${poster.userId}" },
                ) { index, poster ->
                    PosterRow(
                        poster = poster,
                        strings = strings,
                        divider = index != stats.topPosters.lastIndex,
                    )
                }
            }

            if (stats.topAdmins.isNotEmpty()) {
                item(key = "admins-header") {
                    Column {
                        TelegramSectionGap()
                        TelegramSectionHeader(strings.chatStatsTopAdmins)
                    }
                }
                itemsIndexed(
                    items = stats.topAdmins,
                    key = { _, admin -> "admin-${admin.userId}" },
                ) { index, admin ->
                    AdminRow(
                        admin = admin,
                        strings = strings,
                        divider = index != stats.topAdmins.lastIndex,
                    )
                }
            }

            if (stats.topInviters.isNotEmpty()) {
                item(key = "inviters-header") {
                    Column {
                        TelegramSectionGap()
                        TelegramSectionHeader(strings.chatStatsTopInviters)
                    }
                }
                itemsIndexed(
                    items = stats.topInviters,
                    key = { _, inviter -> "inviter-${inviter.userId}" },
                ) { index, inviter ->
                    InviterRow(
                        inviter = inviter,
                        strings = strings,
                        divider = index != stats.topInviters.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatCard(title: String, value: StatValue, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = ChatStatsLogic.formatCount(value.current),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = ChatStatsLogic.statSubtitle(value),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NotificationCard(title: String, percent: Double) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = ChatStatsLogic.formatPercent(percent),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PostRow(
    post: PostInteractions,
    strings: UiStrings,
    divider: Boolean,
    onOpenMessage: (Long) -> Unit,
) {
    TelegramSettingsRow(
        title = "#${post.messageId}",
        subtitle = strings.chatStatsViews + " " +
            ChatStatsLogic.formatCount(post.views.toDouble()) + MIDDLE_DOT +
            strings.chatStatsShares + " " +
            ChatStatsLogic.formatCount(post.shares.toDouble()) + MIDDLE_DOT +
            strings.chatStatsReactions + " " +
            ChatStatsLogic.formatCount(post.reactions.toDouble()),
        divider = divider,
        onClick = { onOpenMessage(post.messageId) },
    )
}

@Composable
private fun PosterRow(poster: TopPoster, strings: UiStrings, divider: Boolean) {
    TelegramSettingsRow(
        title = accountName(poster.name, poster.userId),
        subtitle = strings.chatStatsMessagesCount.format(poster.messages) + MIDDLE_DOT +
            strings.chatStatsAvgChars.format(poster.avgChars),
        divider = divider,
    )
}

@Composable
private fun AdminRow(admin: TopAdmin, strings: UiStrings, divider: Boolean) {
    TelegramSettingsRow(
        title = accountName(admin.name, admin.userId),
        subtitle = listOf(
            "${strings.chatStatsDeleted}: ${admin.deleted}",
            "${strings.chatStatsKicked}: ${admin.kicked}",
            "${strings.chatStatsBanned}: ${admin.banned}",
        ).joinToString(MIDDLE_DOT),
        divider = divider,
    )
}

@Composable
private fun InviterRow(inviter: TopInviter, strings: UiStrings, divider: Boolean) {
    TelegramSettingsRow(
        title = accountName(inviter.name, inviter.userId),
        subtitle = "${strings.chatStatsInvited}: ${inviter.invited}",
        divider = divider,
    )
}

private fun accountName(name: String, userId: Long): String =
    name.ifBlank { userId.toString() }

private fun metricCards(
    stats: ChatStats,
    strings: UiStrings,
): List<Pair<String, StatValue>> = if (stats.broadcast) {
    listOfNotNull(
        stats.followers?.let { strings.chatStatsFollowers to it },
        stats.viewsPerPost?.let { strings.chatStatsViewsPerPost to it },
        stats.sharesPerPost?.let { strings.chatStatsSharesPerPost to it },
        stats.reactionsPerPost?.let { strings.chatStatsReactionsPerPost to it },
    )
} else {
    listOfNotNull(
        stats.members?.let { strings.chatStatsMembers to it },
        stats.messages?.let { strings.chatStatsMessages to it },
        stats.viewers?.let { strings.chatStatsViewers to it },
        stats.posters?.let { strings.chatStatsPosters to it },
    )
}

@Composable
private fun LoadingBox(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun ErrorBox(
    modifier: Modifier,
    detail: String,
    strings: UiStrings,
    onRetry: () -> Unit,
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = strings.chatStatsError,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRetry) {
            Text(strings.chatStatsRetry)
        }
    }
}

@Composable
private fun EmptyBox(modifier: Modifier, strings: UiStrings) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.BarChart,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = strings.chatStatsNoData,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
