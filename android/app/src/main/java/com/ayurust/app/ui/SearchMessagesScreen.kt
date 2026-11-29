package com.ayurust.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.data.model.ChatKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchMessagesScreen(
    container: AppContainer,
    initialQuery: String,
    onBack: () -> Unit,
    onOpenChat: (Long, String) -> Unit,
) {
    val factory = remember(initialQuery) {
        SearchViewModel.Factory(
            container.messageRepository,
            container.telegramRepository,
            container.chatRepository,
            initialQuery,
        )
    }
    val viewModel: SearchViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        key = "search-$initialQuery",
        factory = factory,
    )
    val state by viewModel.state.collectAsState()
    val chatList by container.chatRepository.state.collectAsState()
    var filter by rememberSaveable(stateSaver = SearchFilterSaver) {
        mutableStateOf(SearchFilter())
    }
    val formatter = remember {
        DateTimeFormatter.ofPattern("d MMM, HH:mm")
            .withZone(ZoneId.systemDefault())
    }
    val strings = LocalUiStrings.current

    val now = remember(state.results, filter) { System.currentTimeMillis() / 1000L }
    val results = remember(state.results, filter, now) { apply(state.results, filter, now) }
    val senders = remember(state.results) { searchSenders(state.results) }
    val chatKinds = remember(chatList.chats) { chatList.chats.associate { it.id to it.kind } }
    val showSender = remember(state.results, chatKinds) {
        shouldOfferSenderFilter(state.results) { chatId -> chatKinds[chatId] == ChatKind.GROUP }
    }
    val queryActive = state.query.trim().length >= 2

    // A sender picked for the previous query may not write in the new results.
    LaunchedEffect(senders, filter.senderId) {
        val selected = filter.senderId
        if (selected != null && senders.isNotEmpty() && senders.none { it.id == selected }) {
            filter = filter.copy(senderId = null)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.searchMessages) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::updateQuery,
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text(strings.searchPlaceholder) },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            SearchFilterPanel(
                filter = filter,
                senders = senders,
                showSender = showSender,
                onFilterChange = { filter = it },
                onReset = { filter = SearchFilter() },
                strings = strings,
            )
            if (state.loading) {
                CircularProgressIndicator(modifier = Modifier.padding(16.dp))
            }
            state.error?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (!state.loading && queryActive) {
                Text(
                    String.format(strings.searchResultCount, results.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            if (!state.loading && queryActive && results.isEmpty()) {
                Text(
                    if (state.results.isEmpty()) {
                        strings.noLocalMatches
                    } else {
                        strings.searchNoFilteredResults
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(results, key = { "${it.hit.chatId}:${it.hit.messageId}" }) { item ->
                    val hit = item.hit
                    Card(
                        Modifier.fillMaxWidth().clickable {
                            onOpenChat(hit.chatId, hit.chatTitle)
                        },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row {
                                Text(
                                    hit.chatTitle,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    formatter.format(Instant.ofEpochSecond(hit.sentAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                (if (hit.outgoing) strings.youPrefix else "") + hit.preview,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Keeps the chips selected across a rotation (and process death). */
private val SearchFilterSaver = listSaver<SearchFilter, Any>(
    save = { filter ->
        listOf(
            filter.media.name,
            filter.senderId ?: -1L,
            filter.period.name,
            filter.direction.name,
            filter.query,
        )
    },
    restore = { saved ->
        SearchFilter(
            media = enumValue(saved[0] as String, SearchMediaFilter.ALL),
            senderId = (saved[1] as Long).takeIf { it > 0L },
            period = enumValue(saved[2] as String, SearchPeriod.ANY),
            direction = enumValue(saved[3] as String, SearchDirection.ALL),
            query = saved[4] as String,
        )
    },
)

private inline fun <reified T : Enum<T>> enumValue(name: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback
