package com.wellsey.glimpse.ui.editor

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.wellsey.glimpse.data.MediaItem
import com.wellsey.glimpse.data.MediaThumb
import com.wellsey.glimpse.ui.GalleryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class Tool(val label: String) { Crop("Crop"), Adjust("Adjust"), Filters("Filters"), Faces("Faces") }

/** A face found in the photo (0..1 of the untouched picture) and whether to blur it. */
private data class FaceSpot(val box: android.graphics.RectF, val on: Boolean)

private data class AspectOption(val label: String, val ratio: Float?, val original: Boolean = false)

private val aspectOptions = listOf(
    AspectOption("Free", null),
    AspectOption("Original", null, original = true),
    AspectOption("1:1", 1f),
    AspectOption("4:3", 4f / 3f),
    AspectOption("3:4", 3f / 4f),
    AspectOption("16:9", 16f / 9f),
    AspectOption("9:16", 9f / 16f),
)

private const val SAVE_MAX = 4096

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: GalleryViewModel, item: MediaItem, onClose: () -> Unit) {
    com.wellsey.glimpse.HideSeasonal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Usually already decoded: the viewer prepares it while you look at the photo.
    val source by produceState(vm.readyPreview(item.uri), item.uri) {
        if (value == null) value = vm.editPreview(item).await()
    }

    var tool by remember { mutableStateOf(Tool.Crop) }
    var rotation by remember { mutableStateOf(0) }
    var flip by remember { mutableStateOf(false) }
    var cropRect by remember { mutableStateOf(FULL_RECT) }
    var aspect by remember { mutableStateOf(aspectOptions[0]) }
    var adjust by remember { mutableStateOf(Adjustments()) }
    var adjustKind by remember { mutableStateOf(AdjustKind.Brightness) }
    var filter by remember { mutableStateOf(PhotoFilter.None) }
    var showOriginal by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }

    // Faces tool: found faces, which to blur, and how.
    var faces by remember { mutableStateOf<List<FaceSpot>?>(null) }
    var findingFaces by remember { mutableStateOf(false) }
    var pixelate by remember { mutableStateOf(false) }
    val blurBoxes = faces.orEmpty().filter { it.on }.map { it.box }

    val edited = rotation != 0 || flip || cropRect != FULL_RECT || !adjust.isDefault || filter != PhotoFilter.None ||
        blurBoxes.isNotEmpty()

    val blurred = remember(source, blurBoxes, pixelate) {
        source?.let { if (blurBoxes.isEmpty()) it else com.wellsey.glimpse.ai.Faces.blur(it, blurBoxes, pixelate) }
    }
    val transformed = remember(blurred, rotation, flip) { blurred?.let { transform(it, rotation, flip) } }
    val imageSize = transformed?.let { IntSize(it.width, it.height) } ?: IntSize.Zero
    val displayed = remember(transformed, cropRect, tool) {
        transformed?.let { if (tool == Tool.Crop) it else crop(it, cropRect) }
    }
    val matrix = remember(filter, adjust) { colorMatrix(filter, adjust) }
    val colorFilter = remember(matrix) { ColorFilter.colorMatrix(ColorMatrix(matrix)) }

    fun ratioFor(option: AspectOption): Float? =
        if (option.original) source?.let { it.width.toFloat() / it.height }?.let {
            if (rotation % 180 != 0) 1f / it else it
        } else option.ratio

    fun tryClose() {
        if (edited && !saving) confirmDiscard = true else onClose()
    }

    BackHandler { tryClose() }

    // Replacing keeps the photo's full resolution whenever there's enough memory for it.
    val replaceMax = remember(item) { fullSizeLimit(item.width, item.height) }

    /** Builds the finished picture, no bigger than [maxSide] pixels, or null if it fails. */
    suspend fun render(maxSide: Int = SAVE_MAX): android.graphics.Bitmap? = withContext(Dispatchers.Default) {
        runCatching {
            val decoded = decodeBitmap(context, item.uri, maxSide)
            val full = if (blurBoxes.isEmpty()) decoded else com.wellsey.glimpse.ai.Faces.blur(decoded, blurBoxes, pixelate)
            val t = transform(full, rotation, flip)
            val c = crop(t, cropRect)
            if (adjust.isDefault && filter == PhotoFilter.None) c else applyColor(c, matrix)
        }.getOrNull()
    }

    fun saveCopy() {
        showSave = false
        saving = true
        scope.launch {
            val result = render()
            if (result == null) {
                saving = false
                vm.message("Couldn't edit this photo")
            } else {
                vm.saveEdited(item, result) { uri ->
                    saving = false
                    if (uri != null) onClose()
                }
            }
        }
    }

    fun replaceOriginal() {
        showSave = false
        saving = true
        scope.launch {
            val result = render(replaceMax)
            if (result == null) {
                saving = false
                vm.message("Couldn't edit this photo")
            } else {
                vm.replaceOriginal(item, result) { ok -> saving = false; if (ok) onClose() }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { tryClose() }) { Icon(Icons.Filled.Close, "Close") }
                },
                title = { Text("Edit") },
                actions = {
                    TextButton(
                        enabled = edited && !saving && source != null,
                        onClick = { showSave = true },
                    ) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .navigationBarsPadding()
        ) {
            // --- Preview ---
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    // Extra room in crop mode so the handles aren't right against the screen edge.
                    .padding(horizontal = if (tool == Tool.Crop) 28.dp else 16.dp, vertical = if (tool == Tool.Crop) 24.dp else 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = displayed
                if (bmp == null) {
                    // Show the cached thumbnail straight away while the full preview loads.
                    AsyncImage(
                        model = MediaThumb(item.uri, item.dateModified),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                } else {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Preview",
                        contentScale = ContentScale.Fit,
                        colorFilter = if (showOriginal) null else colorFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(tool) {
                                if (tool != Tool.Crop) {
                                    // Press and hold to compare with the original.
                                    detectTapGestures(onPress = {
                                        showOriginal = true
                                        tryAwaitRelease()
                                        showOriginal = false
                                    })
                                }
                            },
                    )
                    if (tool == Tool.Crop) {
                        CropOverlay(
                            imageSize = imageSize,
                            crop = cropRect,
                            aspect = ratioFor(aspect),
                            onCropChange = { cropRect = it },
                        )
                    }
                }
                if (saving) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f)),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                }
            }

            // --- Tool panel ---
            Box(Modifier.height(132.dp).fillMaxWidth()) {
                when (tool) {
                    Tool.Crop -> Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(aspectOptions) { option ->
                                FilterChip(
                                    selected = aspect == option,
                                    onClick = {
                                        aspect = option
                                        cropRect = cropForAspect(ratioFor(option), imageSize)
                                    },
                                    label = { Text(option.label) },
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) {
                            ToolButton(Icons.Filled.RotateLeft, "Left") {
                                rotation = (rotation + 270) % 360
                                cropRect = cropForAspect(ratioFor(aspect), IntSize(imageSize.height, imageSize.width))
                            }
                            ToolButton(Icons.Filled.RotateRight, "Right") {
                                rotation = (rotation + 90) % 360
                                cropRect = cropForAspect(ratioFor(aspect), IntSize(imageSize.height, imageSize.width))
                            }
                            ToolButton(Icons.Filled.Flip, "Flip") {
                                flip = !flip
                                cropRect = Rect(1f - cropRect.right, cropRect.top, 1f - cropRect.left, cropRect.bottom)
                            }
                            ToolButton(Icons.Filled.Restore, "Reset") {
                                rotation = 0; flip = false; cropRect = FULL_RECT; aspect = aspectOptions[0]
                            }
                        }
                    }

                    Tool.Adjust -> Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(AdjustKind.entries) { kind ->
                                FilterChip(
                                    selected = adjustKind == kind,
                                    onClick = { adjustKind = kind },
                                    label = {
                                        val v = (adjust.get(kind) * 100).roundToInt()
                                        Text(if (v == 0) kind.label else "${kind.label} ${if (v > 0) "+" else ""}$v")
                                    },
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) {
                            Slider(
                                value = adjust.get(adjustKind),
                                onValueChange = { adjust = adjust.with(adjustKind, it) },
                                valueRange = -1f..1f,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { adjust = adjust.with(adjustKind, 0f) }) { Text("Reset") }
                        }
                    }

                    Tool.Faces -> FacesPanel(
                        source = source,
                        faces = faces,
                        finding = findingFaces,
                        pixelate = pixelate,
                        onFind = {
                            val bmp = source
                            if (bmp != null && !findingFaces) {
                                findingFaces = true
                                scope.launch {
                                    val found = runCatching { com.wellsey.glimpse.ai.Faces.find(bmp) }.getOrNull()
                                    findingFaces = false
                                    if (found == null) vm.message("Couldn't look for faces")
                                    faces = found.orEmpty().map { FaceSpot(it.box, true) }
                                }
                            }
                        },
                        onToggle = { i -> faces = faces?.mapIndexed { j, f -> if (j == i) f.copy(on = !f.on) else f } },
                        onAll = { on -> faces = faces?.map { it.copy(on = on) } },
                        onPixelate = { pixelate = it },
                    )

                    Tool.Filters -> FilterStrip(
                        source = source,
                        selected = filter,
                        adjust = adjust,
                        onSelect = { filter = it },
                    )
                }
            }

            PrimaryTabRow(selectedTabIndex = tool.ordinal) {
                Tool.entries.forEach { t ->
                    Tab(selected = tool == t, onClick = { tool = t }, text = { Text(t.label) })
                }
            }
        }
    }

    if (showSave) {
        val canReplace = vm.canReplace(item)
        val shrinks = item.width > 0 && maxOf(item.width, item.height) > replaceMax
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save changes") },
            text = {
                Text(
                    when {
                        !canReplace -> "This kind of photo (${item.mimeType.substringAfter('/').uppercase()}) can only be saved as a copy. " +
                            "The original stays as it is."
                        else -> "Replace original saves your edits over the photo, keeping its date, camera details and location. " +
                            (if (shrinks) "This photo is very large, so it will be saved at up to $replaceMax pixels on its longest side. " else "") +
                            "Save as copy keeps the original and adds a new photo next to it."
                    }
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { saveCopy() }) { Text("Save as copy") }
                    if (canReplace) TextButton(onClick = { replaceOriginal() }) { Text("Replace original") }
                }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel") } },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard edits?") },
            text = { Text("Your changes haven't been saved.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onClose() }) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") }
            },
        )
    }
}

