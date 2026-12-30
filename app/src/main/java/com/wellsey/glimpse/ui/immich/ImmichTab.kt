package com.wellsey.glimpse.ui.immich

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.wellsey.glimpse.data.Geo
import com.wellsey.glimpse.data.immich.Backup
import com.wellsey.glimpse.data.immich.Immich
import com.wellsey.glimpse.data.immich.ImmichAsset
import com.wellsey.glimpse.ui.GalleryViewModel
import com.wellsey.glimpse.ui.immich.ImmichViewModel.Source
import com.wellsey.glimpse.ui.screens.PhotoMap

private enum class Section(val label: String) { Photos("Photos"), Albums("Albums"), People("People"), Places("Places") }

/** The "Immich" tab: the server's timeline, albums, people and places. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImmichTab(
    gallery: GalleryViewModel,
    vm: ImmichViewModel,
    onConnect: () -> Unit,
    onOpen: (Int) -> Unit,
    onBackup: () -> Unit = {},
    onOpenCollection: () -> Unit = {},
    onOpenCollectionViewer: () -> Unit = {},
    onSearch: () -> Unit = {},
) {
    val account by vm.account.collectAsStateWithLifecycle()
    val backup by Backup.status.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableStateOf(Section.Photos) }
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var picking by remember { mutableStateOf(false) }
    var newAlbum by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val items by vm.items.collectAsStateWithLifecycle()
    val favourites by vm.favourites.collectAsStateWithLifecycle()

    LaunchedEffect(account) { vm.start() }
    androidx.activity.compose.BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    val chosen = remember(selected, items) { items.filter { it.id in selected } }

    if (picking) {
        AlbumPickerDialog(
            vm = vm,
            title = "Add to album",
            onDismiss = { picking = false },
            onPick = { album -> picking = false; vm.addToAlbum(album, chosen) { selected = emptySet() } },
            onCreate = { name -> picking = false; vm.createAlbum(name, chosen) { selected = emptySet() } },
        )
    }
    if (deleting) {
        DeleteDialog(chosen.size, onDismiss = { deleting = false }) { vm.delete(chosen) { selected = emptySet() } }
    }
    if (newAlbum) {
        NameDialog("New album", "", "Create", onDismiss = { newAlbum = false }, onConfirm = { vm.createAlbum(it) })
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            if (selected.isNotEmpty()) {
                SelectionBar(selected.size, onClear = { selected = emptySet() }) {
                    IconButton(onClick = { vm.toggleFavourite(chosen) }) { Icon(Icons.Filled.Favorite, "Favourite") }
                    IconButton(onClick = { picking = true }) { Icon(Icons.Outlined.LibraryAdd, "Add to album") }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
            } else Column {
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
                            IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "Search") }
                            IconButton(onClick = onBackup) {
                                if (backup.running) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.CloudUpload, "Backup")
                            }
                        }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (account != null) {
                                DropdownMenuItem(text = { Text("Refresh") }, onClick = {
                                    menu = false
                                    vm.refresh(); vm.loadAlbums(); vm.loadPeople(); vm.loadCities(); vm.loadMarkers()
                                })
                                DropdownMenuItem(text = { Text("Backup") }, onClick = { menu = false; onBackup() })
                            }
                            DropdownMenuItem(text = { Text("Server settings") }, onClick = { menu = false; onConnect() })
                        }
                    },
                )
                if (account != null) {
                    PrimaryTabRow(selectedTabIndex = section.ordinal) {
                        Section.entries.forEach { s ->
                            Tab(selected = section == s, onClick = { section = s }, text = { Text(s.label) })
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            if (account != null && section == Section.Albums) {
                ExtendedFloatingActionButton(
                    onClick = { newAlbum = true },
                    icon = { Icon(Icons.Outlined.Add, null) },
                    text = { Text("New album") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (account == null) {
                Message(
                    icon = { Icon(Icons.Outlined.Cloud, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
                    title = "Connect to Immich",
                    body = "See the photos and videos on your Immich server alongside the ones on your phone.",
                    button = "Connect",
                    onClick = onConnect,
                )
                return@Box
            }
            when (section) {
                Section.Photos -> PhotosSection(
                    gallery, vm, selected, { selected = it }, favourites, onOpen, onConnect,
                    onOpenMemory = { title, assets ->
                        vm.openCollection(Source.Fixed(title, assets))
                        vm.openCollectionViewer(0)
                        onOpenCollectionViewer()
                    },
                )
                Section.Albums -> AlbumsSection(vm) { album ->
                    vm.openCollection(Source.Album(album.id, album.name)); onOpenCollection()
                }
                Section.People -> PeopleSection(vm) { person ->
                    vm.openCollection(Source.Person(person.id, person.name.ifBlank { "Unnamed" })); onOpenCollection()
                }
                Section.Places -> PlacesSection(vm, onOpen = { source -> vm.openCollection(source); onOpenCollection() })
            }
        }
    }
}

// ==================================================================== Photos

@Composable
private fun PhotosSection(
    gallery: GalleryViewModel,
    vm: ImmichViewModel,
    selected: Set<Long>,
    onSelectedChange: (Set<Long>) -> Unit,
    favourites: Set<Long>,
    onOpen: (Int) -> Unit,
    onConnect: () -> Unit,
    onOpenMemory: (String, List<ImmichAsset>) -> Unit,
) {
    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val columns by gallery.settings.columns.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()

    Box(Modifier.fillMaxSize()) {
        when {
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
                ImmichGrid(
                    items = items,
                    favourites = favourites,
                    selected = selected,
                    onSelectedChange = onSelectedChange,
                    onOpen = onOpen,
                    columns = columns,
                    onColumnsChange = gallery.settings::setColumns,
                    state = grid,
                    onNearEnd = { vm.loadMore() },
                    header = if (memories.isEmpty() || selected.isNotEmpty()) null else {
                        {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "memories") {
                                Memories(memories, onOpenMemory)
                            }
                        }
                    },
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                if (error != null) {
                    OutlinedButton(
                        onClick = { vm.loadMore() },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    ) { Text("Couldn't load more — tap to retry") }
                }
            }
        }
    }
}

/** "On this day" cards above the timeline. */
@Composable
private fun Memories(memories: List<Immich.Memory>, onOpen: (String, List<ImmichAsset>) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(memories) { m ->
            Box(
                Modifier
                    .size(width = 120.dp, height = 168.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .tappable { onOpen(m.title, m.assets) },
            ) {
                AsyncImage(
                    model = Immich.thumbnailUrl(m.assets.first().id, big = true),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)), startY = 200f))
                )
                Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                    Text(m.title, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("${m.assets.size}", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.tappable(onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLongClick)

// ==================================================================== Albums

@Composable
private fun AlbumsSection(vm: ImmichViewModel, onOpen: (Immich.Album) -> Unit) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadAlbums() }
    val list = albums
    when {
        list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        list.isEmpty() -> Message(
            icon = { Icon(Icons.Outlined.LibraryAdd, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
            title = "No albums yet",
            body = "Tap \"New album\", or select photos in the Photos section and add them to one.",
        )
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(list, key = { it.id }) { album ->
                Column(Modifier.tappable { onOpen(album) }) {
                    AlbumCover(album, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
                    Spacer(Modifier.height(6.dp))
                    Text(album.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${album.count}" + if (album.shared) " · Shared" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ==================================================================== People

@Composable
private fun PeopleSection(vm: ImmichViewModel, onOpen: (Immich.Person) -> Unit) {
    val people by vm.people.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<Immich.Person?>(null) }
    LaunchedEffect(Unit) { if (vm.people.value == null) vm.loadPeople() }

    renaming?.let { p ->
        NameDialog(
            title = if (p.name.isBlank()) "Who is this?" else "Rename",
            initial = p.name,
            confirm = "Save",
            onDismiss = { renaming = null },
            onConfirm = { vm.renamePerson(p, it) },
        )
    }

    val list = people
    when {
        list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        list.isEmpty() -> Message(
            icon = { Icon(Icons.Outlined.Person, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
            title = "No people yet",
            body = "Immich finds faces after photos are uploaded. Check that face recognition is turned on in your server's settings.",
        )
        else -> {
            // Named people first, then the unnamed faces Immich has grouped.
            val sorted = remember(list) { list.filter { it.name.isNotBlank() }.sortedBy { it.name.lowercase() } + list.filter { it.name.isBlank() } }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(96.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Tap a face to see their photos. Press and hold to name or rename.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(sorted, key = { it.id }) { person ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.tappable(onLongClick = { renaming = person }) { onOpen(person) },
                    ) {
                        AsyncImage(
                            model = Immich.personThumbnailUrl(person.id),
                            contentDescription = person.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            person.name.ifBlank { "Add a name" },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (person.name.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

// ==================================================================== Places

@Composable
private fun PlacesSection(vm: ImmichViewModel, onOpen: (Source) -> Unit) {
    var showMap by rememberSaveable { mutableStateOf(false) }
    val cities by vm.cities.collectAsStateWithLifecycle()
    val markers by vm.markers.collectAsStateWithLifecycle()
    LaunchedEffect(showMap) {
        if (showMap) {
            if (vm.markers.value == null) vm.loadMarkers()
        } else if (vm.cities.value == null) {
            vm.loadCities()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !showMap, onClick = { showMap = false }, label = { Text("Places") })
            FilterChip(selected = showMap, onClick = { showMap = true }, label = { Text("Map") })
        }
        if (showMap) {
            val list = markers
            val points = remember(list) {
                list.orEmpty().map { m ->
                    Immich.toMediaItem(ImmichAsset(m.id, false, "", "image/jpeg", 0, 0, false, 0, 0)) to Geo(m.lat, m.lon)
                }
            }
            PhotoMap(
                points = points,
                label = if (list == null) "Loading the map…" else "${points.size} photos with a location",
                busy = list == null,
                onOpenPlace = { title, items -> onOpen(Source.Ids(title, items.mapNotNull(Immich::assetIdOf))) },
                onOpenSingle = { item -> onOpen(Source.Ids("1 photo here", listOfNotNull(Immich.assetIdOf(item)))) },
                topPadding = 4.dp,
                modifier = Modifier.weight(1f),
            )
        } else {
            val list = cities
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> Message(
                    icon = { Icon(Icons.Outlined.Cloud, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
                    title = "No places yet",
                    body = "Photos with a location will appear here, grouped by town or city.",
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(140.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(list, key = { it.name + "|" + it.country + "|" + it.coverId }) { city ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .tappable { onOpen(Source.City(city.name)) },
                        ) {
                            AsyncImage(
                                model = Immich.thumbnailUrl(city.coverId, big = false),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000)), startY = 160f))
                            )
                            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                                Text(city.name, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (city.country.isNotBlank()) {
                                    Text(city.country, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==================================================================== shared

@Composable
internal fun Message(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    button: String? = null,
    onClick: () -> Unit = {},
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
        if (button != null) {
            Spacer(Modifier.height(24.dp))
            Button(onClick = onClick) { Text(button) }
        }
        secondary?.let { (label, action) ->
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = action) { Text(label) }
        }
    }
}
