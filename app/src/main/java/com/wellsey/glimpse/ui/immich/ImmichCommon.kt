package com.wellsey.glimpse.ui.immich

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.wellsey.glimpse.data.MediaItem
import com.wellsey.glimpse.data.immich.Immich
import com.wellsey.glimpse.ui.components.MediaGrid
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Grid of server photos with long-press selection. Calls [onNearEnd] as you get close to the bottom.
 */
@Composable
fun ImmichGrid(
    items: List<MediaItem>,
    favourites: Set<Long>,
    selected: Set<Long>,
    onSelectedChange: (Set<Long>) -> Unit,
    onOpen: (Int) -> Unit,
    columns: Int,
    onColumnsChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    grouped: Boolean = true,
    onNearEnd: () -> Unit = {},
    header: (LazyGridScope.() -> Unit)? = null,
) {
    LaunchedEffect(state, items.size) {
        snapshotFlow {
            val info = state.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 80
        }.distinctUntilChanged().collect { near -> if (near && items.isNotEmpty()) onNearEnd() }
    }
    MediaGrid(
        items = items,
        columns = columns,
        onColumnsChange = onColumnsChange,
        selected = selected,
        favorites = favourites,
        onClick = { i ->
            if (selected.isEmpty()) onOpen(i)
            else items.getOrNull(i)?.let { onSelectedChange(if (it.id in selected) selected - it.id else selected + it.id) }
        },
        onLongClick = { i ->
            items.getOrNull(i)?.let { onSelectedChange(if (it.id in selected) selected - it.id else selected + it.id) }
        },
        onSelectGroup = { group ->
            val ids = group.map { it.id }
            onSelectedChange(if (ids.all { it in selected }) selected - ids.toSet() else selected + ids)
        },
        grouped = grouped,
        state = state,
        contentPadding = PaddingValues(bottom = 16.dp),
        header = header,
        modifier = modifier,
    )
}

/** Top bar shown while photos are selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(count: Int, onClear: () -> Unit, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    TopAppBar(
        title = { Text("$count selected") },
        navigationIcon = { IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Clear selection") } },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    )
}

/** Pick an album to add (or move) photos to, or make a new one. */
@Composable
fun AlbumPickerDialog(
    vm: ImmichViewModel,
    title: String,
    onDismiss: () -> Unit,
    onPick: (Immich.Album) -> Unit,
    onCreate: (String) -> Unit,
    exclude: String? = null,
) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadAlbums() }

    if (naming) {
        NameDialog(
            title = "New album",
            initial = "",
            confirm = "Create",
            onDismiss = { naming = false },
            onConfirm = { onCreate(it) },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            val list = albums
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { naming = true }.padding(vertical = 10.dp),
                        ) {
                            Box(
                                Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary) }
                            Spacer(Modifier.width(14.dp))
                            Text("New album", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    items(list.filter { it.id != exclude }, key = { it.id }) { album ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(album) }.padding(vertical = 6.dp),
                        ) {
                            AlbumCover(album, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(album.name, style = MaterialTheme.typography.titleSmall)
                                Text("${album.count}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun AlbumCover(album: Immich.Album, modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        val cover = album.coverId
        if (cover != null) {
            AsyncImage(
                model = Immich.thumbnailUrl(cover, big = false),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    placeholder: String = "Name",
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text(placeholder) })
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text); onDismiss() }, enabled = text.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


/** "Move to Immich trash?" confirmation. */
@Composable
fun DeleteDialog(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Delete from Immich?" else "Delete $count items from Immich?") },
        text = {
            Text(
                "They'll move to the trash on your Immich server, where you can restore them for 30 days " +
                    "(or however long your server keeps its trash). Copies on this phone aren't touched."
            )
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
