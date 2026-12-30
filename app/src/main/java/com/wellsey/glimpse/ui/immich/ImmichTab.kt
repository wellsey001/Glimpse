package com.wellsey.glimpse.ui.immich

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ui.GalleryViewModel
import com.wellsey.glimpse.ui.components.MediaGrid
import kotlinx.coroutines.flow.distinctUntilChanged

/** The "Immich" tab: everything already on your server, newest first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImmichTab(
    gallery: GalleryViewModel,
    vm: ImmichViewModel,
    onConnect: () -> Unit,
    onOpen: (Int) -> Unit,
    onBackup: () -> Unit = {},
) {
    val backup by com.wellsey.glimpse.data.immich.Backup.status.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val columns by gallery.settings.columns.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()

    LaunchedEffect(account) { vm.start() }

    // Fetch the next page as you get close to the bottom.
    LaunchedEffect(grid, items.size) {
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= info.totalItemsCount - 80
        }.distinctUntilChanged().collect { near -> if (near && items.isNotEmpty()) vm.loadMore() }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Immich")
                        account?.let {
                            Text(
                                it.userName.ifBlank { it.server.substringAfter("://") },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (account != null) {
                        IconButton(onClick = onBackup) {
                            if (backup.running) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else Icon(androidx.compose.material.icons.Icons.Outlined.CloudUpload, "Backup")
                        }
                    }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (account != null) {
                            DropdownMenuItem(text = { Text("Refresh") }, onClick = { menu = false; vm.refresh() })
                        }
                        DropdownMenuItem(text = { Text("Backup") }, onClick = { menu = false; onBackup() })
                        DropdownMenuItem(text = { Text("Server settings") }, onClick = { menu = false; onConnect() })
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                account == null -> Message(
                    icon = { Icon(Icons.Outlined.Cloud, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
                    title = "Connect to Immich",
                    body = "See the photos and videos on your Immich server alongside the ones on your phone.",
                    button = "Connect",
                    onClick = onConnect,
                )
                items.isEmpty() && error != null -> Message(
                    icon = { Icon(Icons.Outlined.CloudOff, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error) },
                    title = "Can't load Immich",
                    body = error!!,
                    button = "Try again",
                    onClick = vm::refresh,
                    secondary = "Server settings" to onConnect,
                )
                items.isEmpty() && (loading || !vm.endReached) -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                items.isEmpty() -> Message(
                    icon = { Icon(Icons.Outlined.Cloud, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
                    title = "Nothing here yet",
                    body = "Your Immich timeline is empty.",
                    button = "Refresh",
                    onClick = vm::refresh,
                )
                else -> {
                    MediaGrid(
                        items = items,
                        columns = columns,
                        onColumnsChange = gallery.settings::setColumns,
                        selected = emptySet(),
                        favorites = emptySet(),
                        onClick = onOpen,
                        onLongClick = onOpen,
                        onSelectGroup = {},
                        state = grid,
                        contentPadding = PaddingValues(bottom = 16.dp),
                        header = null,
                    )
                    if (loading) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                    }
                    if (error != null) {
                        // A later page failed: keep what we have, offer a retry at the bottom.
                        OutlinedButton(
                            onClick = { vm.loadMore() },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        ) { Text("Couldn't load more — tap to retry") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    button: String,
    onClick: () -> Unit,
    secondary: Pair<String, () -> Unit>? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        icon()
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onClick) { Text(button) }
        secondary?.let { (label, action) ->
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = action) { Text(label) }
        }
    }
}
