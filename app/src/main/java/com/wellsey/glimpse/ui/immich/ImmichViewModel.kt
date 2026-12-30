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
            Immich.account.drop(1).collect {
                _albums.value = null; _people.value = null; _cities.value = null; _markers.value = null
                _memories.value = emptyList(); _collection.value = null
                refresh()
            }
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
        loadMemories()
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
                Immich.noteFavourites(res.assets)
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

    /** Opens the viewer on the timeline. */
    fun openViewer(index: Int) {
        viewerIndex = index
        viewerFromCollection = false
    }

    /** Opens the viewer on the collection on screen (album, person, search…). */
    fun openCollectionViewer(index: Int) {
        viewerIndex = index
        viewerFromCollection = true
    }

    /** True when the viewer is showing [collection] rather than the timeline. */
    var viewerFromCollection = false

    fun say(text: String) {
        _messages.tryEmit(text)
    }

    private fun fail(e: Exception, fallback: String) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        say(e.message ?: fallback)
    }

    // ================================================================ collections (album, person, place, search…)

    sealed interface Source {
        val title: String
        data class Album(val id: String, override val title: String) : Source
        data class Person(val id: String, override val title: String) : Source
        data class City(val name: String) : Source { override val title get() = name }
        data class Search(val query: String) : Source { override val title get() = "Search" }
        data class Ids(override val title: String, val ids: List<String>) : Source
        data class Fixed(override val title: String, val assets: List<com.wellsey.glimpse.data.immich.ImmichAsset>) : Source
    }

    data class Collection(
        val source: Source,
        val items: List<MediaItem> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val next: Int? = null,
    )

    private val _collection = MutableStateFlow<Collection?>(null)
    val collection: StateFlow<Collection?> = _collection.asStateFlow()
    private var collectionJob: Job? = null

    fun openCollection(source: Source) {
        collectionJob?.cancel()
        _collection.value = Collection(source, next = 1)
        if (source is Source.Search && source.query.isBlank()) {
            _collection.value = Collection(source)
            return
        }
        if (source is Source.Fixed) {
            // Already have everything (e.g. a memory): show it straight away.
            Immich.noteFavourites(source.assets)
            _collection.value = Collection(source, items = source.assets.map(Immich::toMediaItem))
            return
        }
        loadCollection()
    }

    fun loadCollection() {
        val c = _collection.value ?: return
        val page = c.next ?: return
        if (collectionJob?.isActive == true) return
        collectionJob = viewModelScope.launch {
            _collection.value = c.copy(loading = true, error = null)
            try {
                val (assets, next) = when (val s = c.source) {
                    is Source.Album -> Immich.albumAssets(s.id) to null
                    is Source.Person -> Immich.personAssets(s.id, page).let { it.assets to it.next }
                    is Source.City -> Immich.cityAssets(s.name, page).let { it.assets to it.next }
                    is Source.Search -> Immich.smartSearch(s.query, page).let { it.assets to it.next }
                    is Source.Ids -> Immich.assets(s.ids.take(400)) to null
                    is Source.Fixed -> s.assets to null
                }
                Immich.noteFavourites(assets)
                val fresh = assets.map(Immich::toMediaItem)
                val now = _collection.value ?: return@launch
                if (now.source != c.source) return@launch
                val seen = now.items.mapTo(HashSet()) { it.id }
                _collection.value = now.copy(items = now.items + fresh.filter { seen.add(it.id) }, loading = false, next = next)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _collection.value = _collection.value?.copy(loading = false, error = e.message ?: "Couldn't load")
            }
        }
    }

    /** Runs a new smart search. */
    fun search(query: String) = openCollection(Source.Search(query.trim()))

    // ================================================================ albums

    private val _albums = MutableStateFlow<List<Immich.Album>?>(null)
    val albums: StateFlow<List<Immich.Album>?> = _albums.asStateFlow()

    fun loadAlbums() {
        viewModelScope.launch {
            try { _albums.value = Immich.albums() } catch (e: Exception) { fail(e, "Couldn't load albums"); if (_albums.value == null) _albums.value = emptyList() }
        }
    }

    fun createAlbum(name: String, items: List<MediaItem> = emptyList(), done: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                Immich.createAlbum(name.trim().ifBlank { "New album" }, items.mapNotNull(Immich::assetIdOf))
                say(if (items.isEmpty()) "Album created" else "Added ${count(items)} to \"${name.trim()}\"")
                loadAlbums()
                done()
            } catch (e: Exception) { fail(e, "Couldn't create the album") }
        }
    }

    fun addToAlbum(album: Immich.Album, items: List<MediaItem>, done: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                Immich.addToAlbum(album.id, items.mapNotNull(Immich::assetIdOf))
                say("Added ${count(items)} to \"${album.name}\"")
                loadAlbums()
                done()
            } catch (e: Exception) { fail(e, "Couldn't add to the album") }
        }
    }

    /** Moves photos out of the album on screen into another one. */
    fun moveToAlbum(album: Immich.Album, items: List<MediaItem>, done: () -> Unit = {}) {
        val from = (_collection.value?.source as? Source.Album) ?: return addToAlbum(album, items, done)
        viewModelScope.launch {
            try {
                val ids = items.mapNotNull(Immich::assetIdOf)
                Immich.addToAlbum(album.id, ids)
                Immich.removeFromAlbum(from.id, ids)
                dropFromCollection(items)
                say("Moved ${count(items)} to \"${album.name}\"")
                loadAlbums()
                done()
            } catch (e: Exception) { fail(e, "Couldn't move them") }
        }
    }

    fun removeFromAlbum(items: List<MediaItem>, done: () -> Unit = {}) {
        val from = (_collection.value?.source as? Source.Album) ?: return
        viewModelScope.launch {
            try {
                Immich.removeFromAlbum(from.id, items.mapNotNull(Immich::assetIdOf))
                dropFromCollection(items)
                say("Removed ${count(items)} from \"${from.title}\"")
                loadAlbums()
                done()
            } catch (e: Exception) { fail(e, "Couldn't remove them") }
        }
    }

    private fun dropFromCollection(items: List<MediaItem>) {
        val gone = items.mapTo(HashSet()) { it.id }
        _collection.value = _collection.value?.let { c -> c.copy(items = c.items.filterNot { it.id in gone }) }
    }

    private fun count(items: List<MediaItem>) = if (items.size == 1) "1 item" else "${items.size} items"

    // ================================================================ people

    private val _people = MutableStateFlow<List<Immich.Person>?>(null)
    val people: StateFlow<List<Immich.Person>?> = _people.asStateFlow()

    fun loadPeople() {
        viewModelScope.launch {
            try { _people.value = Immich.people() } catch (e: Exception) { fail(e, "Couldn't load people"); if (_people.value == null) _people.value = emptyList() }
        }
    }

    fun renamePerson(person: Immich.Person, name: String) {
        viewModelScope.launch {
            try {
                Immich.renamePerson(person.id, name.trim())
                _people.value = _people.value?.map { if (it.id == person.id) it.copy(name = name.trim()) else it }
            } catch (e: Exception) { fail(e, "Couldn't rename") }
        }
    }

    // ================================================================ places

    private val _cities = MutableStateFlow<List<Immich.City>?>(null)
    val cities: StateFlow<List<Immich.City>?> = _cities.asStateFlow()
    private val _markers = MutableStateFlow<List<Immich.MapPoint>?>(null)
    val markers: StateFlow<List<Immich.MapPoint>?> = _markers.asStateFlow()

    fun loadCities() {
        viewModelScope.launch {
            try { _cities.value = Immich.cities() } catch (e: Exception) { fail(e, "Couldn't load places"); if (_cities.value == null) _cities.value = emptyList() }
        }
    }

    fun loadMarkers() {
        viewModelScope.launch {
            try { _markers.value = Immich.mapMarkers() } catch (e: Exception) { fail(e, "Couldn't load the map"); if (_markers.value == null) _markers.value = emptyList() }
        }
    }

    // ================================================================ memories

    private val _memories = MutableStateFlow<List<Immich.Memory>>(emptyList())
    val memories: StateFlow<List<Immich.Memory>> = _memories.asStateFlow()

    fun loadMemories() {
        viewModelScope.launch {
            _memories.value = runCatching { Immich.memories() }.getOrDefault(emptyList())
        }
    }

    // ================================================================ deleting

    /** Moves photos to Immich's trash and takes them off every list on screen. */
    fun delete(items: List<MediaItem>, done: () -> Unit = {}) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            try {
                Immich.trash(items.mapNotNull(Immich::assetIdOf))
                val gone = items.mapTo(HashSet()) { it.id }
                _items.value = _items.value.filterNot { it.id in gone }
                _collection.value = _collection.value?.let { c -> c.copy(items = c.items.filterNot { it.id in gone }) }
                _memories.value = _memories.value.mapNotNull { m ->
                    m.copy(assets = m.assets.filterNot { Immich.numericId(it.id) in gone }).takeIf { it.assets.isNotEmpty() }
                }
                say("Moved ${count(items)} to the Immich trash")
                if (_albums.value != null) loadAlbums()
                done()
            } catch (e: Exception) { fail(e, "Couldn't delete") }
        }
    }

    // ================================================================ favourites

    val favourites: StateFlow<Set<Long>> = Immich.favourites

    fun toggleFavourite(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val on = items.any { it.id !in favourites.value }
        viewModelScope.launch {
            try {
                Immich.setFavourite(items.mapNotNull(Immich::assetIdOf), on)
                val ids = items.map { it.id }
                Immich.favourites.value = if (on) Immich.favourites.value + ids else Immich.favourites.value - ids.toSet()
            } catch (e: Exception) { fail(e, "Couldn't change favourites") }
        }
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
