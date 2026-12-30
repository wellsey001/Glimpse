package com.wellsey.glimpse.ui.immich

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wellsey.glimpse.data.MediaItem
import com.wellsey.glimpse.data.immich.Immich
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The Immich tab: the server's timeline, loaded a page at a time as you scroll. */
class ImmichViewModel(app: Application) : AndroidViewModel(app) {

    val account = Immich.account

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** Set when the last load failed (server offline, signed out…). */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    private var nextPage: Int? = 1
    private val motionParts = HashSet<String>()
    private var job: Job? = null

    /** Where the viewer starts. */
    var viewerIndex = 0

    init {
        // Start again whenever the user connects to (or leaves) a server.
        viewModelScope.launch {
            Immich.account.drop(1).collect { refresh() }
        }
    }

    val endReached: Boolean get() = nextPage == null

    /** Loads the first page if nothing has been loaded yet. */
    fun start() {
        if (_items.value.isEmpty() && job == null && Immich.isConnected) refresh()
    }

    fun refresh() {
        job?.cancel()
        job = null
        nextPage = 1
        motionParts.clear()
        _error.value = null
        if (!Immich.isConnected) {
            _items.value = emptyList()
            return
        }
        loadMore(reset = true)
    }

    /** Fetches the next page (called as the grid nears the bottom). */
    fun loadMore(reset: Boolean = false) {
        val page = nextPage ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _loading.value = true
            try {
                val res = Immich.timeline(page)
                motionParts += res.hiddenIds
                val fresh = res.assets.map(Immich::toMediaItem)
                val base = if (reset) emptyList() else _items.value
                val seen = base.mapTo(HashSet()) { it.id }
                _items.value = (base + fresh.filter { seen.add(it.id) })
                    .filterNot { Immich.assetIdOf(it) in motionParts }
                nextPage = res.next
                _error.value = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _error.value = e.message ?: "Couldn't load your Immich photos"
                if (reset) _items.value = emptyList()
            } finally {
                _loading.value = false
            }
        }
    }

    fun openViewer(index: Int) {
        viewerIndex = index
    }

    /** Downloads the original and opens the share sheet. */
    fun share(item: MediaItem) {
        val id = Immich.assetIdOf(item) ?: return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _messages.tryEmit("Getting the original from Immich…")
            try {
                val dir = File(ctx.cacheDir, "share").apply { deleteRecursively() }
                val f = Immich.downloadOriginal(id, item.name, dir)
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                val send = Intent(Intent.ACTION_SEND)
                    .setType(item.mimeType)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(
                    Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _messages.tryEmit(e.message ?: "Couldn't share that")
            }
        }
    }

    /** Saves the original into Pictures/Immich (or Movies/Immich) on the phone. */
    fun download(item: MediaItem) {
        val id = Immich.assetIdOf(item) ?: return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _messages.tryEmit("Downloading ${item.name}…")
            try {
                val tmp = Immich.downloadOriginal(id, item.name, File(ctx.cacheDir, "download"))
                withContext(Dispatchers.IO) {
                    val collection = if (item.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    val folder = (if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/Immich"
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val resolver = ctx.contentResolver
                    val uri = resolver.insert(collection, values) ?: error("Couldn't create the file")
                    try {
                        resolver.openOutputStream(uri)!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
                        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    } finally {
                        tmp.delete()
                    }
                }
                _messages.tryEmit("Saved to ${if (item.isVideo) "Movies" else "Pictures"}/Immich")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _messages.tryEmit(e.message ?: "Download failed")
            }
        }
    }
}
