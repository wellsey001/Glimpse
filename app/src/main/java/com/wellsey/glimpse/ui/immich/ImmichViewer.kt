package com.wellsey.glimpse.ui.immich

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ui.viewer.VideoPage
import com.wellsey.glimpse.ui.viewer.ZoomableImage
import com.wellsey.glimpse.util.formatDateTime
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Full-screen photos and videos from the Immich server. Swipe sideways to browse, down to close. */
@Composable
fun ImmichViewer(vm: ImmichViewModel, onBack: () -> Unit) {
    // No snow or lights over photos and videos.
    com.wellsey.glimpse.HideSeasonal()
    val timeline by vm.items.collectAsStateWithLifecycle()
    val collection by vm.collection.collectAsStateWithLifecycle()
    val fromCollection = remember { vm.viewerFromCollection }
    val items = if (fromCollection) collection?.items.orEmpty() else timeline
    val favourites by vm.favourites.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<com.wellsey.glimpse.data.MediaItem?>(null) }
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val pager = rememberPagerState(initialPage = vm.viewerIndex.coerceIn(0, items.lastIndex)) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val closeDistance = with(LocalDensity.current) { 140.dp.toPx() }
    val current = items.getOrNull(pager.currentPage.coerceAtMost(items.lastIndex))

    // Keep loading the timeline as you swipe towards the end of what's loaded.
    LaunchedEffect(pager.settledPage, items.size) {
        vm.viewerIndex = pager.settledPage
        if (pager.settledPage >= items.size - 20) {
            if (fromCollection) vm.loadCollection() else vm.loadMore()
        }
    }

    val view = LocalView.current
    LaunchedEffect(chrome) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        if (chrome) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = (view.context as? Activity)?.window ?: return@onDispose
            WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }

    deleting?.let { item ->
        DeleteDialog(1, onDismiss = { deleting = null }) { vm.delete(listOf(item)) }
    }
    if (picking && current != null) {
        AlbumPickerDialog(
            vm = vm,
            title = "Add to album",
            onDismiss = { picking = false },
            onPick = { album -> picking = false; vm.addToAlbum(album, listOf(current)) },
            onCreate = { name -> picking = false; vm.createAlbum(name, listOf(current)) },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = (1f - abs(pull.value) / (closeDistance * 3)).coerceIn(0.25f, 1f)))
            .pointerInput(zoomed) {
                if (zoomed) return@pointerInput
                detectVerticalDragGestures(
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        scope.launch { pull.snapTo(pull.value + dy) }
                    },
                    onDragEnd = {
                        if (abs(pull.value) > closeDistance) onBack()
                        else scope.launch { pull.animateTo(0f, spring()) }
                    },
                    onDragCancel = { scope.launch { pull.animateTo(0f, spring()) } },
                )
            }
    ) {
        HorizontalPager(
            state = pager,
            key = { index -> items.getOrNull(index)?.id ?: index },
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = pull.value
                    val s = 1f - (abs(pull.value) / (closeDistance * 8)).coerceAtMost(0.15f)
                    scaleX = s; scaleY = s
                },
        ) { page ->
            val item = items[page]
            val isCurrent = page == pager.settledPage
            if (item.isVideo) {
                Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                    VideoPage(
                        item = item,
                        isCurrent = isCurrent,
                        onChromeChange = { chrome = it },
                        onTapPoster = { chrome = !chrome },
                    )
                }
            } else {
                ZoomableImage(
                    item = item,
                    isCurrent = isCurrent,
                    onTap = { chrome = !chrome },
                    onZoomChange = { zoomed = it },
                )
            }
        }

        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    current?.let {
                        Text(
                            formatDateTime(it.dateTaken),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            it.name,
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val fav = current != null && current.id in favourites
                IconButton(onClick = { current?.let { vm.toggleFavourite(listOf(it)) } }) {
                    Icon(
                        if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        if (fav) "Remove from favourites" else "Favourite",
                        tint = Color.White,
                    )
                }
                IconButton(onClick = { current?.let(vm::share) }) {
                    Icon(Icons.Outlined.Share, "Share", tint = Color.White)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Add to album") },
                            leadingIcon = { Icon(Icons.Outlined.LibraryAdd, null) },
                            onClick = { menu = false; picking = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Save to phone") },
                            leadingIcon = { Icon(Icons.Outlined.Download, null) },
                            onClick = { menu = false; current?.let(vm::download) },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                            onClick = { menu = false; deleting = current },
                        )
                    }
                }
            }
        }
    }
}
