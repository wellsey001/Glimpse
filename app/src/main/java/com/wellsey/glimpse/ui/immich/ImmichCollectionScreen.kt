package com.wellsey.glimpse.ui.immich

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ui.GalleryViewModel
import com.wellsey.glimpse.ui.immich.ImmichViewModel.Source

/**
 * One set of server photos: an album, a person, a place, a memory or search results.
 * With [search] true it starts with a search box (smart search: "dog on the beach").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImmichCollectionScreen(
    gallery: GalleryViewModel,
    vm: ImmichViewModel,
    onBack: () -> Unit,
    onOpenViewer: () -> Unit,
    search: Boolean = false,
) {
    val state by vm.collection.collectAsStateWithLifecycle()
    val favourites by vm.favourites.collectAsStateWithLifecycle()
    val columns by gallery.settings.columns.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var picking by remember { mutableStateOf<String?>(null) } // "add" or "move"
    var deleting by remember { mutableStateOf(false) }
    var query by rememberSaveable {
        mutableStateOf(if (search) (vm.collection.value?.source as? Source.Search)?.query.orEmpty() else "")
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(search) {
        if (search && (state?.source as? Source.Search) == null) vm.openCollection(Source.Search(""))
        if (search && query.isBlank()) runCatching { focus.requestFocus() }
    }
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    val c = state
    val items = c?.items.orEmpty()
    val chosen = remember(selected, items) { items.filter { it.id in selected } }
    val inAlbum = c?.source as? Source.Album

    if (deleting) {
        DeleteDialog(chosen.size, onDismiss = { deleting = false }) { vm.delete(chosen) { selected = emptySet() } }
    }

    picking?.let { mode ->
        AlbumPickerDialog(
            vm = vm,
            title = if (mode == "move") "Move to album" else "Add to album",
            exclude = inAlbum?.id,
            onDismiss = { picking = null },
            onPick = { album ->
                picking = null
                if (mode == "move") vm.moveToAlbum(album, chosen) { selected = emptySet() }
                else vm.addToAlbum(album, chosen) { selected = emptySet() }
            },
            onCreate = { name ->
                picking = null
                vm.createAlbum(name, chosen) {
                    if (mode == "move") vm.removeFromAlbum(chosen)
                    selected = emptySet()
                }
            },
        )
    }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                SelectionBar(selected.size, onClear = { selected = emptySet() }) {
                    IconButton(onClick = { vm.toggleFavourite(chosen) }) { Icon(Icons.Filled.Favorite, "Favourite") }
                    IconButton(onClick = { picking = "add" }) { Icon(Icons.Outlined.LibraryAdd, "Add to album") }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete") }
                    if (inAlbum != null) {
                        IconButton(onClick = { picking = "move" }) { Icon(Icons.Outlined.DriveFileMove, "Move to album") }
                        IconButton(onClick = { vm.removeFromAlbum(chosen) { selected = emptySet() } }) {
                            Icon(Icons.Outlined.RemoveCircleOutline, "Remove from album")
                        }
                    }
                }
            } else if (search) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    title = {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search your Immich library") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                keyboard?.hide()
                                if (query.isNotBlank()) vm.search(query)
                            }),
                            trailingIcon = {
                                if (query.isNotEmpty()) IconButton(onClick = { query = ""; runCatching { focus.requestFocus() } }) {
                                    Icon(Icons.Filled.Close, "Clear")
                                }
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    },
                )
            } else {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    title = {
                        Column {
                            Text(c?.source?.title.orEmpty())
                            if (items.isNotEmpty()) {
                                Text(
                                    "${items.size}${if (c?.next != null) "+" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                c == null -> Unit
                items.isEmpty() && c.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                items.isEmpty() && c.error != null -> Message(
                    icon = { Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error) },
                    title = "Couldn't load these",
                    body = c.error,
                    button = "Try again",
                    onClick = { vm.openCollection(c.source) },
                )
                items.isEmpty() && c.source is Source.Search && (c.source as Source.Search).query.isBlank() -> Message(
                    icon = { Icon(Icons.Outlined.ImageSearch, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
                    title = "Search by what's in the photo",
                    body = "Try \"sunset at the beach\", \"birthday cake\" or \"dog in the snow\". Uses your Immich server's smart search.",
                )
                items.isEmpty() -> Message(
                    icon = { Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
                    title = "Nothing here",
                    body = if (c.source is Source.Search) "No matches. Try describing it differently." else "No photos or videos.",
                )
                else -> {
                    ImmichGrid(
                        items = items,
                        favourites = favourites,
                        selected = selected,
                        onSelectedChange = { selected = it },
                        onOpen = { i -> vm.openCollectionViewer(i); onOpenViewer() },
                        columns = columns,
                        onColumnsChange = gallery.settings::setColumns,
                        // Search results are ranked by match, not date
                        grouped = c.source !is Source.Search,
                        onNearEnd = { vm.loadCollection() },
                    )
                    if (c.loading) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
            }
        }
    }
}
