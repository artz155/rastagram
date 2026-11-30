package com.ayurust.feature.chats.media

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayurust.ui.strings.LocalUiStrings

/**
 * One item of the emoji panel.
 *
 * Unicode emoji leave [documentId] null. Telegram custom emoji additionally
 * carry the document id and a cached preview path; the host decides how to put
 * such an item into the draft, because a custom emoji is a message entity and
 * not a plain character.
 */
data class AnimatedEmojiItem(
    val emoji: String,
    val keywords: String = "",
    val documentId: Long? = null,
    val previewPath: String? = null,
) {
    val isCustom: Boolean get() = documentId != null
}

private data class EmojiCategory(
    val symbol: String,
    val label: String,
    val items: List<AnimatedEmojiItem>,
)

/**
 * Compact emoji picker with categories and search.
 *
 * Strings stay on the existing UiStrings surface: only [LocalUiStrings.emojiRecent]
 * is referenced; category labels are neutral symbols and the search field uses
 * a magnifier icon instead of inventing a new string key. A dedicated search
 * hint key (`emojiSearch`) is listed in the report for a later UiStrings pass.
 */
@Composable
fun AnimatedEmojiPicker(
    onPick: (AnimatedEmojiItem) -> Unit,
    modifier: Modifier = Modifier,
    recent: List<String> = emptyList(),
    customEmojis: List<AnimatedEmojiItem> = emptyList(),
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current

    val categories = remember(customEmojis) {
        buildList {
            if (customEmojis.isNotEmpty()) {
                add(EmojiCategory("⭐", "custom", customEmojis))
            }
            EmojiCatalog.categories.forEach { add(it) }
        }
    }
    val selected = categories.getOrNull(category.coerceIn(0, categories.lastIndex.coerceAtLeast(0)))
    val visible = remember(query, selected, categories) {
        if (query.isBlank()) {
            selected?.items.orEmpty()
        } else {
            categories
                .flatMap { it.items }
                .distinctBy { it.documentId ?: it.emoji }
                .filter { item ->
                    item.emoji.contains(query, ignoreCase = true) ||
                        item.keywords.contains(query, ignoreCase = true)
                }
        }
    }

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            Icons.Filled.Clear,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp),
        )
        if (query.isBlank() && recent.isNotEmpty()) {
            Text(
                text = LocalUiStrings.current.emojiRecent,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp),
            )
            LazyRow(
                modifier = Modifier.fillMaxWidth().height(34.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(recent, key = { it }) { emoji ->
                    Text(
                        text = emoji,
                        fontSize = 20.sp,
                        modifier = Modifier
                            .clickable {
                                onPick(AnimatedEmojiItem(emoji = emoji, keywords = emoji))
                            }
                            .padding(4.dp)
                            .clearAndSetSemantics { contentDescription = emoji },
                    )
                }
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().height(36.dp),
            contentPadding = PaddingValues(horizontal = 4.dp),
        ) {
            items(categories, key = { it.label }) { entry ->
                val index = categories.indexOf(entry)
                TextButton(onClick = { category = index }) {
                    Text(
                        text = entry.symbol,
                        fontSize = 18.sp,
                        color = if (index == category) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        if (visible.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = query,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(8),
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                gridItems(visible, key = { it.documentId?.toString() ?: it.emoji }) { item ->
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clickable { onPick(item) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val preview = item.previewPath
                        if (preview != null && item.isCustom) {
                            AnimatedMediaImage(
                                path = preview,
                                contentDescription = item.emoji,
                                modifier = Modifier.fillMaxSize().padding(4.dp),
                                requiresAlpha = true,
                            ) { fallbackModifier ->
                                Text(
                                    text = item.emoji,
                                    fontSize = 22.sp,
                                    modifier = fallbackModifier,
                                )
                            }
                        } else {
                            Text(
                                text = item.emoji,
                                fontSize = 22.sp,
                                modifier = Modifier.clearAndSetSemantics {
                                    contentDescription = item.emoji
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Small built-in catalog. It is intentionally independent from the private list
 * in `ChatScreen.kt` so the panel can be reused from the sticker panel without
 * changing that file; keywords power the local search.
 */
private object EmojiCatalog {
    val categories: List<EmojiCategory> = listOf(
        category(
            symbol = "😀",
            label = "smileys",
            words = "grin smile happy joy laugh wink blush love kiss cool think sad cry angry",
            emoji = "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 " +
                "😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 " +
                "🥺 😢 😭 😤 😠 😡 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 " +
                "😶 😐 😑 😬 🙄 😯 😦 😧 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴 🤢 🤮 🤧 " +
                "😷 🤒 🤕 🤑 🤠 😈 👿 👻 💀 👽 🤖 💩",
        ),
        category(
            symbol = "🐻",
            label = "animals",
            words = "bear cat dog mouse hamster rabbit fox panda koala tiger lion cow pig frog monkey " +
                "chicken penguin bird whale fish dolphin bug butterfly snake horse unicorn",
            emoji = "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 " +
                "🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 🦄 🐝 🐛 🦋 🐌 🐞 🐢 🐍 🦎 🐙 🦑 " +
                "🦀 🐠 🐟 🐬 🐳 🐋 🦈 🐊 🐅 🐆 🦓 🦍 🐘 🦒 🐄 🐑 🐐 🦌 🐕 🐈",
        ),
        category(
            symbol = "🍔",
            label = "food",
            words = "apple pear orange lemon banana watermelon grape strawberry melon cherry peach " +
                "pizza burger fries hotdog taco burrito bread cheese egg coffee tea beer wine cake",
            emoji = "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🥦 🥕 " +
                "🌽 🌶 🥒 🥬 🍄 🥜 🍞 🥐 🥖 🧀 🥚 🍳 🥞 🧇 🍔 🍟 🍕 🌭 🥪 🌮 " +
                "🌯 🥗 🍿 🧂 🍦 🍩 🍪 🎂 🍰 🧁 🍫 🍬 🍭 ☕ 🍵 🍺 🍻 🥂 🍷 🥃",
        ),
        category(
            symbol = "⚽",
            label = "activity",
            words = "soccer basketball football baseball tennis volleyball rugby golf bicycle trophy " +
                "medal game dice puzzle music guitar piano dance art",
            emoji = "⚽ 🏀 🏈 ⚾ 🎾 🏐 🏉 🎱 🏓 🏸 🥊 🥋 🎯 🎳 🏂 🏆 🏅 🎮 🕹 🎲 " +
                "🧩 🎨 🎤 🎧 🎼 🎹 🥁 🎷 🎺 🎸 🎻 🩰 🎬 🏋 🤸 🤺 🤾 🏌 🏇 ⛷",
        ),
        category(
            symbol = "🚗",
            label = "travel",
            words = "car taxi bus train plane rocket ship bicycle scooter house building city mountain " +
                "beach island sun moon star fire water",
            emoji = "🚗 🚕 🚙 🚌 🚎 🏎 🚓 🚑 🚒 🚐 🚚 🚛 🚜 🛴 🚲 🛵 🏍 🚨 🚔 🚍 " +
                "🚆 🚇 🚊 🚉 ✈️ 🚀 🛸 🚁 ⛵ 🚤 🛳 🏠 🏡 🏢 🏥 🏦 🏨 🏰 🗼 🗽 " +
                "🏔 ⛰ 🌋 🏕 🏖 🏝 🌅 🌄 🌈 ☀️ 🌙 ⭐ 🌟 🔥 💧 🌊",
        ),
        category(
            symbol = "💡",
            label = "objects",
            words = "phone laptop computer keyboard camera tv light bulb book pencil pen scissors key " +
                "lock hammer wrench gear battery clock money gift balloon",
            emoji = "📱 💻 ⌨️ 🖥 🖨 🖱 💾 💿 📷 📹 🎥 📺 📻 ⏰ ⌚ 💡 🔦 📚 📖 📝 " +
                "✏️ 🖊 🖋 ✒️ 📐 📏 ✂️ 🔑 🔒 🔨 🛠 ⚙️ 🧲 💣 🔋 🔌 💰 💳 🎁 🎈 " +
                "🎉 🎊 🎀 🧸 🪁 🛒 🧹 🧺",
        ),
        category(
            symbol = "❤️",
            label = "symbols",
            words = "heart love peace check cross warning question exclamation star sparkle fire hundred",
            emoji = "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟 ☮️ " +
                "✝️ ☪️ 🕉 ☸️ ✡️ 🔯 🕎 ☯️ ☦️ 🛐 ⛎ ♈️ ♉️ ♊️ ♋️ ♌️ ♍️ ♎️ ♏️ ♐️ " +
                "♑️ ♒️ ♓️ ✅ ☑️ ✔️ ❌ ❎ ➕ ➖ ➗ ✖️ 💯 🔥 ⚡ ✨ ⭐ 🌟 ❗ ❓ ❔ ❕",
        ),
    )

    private fun category(symbol: String, label: String, words: String, emoji: String) =
        EmojiCategory(
            symbol = symbol,
            label = label,
            items = emoji.split(' ')
                .filter { it.isNotBlank() }
                .distinct()
                .map { AnimatedEmojiItem(emoji = it, keywords = "$words $label") },
        )
}
