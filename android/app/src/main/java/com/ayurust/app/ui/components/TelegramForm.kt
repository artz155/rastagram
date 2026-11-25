package com.ayurust.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** Rounded inset field for sign-in, search and creation screens. */
@Composable
internal fun TelegramField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    search: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        leadingIcon = if (search) {
            { Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant) }
        } else {
            null
        },
        shape = RoundedCornerShape(if (search) 24.dp else 12.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = if (search) colors.surfaceVariant else colors.primaryContainer.copy(alpha = 0.5f),
            unfocusedContainerColor = colors.surfaceVariant,
            disabledContainerColor = colors.surfaceVariant.copy(alpha = 0.6f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
internal fun TelegramPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        content = content,
    )
}

@Composable
internal fun TelegramWizardFooter(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.5.dp)
            content()
        }
    }
}

@Composable
internal fun TelegramWizardTitle(title: String, icon: ImageVector) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(48.dp).background(colors.primaryContainer, CircleShape).padding(12.dp),
            tint = colors.primary,
        )
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
    }
}

/** Decorative paper plane drawn in theme colors without a bundled asset. */
@Composable
internal fun TelegramPlaneLogo() {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(88.dp).background(colors.primary, CircleShape).padding(20.dp)) {
        val w = size.width
        val h = size.height
        val plane = Path().apply {
            moveTo(0.06f * w, 0.45f * h)
            lineTo(0.91f * w, 0.14f * h)
            lineTo(0.76f * w, 0.86f * h)
            lineTo(0.47f * w, 0.64f * h)
            lineTo(0.33f * w, 0.77f * h)
            lineTo(0.34f * w, 0.56f * h)
            close()
        }
        val fold = Path().apply {
            moveTo(0.34f * w, 0.56f * h)
            lineTo(0.79f * w, 0.26f * h)
            lineTo(0.47f * w, 0.64f * h)
            lineTo(0.33f * w, 0.77f * h)
            close()
        }
        drawPath(plane, colors.onPrimary)
        drawPath(fold, colors.primary.copy(alpha = 0.35f))
    }
}
