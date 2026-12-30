package com.wellsey.glimpse.ui.screens

import android.content.ContentUris
import android.graphics.Bitmap
import android.provider.MediaStore
import android.util.Size
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ai.FaceRecord
import com.wellsey.glimpse.ai.People
import com.wellsey.glimpse.ai.PersonGroup
import com.wellsey.glimpse.data.MediaItem
import com.wellsey.glimpse.ui.GalleryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** People found in the phone's photos (on-device face grouping). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LocalPeopleScreen(
    vm: GalleryViewModel,
    onBack: () -> Unit,
    onOpenCollection: (String, List<MediaItem>) -> Unit,
) {
    val media by vm.visibleMedia.collectAsStateWithLifecycle()
    val version by People.version.collectAsStateWithLifecycle()
    val progress by People.progress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<PersonGroup?>(null) }

    val groups by produceState<List<PersonGroup>?>(null, media, version / 50) {
        value = People.groups(media.mapTo(HashSet()) { it.id })
    }

    renaming?.let { g ->
        var text by remember(g) { mutableStateOf(g.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(if (g.name.isEmpty()) "Who is this?" else "Rename") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text("Name") }) },
            confirmButton = {
                TextButton(onClick = { renaming = null; scope.launch { People.rename(g, text) } }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("People") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (progress.running) {
                Text(
                    "Finding people… ${progress.done} of ${progress.total} photos",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            val list = groups
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> EmptyState(
                    if (progress.running) "Looking for faces — people will appear here as they're found."
                    else "No people found yet."
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(100.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "Tap someone to see their photos. Press and hold to add a name.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(list, key = { it.key }) { g ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.combinedClickable(
                                onClick = { openGroup(g, media, onOpenCollection) },
                                onLongClick = { renaming = g },
                            ),
                        ) {
                            FaceCrop(g.cover, Modifier.fillMaxWidth().aspectRatio(1f))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                g.name.ifEmpty { "Add a name" },
                                style = MaterialTheme.typography.labelLarge,
                                color = if (g.name.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            )
                            Text("${g.mediaIds.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

internal fun openGroup(g: PersonGroup, media: List<MediaItem>, onOpen: (String, List<MediaItem>) -> Unit) {
    val ids = g.mediaIds.toHashSet()
    onOpen(g.name.ifEmpty { "Person" }, media.filter { it.id in ids })
}

/** A round crop of one face, cut from the photo's thumbnail. */
@Composable
internal fun FaceCrop(face: FaceRecord, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val img by produceState<ImageBitmap?>(null, face) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, face.mediaId)
                val b = context.contentResolver.loadThumbnail(uri, Size(1024, 1024), null)
                val cx = (face.box.left + face.box.right) / 2 * b.width
                val cy = (face.box.top + face.box.bottom) / 2 * b.height
                val half = maxOf((face.box.right - face.box.left) * b.width, (face.box.bottom - face.box.top) * b.height) * 0.75f
                val l = (cx - half).toInt().coerceIn(0, b.width - 1)
                val t = (cy - half).toInt().coerceIn(0, b.height - 1)
                val w = (half * 2).toInt().coerceIn(1, b.width - l)
                val h = (half * 2).toInt().coerceIn(1, b.height - t)
                Bitmap.createScaledBitmap(Bitmap.createBitmap(b, l, t, w, h), 200, 200 * h / w, true).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        img?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}