@Composable
private fun ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(icon, label) }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun FilterStrip(
    source: Bitmap?,
    selected: PhotoFilter,
    adjust: Adjustments,
    onSelect: (PhotoFilter) -> Unit,
) {
    // A small copy of the photo for the filter swatches.
    val thumb = remember(source) {
        source?.let {
            val s = 160f / maxOf(it.width, it.height)
            Bitmap.createScaledBitmap(it, (it.width * s).roundToInt().coerceAtLeast(1), (it.height * s).roundToInt().coerceAtLeast(1), true)
        }
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(PhotoFilter.entries) { f ->
            val cf = remember(f, adjust) { ColorFilter.colorMatrix(ColorMatrix(colorMatrix(f, adjust))) }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onSelect(f) },
            ) {
                Box(
                    Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .then(
                            if (f == selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                            else Modifier
                        )
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = f.label,
                            contentScale = ContentScale.Crop,
                            colorFilter = cf,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    f.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (f == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** The largest side we can safely re-save at: the full photo if memory allows (about three copies are held). */
private fun fullSizeLimit(width: Int, height: Int): Int {
    if (width <= 0 || height <= 0) return SAVE_MAX
    val maxPixels = (Runtime.getRuntime().maxMemory() * 0.05).toLong()
    val pixels = width.toLong() * height
    val longest = maxOf(width, height)
    return if (pixels <= maxPixels) longest
    else (longest * kotlin.math.sqrt(maxPixels.toDouble() / pixels)).toInt().coerceAtLeast(SAVE_MAX)
}


@Composable
private fun FacesPanel(
    source: android.graphics.Bitmap?,
    faces: List<FaceSpot>?,
    finding: Boolean,
    pixelate: Boolean,
    onFind: () -> Unit,
    onToggle: (Int) -> Unit,
    onAll: (Boolean) -> Unit,
    onPixelate: (Boolean) -> Unit,
) {
    // Look straight away the first time the tool opens.
    androidx.compose.runtime.LaunchedEffect(source) { if (faces == null && source != null) onFind() }
    Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
        when {
            finding || faces == null -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                Text("Looking for faces…")
            }
            faces.isEmpty() -> Text("No faces found in this photo", modifier = Modifier.padding(horizontal = 16.dp))
            else -> {
                val crops = remember(source, faces.size) {
                    faces.map { f ->
                        source?.let { b ->
                            val l = (f.box.left * b.width).toInt().coerceIn(0, b.width - 1)
                            val t = (f.box.top * b.height).toInt().coerceIn(0, b.height - 1)
                            val w = ((f.box.right - f.box.left) * b.width).toInt().coerceIn(1, b.width - l)
                            val h = ((f.box.bottom - f.box.top) * b.height).toInt().coerceIn(1, b.height - t)
                            runCatching { android.graphics.Bitmap.createBitmap(b, l, t, w, h).asImageBitmap() }.getOrNull()
                        }
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(faces.size) { i ->
                        val f = faces[i]
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .faceRing(f.on)
                                .clickable { onToggle(i) },
                        ) {
                            crops.getOrNull(i)?.let {
                                Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                            if (f.on) {
                                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0x66000000)))
                                Icon(
                                    androidx.compose.material.icons.Icons.Filled.BlurOn, null,
                                    tint = androidx.compose.ui.graphics.Color.White,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    FilterChip(selected = !pixelate, onClick = { onPixelate(false) }, label = { Text("Blur") })
                    FilterChip(selected = pixelate, onClick = { onPixelate(true) }, label = { Text("Pixelate") })
                    val allOn = faces.all { it.on }
                    TextButton(onClick = { onAll(!allOn) }) { Text(if (allOn) "Blur none" else "Blur all") }
                }
            }
        }
    }
}

@Composable
private fun Modifier.faceRing(on: Boolean): Modifier = this.border(
    width = 2.dp,
    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
    shape = androidx.compose.foundation.shape.CircleShape,
)
