package com.ayurust.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun TelegramSectionGap() {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(14.dp)
            .background(if (colors.background == colors.surface) colors.surfaceVariant else colors.background),
    )
}

@Composable
internal fun TelegramSectionHeader(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title.uppercase(),
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
            color = MaterialTheme.colorScheme.primary,
        )
        trailing?.invoke()
    }
}

internal enum class TelegramTileTone { Blue, Green, Coral, Red }

/** Flat row whose minimum height still lets translated or scaled text wrap. */
@Composable
internal fun TelegramSettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    tone: TelegramTileTone = TelegramTileTone.Blue,
    enabled: Boolean = true,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    toggleState: Boolean = false,
    onToggle: ((Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val tileColor = when (tone) {
        TelegramTileTone.Blue -> colors.primary
        TelegramTileTone.Green -> colors.secondary
        TelegramTileTone.Coral -> colors.tertiary
        TelegramTileTone.Red -> colors.errorContainer
    }
    val tileContent = when (tone) {
        TelegramTileTone.Blue -> colors.onPrimary
        TelegramTileTone.Green -> colors.onSecondary
        TelegramTileTone.Coral -> colors.onTertiary
        TelegramTileTone.Red -> colors.error
    }
    val titleColor = if (tone == TelegramTileTone.Red) colors.error else colors.onSurface
    val click = when {
        onToggle != null -> Modifier.toggleable(
            value = toggleState,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onToggle,
        )
        onClick != null ->
            Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().then(click)
                .heightIn(min = if (icon == null) 60.dp else 72.dp)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier.padding(end = 26.dp).size(30.dp)
                        .background(tileColor, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = tileContent, modifier = Modifier.size(18.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = titleColor.copy(alpha = if (enabled) 1f else 0.45f),
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (trailing != null) {
                Box(Modifier.padding(start = 12.dp)) { trailing() }
            } else if (onClick != null && enabled) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp).size(22.dp),
                )
            }
        }
        if (divider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (icon == null) 16.dp else 72.dp),
                thickness = 0.5.dp,
            )
        }
    }
}

/** Centered profile canvas shared by account, chat and peer sheets. */
@Composable
internal fun TelegramProfileHeader(
    title: String,
    subtitle: String? = null,
    username: String? = null,
    badge: (@Composable () -> Unit)? = null,
    avatar: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.surface).padding(horizontal = 20.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        avatar()
        Text(
            title,
            modifier = Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.titleLarge,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        username?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.primary, textAlign = TextAlign.Center)
        }
        subtitle?.let {
            Text(
                it,
                modifier = Modifier.padding(top = 3.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        badge?.invoke()
    }
}

@Composable
internal fun TelegramProfileAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    description: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val tint = (if (destructive) colors.error else colors.primary).copy(alpha = if (enabled) 1f else 0.45f)
    Column(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).clickable(
            enabled = enabled,
            role = Role.Button,
            onClickLabel = description,
            onClick = onClick,
        ).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(44.dp).background(tint.copy(alpha = 0.13f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Text(
            label,
            color = tint,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
        )
    }
}
