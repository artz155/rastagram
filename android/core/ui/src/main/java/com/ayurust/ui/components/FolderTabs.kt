package com.ayurust.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.ui.strings.LocalUiStrings

/** How folder tabs render their label: emoji, title, or both. */
enum class FolderTabMode { ICONS, TITLES, ICONS_AND_TITLES }

/** Which unread chats a folder badge counts. */
enum class FolderCounterMode { ALL_UNREAD, UNMUTED_ONLY, HIDDEN }

/**
 * True when this mode draws the folder emoji. A folder without an emoji falls
 * back to its title in every mode, so a tab is never empty.
 */
fun FolderTabMode.rendersIcon(icon: String?): Boolean = icon != null && this != FolderTabMode.TITLES

/**
 * True when this mode draws the folder title. Emoji-only tabs fall back to the
 * title when the folder has no emoji, so the name stays reachable.
 */
fun FolderTabMode.rendersTitle(icon: String?): Boolean = this != FolderTabMode.ICONS || icon == null

/**
 * A single dialog folder shown in the tab strip under the app bar. [selected]
 * marks the active folder; when no folder is selected the "All" tab is active.
 * [icon] is the server-provided emoji, rendered separately so [FolderTabMode]
 * can choose between emoji, title and both.
 */
data class UiFolder(
    val id: Long,
    val title: String,
    val icon: String? = null,
    val unread: Int = 0,
    val selected: Boolean = false,
    val onClick: () -> Unit = {},
)

/**
 * Telegram-style folder tabs: a scrollable strip with the active tab marked,
 * either as a filled chip or, when [underlineSelected] is on, as plain text
 * with a thin themed underline. [tabMode] chooses emoji, titles or both, and
 * [counterMode] (or [showCounters] off) hides the unread badges. Renders
 * nothing when [folders] is empty, so the chat list keeps its normal
 * full-height layout while folders are unused.
 */
@Composable
fun FolderTabs(
    folders: List<UiFolder>,
    modifier: Modifier = Modifier,
    onAllClick: () -> Unit = {},
    showCounters: Boolean = true,
    underlineSelected: Boolean = false,
    tabMode: FolderTabMode = FolderTabMode.TITLES,
    counterMode: FolderCounterMode = FolderCounterMode.ALL_UNREAD,
    showAllChatsTab: Boolean = true,
) {
    if (folders.isEmpty()) return
    val strings = LocalUiStrings.current
    val allSelected = folders.none { it.selected }
    val countersVisible = showCounters && counterMode != FolderCounterMode.HIDDEN
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .then(
                    if (underlineSelected) {
                        Modifier
                    } else {
                        Modifier
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                RoundedCornerShape(50),
                            )
                            .padding(3.dp)
                    },
                )
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showAllChatsTab) {
                FolderChip(
                    title = strings.all,
                    selected = allSelected,
                    unread = 0,
                    showCounter = false,
                    underlined = underlineSelected,
                    tabMode = tabMode,
                    onClick = onAllClick,
                )
            }
            folders.forEach { folder ->
                FolderChip(
                    title = folder.title,
                    icon = folder.icon,
                    selected = folder.selected,
                    unread = folder.unread,
                    showCounter = countersVisible,
                    underlined = underlineSelected,
                    tabMode = tabMode,
                    onClick = folder.onClick,
                )
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
private fun FolderChip(
    title: String,
    selected: Boolean,
    unread: Int,
    showCounter: Boolean,
    underlined: Boolean,
    tabMode: FolderTabMode,
    onClick: () -> Unit,
    icon: String? = null,
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        androidx.compose.ui.graphics.Color.Transparent
    }
    val contentColor = when {
        underlined && selected -> MaterialTheme.colorScheme.primary
        underlined -> MaterialTheme.colorScheme.onSurfaceVariant
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .then(
                if (underlined) {
                    Modifier
                } else {
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(container)
                },
            )
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
            )
            .then(
                if (underlined) {
                    Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                } else {
                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = if (underlined) Modifier.padding(horizontal = 12.dp) else Modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val emoji = icon?.takeIf { tabMode.rendersIcon(it) }
            val showTitle = tabMode.rendersTitle(icon)
            val label = when {
                emoji != null && showTitle -> "$emoji $title"
                emoji != null -> emoji
                else -> title
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (underlined && selected) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Medium
                },
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (emoji != null && !showTitle) {
                    // Emoji-only tab: keep the folder name for screen readers.
                    Modifier.semantics { contentDescription = title }
                } else {
                    Modifier
                },
            )
            if (unread > 0 && showCounter) {
                Spacer(Modifier.width(5.dp))
                FolderUnreadBadge(
                    count = unread,
                    selected = selected && !underlined,
                )
            }
        }
        if (underlined && selected) {
            Box(
                modifier = Modifier
                    .matchParentSize(),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("folder-active-underline"),
                )
            }
        }
    }
}

@Composable
private fun FolderUnreadBadge(count: Int, selected: Boolean) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 18.dp, minHeight = 16.dp)
            .background(color = container, shape = RoundedCornerShape(50))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
        )
    }
}
