package com.ayurust.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Placeholder list shown while the first page of dialogs loads. Mirrors the
 * real 72dp row (avatar, title, preview, timestamp, unread dot) so the list
 * does not jump when data arrives.
 */
@Composable
fun ChatListSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 9,
) {
    Column(modifier.fillMaxSize()) {
        repeat(rows) {
            ChatRowSkeleton()
        }
    }
}

/** A single skeleton row matching the dimensions of the real chat row. */
@Composable
fun ChatRowSkeleton(modifier: Modifier = Modifier) {
    val shapeColor = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(54.dp)
                .background(shapeColor, CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(
                Modifier
                    .fillMaxWidth(0.42f)
                    .height(13.dp)
                    .background(shapeColor, RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.height(9.dp))
            Box(
                Modifier
                    .fillMaxWidth(0.72f)
                    .height(11.dp)
                    .background(shapeColor, RoundedCornerShape(6.dp)),
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(horizontalAlignment = Alignment.End) {
            Box(
                Modifier
                    .width(32.dp)
                    .height(10.dp)
                    .background(shapeColor, RoundedCornerShape(5.dp)),
            )
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .size(18.dp)
                    .background(shapeColor, CircleShape),
            )
        }
    }
}
