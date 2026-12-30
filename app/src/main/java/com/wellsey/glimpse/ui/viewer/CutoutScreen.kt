package com.wellsey.glimpse.ui.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.glimpse.ai.AiFeature
import com.wellsey.glimpse.ai.ModelState
import com.wellsey.glimpse.ai.Models
import com.wellsey.glimpse.ai.SubjectCutter
import com.wellsey.glimpse.data.MediaItem
import com.wellsey.glimpse.ui.GalleryViewModel
import com.wellsey.glimpse.ui.editor.decodeBitmap
import com.wellsey.glimpse.ui.editor.fitRect
import com.wellsey.glimpse.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Tap a subject to lift it out of the photo; copy, share or save it as a transparent PNG. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CutoutScreen(vm: GalleryViewModel, item: MediaItem, onClose: () -> Unit) {
    com.wellsey.glimpse.HideSeasonal()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val states by Models.state.collectAsStateWithLifecycle()
    val modelState = states[AiFeature.Cutout]

    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var cutter by remember { mutableStateOf<SubjectCutter?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var points by remember { mutableStateOf(listOf<Pair<Float, Float>>()) }
    var keeps by remember { mutableStateOf(listOf<Boolean>()) }
    var removing by remember { mutableStateOf(false) }
    var mask by remember { mutableStateOf<BooleanArray?>(null) }
    var overlay by remember { mutableStateOf<Bitmap?>(null) }
    var working by remember { mutableStateOf(false) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val tint = MaterialTheme.colorScheme.primary.toArgb()

    LaunchedEffect(item.uri) {
        photo = withContext(Dispatchers.IO) { runCatching { decodeBitmap(context, item.uri, 2048) }.getOrNull() }
        if (photo == null) { vm.message("Couldn't open this photo"); onClose() }
    }
    // Prepare once the model is in place and the photo is loaded.
    LaunchedEffect(photo, modelState) {
        val p = photo ?: return@LaunchedEffect
        if (modelState != ModelState.Ready || cutter != null) return@LaunchedEffect
        preparing = true
        cutter = withContext(Dispatchers.Default) {
            runCatching { SubjectCutter().also { it.prepare(p) } }.getOrNull()
        }
        preparing = false
        if (cutter == null) vm.message("Subject cutout couldn't start")
    }
    DisposableEffect(Unit) { onDispose { cutter?.close() } }

    fun recompute() {
        val c = cutter ?: return
        val p = photo ?: return
        if (points.isEmpty()) { mask = null; overlay = null; return }
        working = true
        val pts = points; val ks = keeps
        scope.launch {
            val m = withContext(Dispatchers.Default) { runCatching { c.mask(pts, ks) }.getOrNull() }
            mask = m
            overlay = m?.let { withContext(Dispatchers.Default) { tintMask(it, p.width, p.height, tint) } }
            working = false
        }
    }

    fun result(): Bitmap? {
        val p = photo ?: return null
        val m = mask ?: return null
        return SubjectCutter.cutout(p, m)
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") } },
                title = { Text("Cut out subject") },
                actions = {
                    if (points.isNotEmpty()) {
                        IconButton(onClick = {
                            points = points.dropLast(1); keeps = keeps.dropLast(1); recompute()
                        }) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .onSizeChanged { box = it }
                    .pointerInput(cutter, photo, removing) {
                        detectTapGestures { pos ->
                            val p = photo ?: return@detectTapGestures
                            if (cutter == null || working) return@detectTapGestures
                            val r = fitRect(box, IntSize(p.width, p.height))
                            if (!r.contains(pos)) return@detectTapGestures
                            val x = (pos.x - r.left) / r.width * p.width
                            val y = (pos.y - r.top) / r.height * p.height
                            points = points + (x to y); keeps = keeps + !removing
                            recompute()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                photo?.let { p ->
                    Image(p.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    overlay?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                    // Show where you've tapped.
                    Canvas(Modifier.fillMaxSize()) {
                        val r = fitRect(IntSize(size.width.toInt(), size.height.toInt()), IntSize(p.width, p.height))
                        points.forEachIndexed { i, (x, y) ->
                            val c = androidx.compose.ui.geometry.Offset(r.left + x / p.width * r.width, r.top + y / p.height * r.height)
                            drawCircle(Color.White, 9.dp.toPx(), c)
                            drawCircle(if (keeps[i]) Color(tint) else Color(0xFFE53935), 6.dp.toPx(), c)
                        }
                    }
                } ?: CircularProgressIndicator(color = Color.White)
                if (preparing || working) {
                    Column(Modifier.align(Alignment.TopCenter).background(Color(0x99000000)).padding(8.dp)) {
                        Text(if (preparing) "Looking at the photo…" else "Finding the subject…", color = Color.White)
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp),
            ) {
                when {
                    modelState is ModelState.Downloading -> {
                        Text("Downloading subject cutout… ${formatSize(modelState.done)} of ${formatSize(modelState.total)}")
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { modelState.done.toFloat() / modelState.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                    }
                    modelState != ModelState.Ready -> {
                        Text("Subject cutout needs a one-time download (${formatSize(AiFeature.Cutout.totalBytes)}). It then runs on your phone.")
                        if (modelState is ModelState.Failed) Text(modelState.message, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { Models.download(AiFeature.Cutout) }, modifier = Modifier.fillMaxWidth()) { Text("Download") }
                    }
                    else -> {
                        Text(
                            if (points.isEmpty()) "Tap the subject you want to cut out."
                            else "Tap more of it to add, or switch to \"Remove\" and tap what to leave out.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                            FilterChip(selected = !removing, onClick = { removing = false }, label = { Text("Add") })
                            FilterChip(selected = removing, onClick = { removing = true }, label = { Text("Remove") })
                            if (points.isNotEmpty()) TextButton(onClick = { points = emptyList(); keeps = emptyList(); recompute() }) { Text("Start again") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            val enabled = mask != null && !working
                            OutlinedButton(enabled = enabled, modifier = Modifier.weight(1f), onClick = {
                                scope.launch { result()?.let { copyCutout(context, it) } ?: vm.message("Tap a subject first") }
                            }) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Text(" Copy") }
                            OutlinedButton(enabled = enabled, modifier = Modifier.weight(1f), onClick = {
                                scope.launch { result()?.let { shareCutout(context, it) } }
                            }) { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Text(" Share") }
                            Button(enabled = enabled, modifier = Modifier.weight(1f), onClick = {
                                scope.launch {
                                    val ok = result()?.let { saveCutout(context, it, item.name) } ?: false
                                    vm.message(if (ok) "Saved to Pictures/Cutouts" else "Couldn't save")
                                    if (ok) vm.refresh()
                                }
                            }) { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Text(" Save") }
                        }
                    }
                }
            }
        }
    }
}

private fun tintMask(mask: BooleanArray, w: Int, h: Int, colour: Int): Bitmap {
    val fill = (colour and 0x00FFFFFF) or (0x77 shl 24)
    val dim = 0x88000000.toInt()
    val px = IntArray(w * h) { if (mask[it]) fill else dim }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

private suspend fun pngFile(context: Context, bmp: Bitmap, name: String): File = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "clip").apply { deleteRecursively(); mkdirs() }
    File(dir, name).also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
}

private suspend fun copyCutout(context: Context, bmp: Bitmap) {
    val f = pngFile(context, bmp, "cutout.png")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Cutout", uri))
}

private suspend fun shareCutout(context: Context, bmp: Bitmap) {
    val f = pngFile(context, bmp, "cutout.png")
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}

private suspend fun saveCutout(context: Context, bmp: Bitmap, original: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val base = original.substringBeforeLast('.').ifBlank { "photo" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${base}_cutout_${System.currentTimeMillis() / 1000}.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Cutouts")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
        context.contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    }.getOrDefault(false)
}
