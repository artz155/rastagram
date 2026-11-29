package com.ayurust.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ayurust.ui.strings.UiStrings

/**
 * Filter row of the global search screen: message type as chips, then the
 * period, direction and (for groups) sender as drop-down chips.
 */
@Composable
fun SearchFilterPanel(
    filter: SearchFilter,
    senders: List<SearchSender>,
    showSender: Boolean,
    onFilterChange: (SearchFilter) -> Unit,
    onReset: () -> Unit,
    strings: UiStrings,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SearchMediaFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter.media == option,
                    onClick = { onFilterChange(filter.copy(media = option)) },
                    label = { Text(searchMediaLabel(option, strings)) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterMenuChip(
                label = searchPeriodLabel(filter.period, strings),
                highlighted = filter.period != SearchPeriod.ANY,
                options = SearchPeriod.entries,
                selected = filter.period,
                optionLabel = { searchPeriodLabel(it, strings) },
                onSelect = { onFilterChange(filter.copy(period = it)) },
            )
            FilterMenuChip(
                label = searchDirectionLabel(filter.direction, strings),
                highlighted = filter.direction != SearchDirection.ALL,
                options = SearchDirection.entries,
                selected = filter.direction,
                optionLabel = { searchDirectionLabel(it, strings) },
                onSelect = { onFilterChange(filter.copy(direction = it)) },
            )
            if (showSender) {
                FilterMenuChip(
                    label = senderLabel(filter.senderId, senders, strings),
                    highlighted = filter.senderId != null,
                    options = listOf<Long?>(null) + senders.map { it.id },
                    selected = filter.senderId,
                    optionLabel = { senderLabel(it, senders, strings) },
                    onSelect = { onFilterChange(filter.copy(senderId = it)) },
                )
            }
            if (filter.isActive) {
                TextButton(onClick = onReset) { Text(strings.clearFilters) }
            }
        }
    }
}

@Composable
private fun <T> FilterMenuChip(
    label: String,
    highlighted: Boolean,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = highlighted,
            onClick = { expanded = true },
            label = { Text(label) },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    trailingIcon = { if (option == selected) Text("\u2713") },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

private fun senderLabel(
    senderId: Long?,
    senders: List<SearchSender>,
    strings: UiStrings,
): String {
    val sender = senders.firstOrNull { it.id == senderId } ?: return strings.searchAnySender
    return searchSenderLabel(sender, strings)
}
