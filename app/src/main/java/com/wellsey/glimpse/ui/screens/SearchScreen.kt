package com.wellsey.glimpse.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.data.MediaItem
import com.wellsey.glimpse.ui.GalleryViewModel
import com.wellsey.glimpse.util.localDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.format.TextStyle
import java.util.Locale

/**
 * Search by file name, album, month, year, or type. Every word must match, e.g.
 * "camera june 2024", "screenshots", "videos holiday", "favourites 2023".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: GalleryViewModel,
    onOpen: (List<MediaItem>, Int) -> Unit,
    onOpenCollection: (String, List<MediaItem>) -> Unit = { _, _ -> },
    onSmartFeatures: () -> Unit = {},
    onPeople: () -> Unit = {},
) {
    val media by vm.visibleMedia.collectAsStateWithLifecycle()
    val favorites by vm.favorites.ids.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }

    val models by com.wellsey.glimpse.ai.Models.state.collectAsStateWithLifecycle()
    val smart = models[com.wellsey.glimpse.ai.AiFeature.Search] == com.wellsey.glimpse.ai.ModelState.Ready
    val indexVersion by com.wellsey.glimpse.ai.SmartIndex.version.collectAsStateWithLifecycle()
    val indexing by com.wellsey.glimpse.ai.SmartIndex.progress.collectAsStateWithLifecycle()

    val results by produceState(initialValue = emptyList<MediaItem>(), query, media, favorites, smart) {
        if (query.isBlank()) {
            value = emptyList()
        } else {
            delay(250) // wait for typing to pause
            val byName = withContext(Dispatchers.Default) { search(media, favorites, query) }
            value = byName
            // Then add photos that match the description (on-device MobileCLIP).
            if (smart && query.trim().length >= 3) {
                val byId = media.associateBy { it.id }
                val matches = runCatching {
                    com.wellsey.glimpse.ai.SmartIndex.search(query, byId.keys)
                }.getOrDefault(emptyList())
                val seen = byName.mapTo(HashSet()) { it.id }
                value = byName + matches.mapNotNull { byId[it.first] }.filter { seen.add(it.id) }
            }
        }
    }

    // People found on the phone (on-device face grouping).
    val peopleReady = models[com.wellsey.glimpse.ai.AiFeature.People] == com.wellsey.glimpse.ai.ModelState.Ready
    val peopleVersion by com.wellsey.glimpse.ai.People.version.collectAsStateWithLifecycle()
    val people by produceState(initialValue = emptyList<com.wellsey.glimpse.ai.PersonGroup>(), peopleReady, peopleVersion / 50, media) {
        value = if (!peopleReady) emptyList()
        else runCatching { com.wellsey.glimpse.ai.People.groups(media.mapTo(HashSet()) { it.id }) }.getOrDefault(emptyList())
    }

    // Smart categories (food, pets, beaches…) for the empty search screen.
    val categories by produceState(initialValue = emptyList<Pair<String, List<MediaItem>>>(), smart, indexVersion / 200, media) {
        if (!smart) { value = emptyList(); return@produceState }
        val byId = media.associateBy { it.id }
        value = runCatching { com.wellsey.glimpse.ai.SmartIndex.categories() }.getOrDefault(emptyMap())
            .map { (label, ids) -> label to ids.mapNotNull { byId[it] } }
            .filter { it.second.size >= 3 }
            .sortedByDescending { it.second.size }
    }
    val years = remember(media) {
        media.map { localDate(it.dateTaken).year }.distinct().sortedDescending()
    }
    val suggestions = remember(years) {
        listOf("Videos", "Favourites", "Screenshots", "Camera") + years.map { it.toString() }
    }

    Column(Modifier.statusBarsPadding()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search by name, album, month, year…") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(suggestions) { s ->
                AssistChip(onClick = { query = s }, label = { Text(s) })
            }
        }
        when {
            query.isBlank() -> Column(Modifier.verticalScroll(rememberScrollState())) {
                if (people.isNotEmpty()) {
                    androidx.compose.foundation.layout.Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp),
                    ) {
                        Text("People", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = onPeople) { Text("See all") }
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(people.take(15), key = { it.key }) { g ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.size(width = 72.dp, height = 100.dp).clickable { openGroup(g, media, onOpenCollection) },
                            ) {
                                FaceCrop(g.cover, Modifier.size(64.dp))
                                Text(
                                    g.name.ifEmpty { " " },
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
                if (smart && categories.isNotEmpty()) {
                    Text(
                        "Things",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(categories, key = { it.first }) { (label, items) ->
                            CategoryTile(label, items) { onOpenCollection(label, items) }
                        }
                    }
                }
                if (smart && indexing.running) {
                    Text(
                        "Getting photos ready for smart search… ${indexing.done} of ${indexing.total}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                if (!smart) {
                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().padding(12.dp).clickable(onClick = onSmartFeatures),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Search by what's in your photos", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Turn on smart categories and description search — runs on your phone. Tap to set up.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                Text(
                    if (smart) "Describe a photo — \"dog on the beach\" — or try a month, a year, an album name or \"videos\"."
                    else "Try a month like \"June\", a year, an album name, or \"videos\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            results.isEmpty() -> EmptyState("No matches for \"$query\"")
            else -> {
                Text(
                    "${results.size} results",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                CollectionScreen(
                    vm = vm,
                    title = "Results",
                    items = results,
                    onOpen = onOpen,
                    windowInsets = WindowInsets(0.dp),
                    topBarWindowInsets = WindowInsets(0.dp),
                    showTopBarWhenIdle = false,
                )
            }
        }
    }
}

private val monthNames: List<Pair<Int, List<String>>> = (1..12).map { m ->
    val month = java.time.Month.of(m)
    m to listOf(
        month.getDisplayName(TextStyle.FULL, Locale.getDefault()).lowercase(),
        month.getDisplayName(TextStyle.SHORT, Locale.getDefault()).lowercase().trimEnd('.'),
        month.getDisplayName(TextStyle.FULL, Locale.ENGLISH).lowercase(),
        month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).lowercase(),
    ).distinct()
}

private fun search(media: List<MediaItem>, favorites: Set<Long>, query: String): List<MediaItem> {
    val tokens = query.lowercase().split(' ', ',').map { it.trim() }.filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()

    val matchers: List<(MediaItem) -> Boolean> = tokens.map { token ->
        val month = monthNames.firstOrNull { (_, names) -> names.any { it == token } }?.first
        val year = token.toIntOrNull()?.takeIf { it in 1900..2100 }
        val matcher: (MediaItem) -> Boolean = when {
            token in listOf("video", "videos") -> { m -> m.isVideo }
            token in listOf("photo", "photos", "picture", "pictures", "image", "images") -> { m -> !m.isVideo }
            token in listOf("favourite", "favourites", "favorite", "favorites", "fav", "favs") ->
                { m -> m.id in favorites }
            token in listOf("screenshot", "screenshots") ->
                { m -> m.bucketName.contains("screenshot", true) || m.name.contains("screenshot", true) }
            token == "camera" -> { m -> m.relativePath.startsWith("DCIM/Camera", true) }
            month != null -> { m -> localDate(m.dateTaken).monthValue == month }
            year != null -> { m -> localDate(m.dateTaken).year == year }
            else -> { m ->
                m.name.contains(token, true) ||
                    m.bucketName.contains(token, true) ||
                    m.relativePath.contains(token, true)
            }
        }
        matcher
    }
    return media.filter { m -> matchers.all { it(m) } }
}


@Composable
private fun CategoryTile(label: String, items: List<MediaItem>, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 120.dp, height = 140.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
    ) {
        val cover = items.first()
        coil.compose.AsyncImage(
            model = com.wellsey.glimpse.data.MediaThumb(cover.uri, cover.dateModified),
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color(0xAA000000)),
                    startY = 180f,
                ))
        )
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(label, color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleSmall)
            Text("${items.size}", color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
        }
    }
}
