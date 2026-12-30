package com.wellsey.glimpse.data.immich

import android.content.Context
import android.net.Uri
import com.wellsey.glimpse.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

/** How Glimpse signs in to the server. */
enum class AuthKind { ApiKey, Session }

data class ImmichAccount(
    /** e.g. "http://192.168.1.20:2283" — no trailing slash, no "/api". */
    val server: String,
    val token: String,
    val kind: AuthKind,
    val userName: String,
    val email: String,
)

/** One photo or video on the Immich server. */
data class ImmichAsset(
    val id: String,
    val isVideo: Boolean,
    val fileName: String,
    val mimeType: String,
    /** Milliseconds since epoch (UTC) when the photo was taken. */
    val takenAt: Long,
    val durationMs: Long,
    val isFavorite: Boolean,
    val width: Int,
    val height: Int,
)

class ImmichException(message: String) : IOException(message)

/**
 * Talks to an Immich server through its REST API. Sign-in details are kept in the app's
 * private storage; images and videos get the same credentials added automatically
 * (see [ImmichAuthInterceptor]).
 */
object Immich {
    private lateinit var prefs: android.content.SharedPreferences
    private val _account = MutableStateFlow<ImmichAccount?>(null)
    val account: StateFlow<ImmichAccount?> = _account.asStateFlow()

    /** Asset ids by the numeric id Glimpse's grid and viewer use. */
    private val ids = java.util.concurrent.ConcurrentHashMap<Long, String>()

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(ImmichAuthInterceptor)
            .build()
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("immich", Context.MODE_PRIVATE)
        val server = prefs.getString("server", null)
        val token = prefs.getString("token", null)
        if (server != null && token != null) {
            _account.value = ImmichAccount(
                server = server,
                token = token,
                kind = runCatching { AuthKind.valueOf(prefs.getString("kind", "ApiKey")!!) }.getOrDefault(AuthKind.ApiKey),
                userName = prefs.getString("userName", "").orEmpty(),
                email = prefs.getString("email", "").orEmpty(),
            )
        }
    }

    val isConnected: Boolean get() = _account.value != null

    // ---------------------------------------------------------------- sign in / out

    /** Turns what the user typed into "scheme://host[:port]" (adds http:// and strips "/api"). */
    fun normaliseServer(input: String): String? {
        var s = input.trim().trimEnd('/')
        if (s.isEmpty()) return null
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
        if (s.endsWith("/api", true)) s = s.dropLast(4)
        return s.toHttpUrlOrNull()?.let { s.trimEnd('/') }
    }

    /** Checks the address really is an Immich server. */
    suspend fun ping(server: String) = withContext(Dispatchers.IO) {
        val body = try {
            plain.newCall(Request.Builder().url("$server/api/server/ping").build()).execute().use { r ->
                if (!r.isSuccessful) throw ImmichException("That address answered, but it doesn't look like Immich (error ${r.code}).")
                r.body?.string().orEmpty()
            }
        } catch (e: ImmichException) {
            throw e
        } catch (e: javax.net.ssl.SSLException) {
            throw ImmichException("Secure connection failed. If your server uses http, start the address with http://")
        } catch (e: IOException) {
            throw ImmichException("Couldn't reach $server. Check the address and that your phone can see the server.")
        }
        if (!body.contains("pong")) throw ImmichException("That address answered, but it doesn't look like Immich.")
    }

    suspend fun connectWithApiKey(serverInput: String, key: String): ImmichAccount {
        val server = normaliseServer(serverInput) ?: throw ImmichException("Enter your server address")
        if (key.isBlank()) throw ImmichException("Enter an API key")
        ping(server)
        val trial = ImmichAccount(server, key.trim(), AuthKind.ApiKey, "", "")
        val me = getJson(trial, "/users/me") as JSONObject
        return save(trial.copy(userName = me.optString("name"), email = me.optString("email")))
    }

    suspend fun connectWithPassword(serverInput: String, email: String, password: String): ImmichAccount {
        val server = normaliseServer(serverInput) ?: throw ImmichException("Enter your server address")
        if (email.isBlank() || password.isEmpty()) throw ImmichException("Enter your email and password")
        ping(server)
        val res = withContext(Dispatchers.IO) {
            val body = JSONObject().put("email", email.trim()).put("password", password).toString()
                .toRequestBody(JSON)
            plain.newCall(Request.Builder().url("$server/api/auth/login").post(body).build()).execute().use { r ->
                if (r.code == 401 || r.code == 400) throw ImmichException("Wrong email or password")
                if (!r.isSuccessful) throw ImmichException("Sign-in failed (error ${r.code})")
                JSONObject(r.body?.string().orEmpty())
            }
        }
        val token = res.optString("accessToken").ifBlank { throw ImmichException("The server didn't return a sign-in token") }
        return save(ImmichAccount(server, token, AuthKind.Session, res.optString("name"), res.optString("userEmail", email.trim())))
    }

    private fun save(a: ImmichAccount): ImmichAccount {
        prefs.edit()
            .putString("server", a.server).putString("token", a.token).putString("kind", a.kind.name)
            .putString("userName", a.userName).putString("email", a.email)
            .apply()
        _account.value = a
        return a
    }

    fun disconnect() {
        prefs.edit().clear().apply()
        _account.value = null
        ids.clear()
    }

    // ---------------------------------------------------------------- requests

    private val JSON = "application/json".toMediaType()

    /** A client without the auth interceptor, for sign-in. */
    private val plain: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    /** Header to send with every request to the signed-in server. */
    fun authHeader(a: ImmichAccount = _account.value ?: error("Not connected")): Pair<String, String> =
        when (a.kind) {
            AuthKind.ApiKey -> "x-api-key" to a.token
            AuthKind.Session -> "Authorization" to "Bearer ${a.token}"
        }

    fun isServerUrl(url: String): Boolean {
        val a = _account.value ?: return false
        return url.startsWith(a.server + "/", ignoreCase = true)
    }

    private fun send(a: ImmichAccount, req: Request.Builder): String {
        val (k, v) = authHeader(a)
        try {
            plain.newCall(req.header(k, v).build()).execute().use { r ->
                if (r.code == 401) throw ImmichException("Your Immich sign-in has expired. Connect again in Settings.")
                if (!r.isSuccessful) throw ImmichException("The server returned error ${r.code}")
                return r.body?.string().orEmpty()
            }
        } catch (e: ImmichException) {
            throw e
        } catch (e: IOException) {
            throw ImmichException("Can't reach your Immich server")
        }
    }

    private suspend fun getJson(a: ImmichAccount, path: String): Any = withContext(Dispatchers.IO) {
        val s = send(a, Request.Builder().url("${a.server}/api$path"))
        if (s.trimStart().startsWith("[")) JSONArray(s) else JSONObject(s)
    }

    private suspend fun postJson(a: ImmichAccount, path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(send(a, Request.Builder().url("${a.server}/api$path").post(body.toString().toRequestBody(JSON))))
    }

    private suspend fun putJson(a: ImmichAccount, path: String, body: JSONObject) = withContext(Dispatchers.IO) {
        send(a, Request.Builder().url("${a.server}/api$path").put(body.toString().toRequestBody(JSON)))
    }

    private suspend fun deleteJson(a: ImmichAccount, path: String, body: JSONObject) = withContext(Dispatchers.IO) {
        send(a, Request.Builder().url("${a.server}/api$path").delete(body.toString().toRequestBody(JSON)))
    }

    private fun need() = _account.value ?: throw ImmichException("Not connected to Immich")

    data class Page(val assets: List<ImmichAsset>, val next: Int?, val hiddenIds: Set<String>)

    /** One page of the timeline, newest first. Pages start at 1. */
    suspend fun timeline(page: Int, size: Int = 500): Page = searchMetadata(JSONObject(), page, size)

    /** Any metadata search ([filters] e.g. personIds, city, albumIds), newest first. */
    suspend fun searchMetadata(filters: JSONObject, page: Int, size: Int = 500): Page {
        val body = JSONObject(filters.toString()).put("page", page).put("size", size).put("order", "desc").put("withExif", true)
        return pageOf(postJson(need(), "/search/metadata", body))
    }

    /** Search by description ("dog on a beach") using the server's machine learning. */
    suspend fun smartSearch(query: String, page: Int, size: Int = 200): Page =
        pageOf(postJson(need(), "/search/smart", JSONObject().put("query", query).put("page", page).put("size", size).put("withExif", true)))

    private fun pageOf(res: JSONObject): Page {
        val block = res.optJSONObject("assets") ?: JSONObject()
        val arr = block.optJSONArray("items") ?: JSONArray()
        val (out, motionParts) = parseList(arr)
        val next = block.opt("nextPage")?.toString()?.toIntOrNull()
        return Page(out, next, motionParts)
    }

    /** Parses a list of assets, leaving out archived, locked and hidden (live-photo video) items like Immich's own timeline. */
    private fun parseList(arr: JSONArray): Pair<List<ImmichAsset>, Set<String>> {
        val out = ArrayList<ImmichAsset>(arr.length())
        val motionParts = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            o.optString("livePhotoVideoId").takeIf { it.isNotBlank() && it != "null" }?.let { motionParts += it }
            val vis = o.optString("visibility")
            if (vis == "archive" || vis == "hidden" || vis == "locked") continue
            if (o.optBoolean("isArchived") || o.optBoolean("isTrashed")) continue
            if (o.has("isVisible") && !o.optBoolean("isVisible", true)) continue
            out += parseAsset(o) ?: continue
        }
        return out.filterNot { it.id in motionParts } to motionParts
    }

    // ---------------------------------------------------------------- people

    data class Person(val id: String, val name: String)

    suspend fun people(): List<Person> {
        val res = getJson(need(), "/people?withHidden=false&size=1000")
        val arr = (res as? JSONObject)?.optJSONArray("people") ?: (res as? JSONArray) ?: JSONArray()
        val out = ArrayList<Person>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("isHidden")) continue
            out += Person(o.optString("id"), o.optString("name"))
        }
        return out
    }

    fun personThumbnailUrl(id: String) = "${need().server}/api/people/$id/thumbnail"

    suspend fun personAssets(id: String, page: Int) =
        searchMetadata(JSONObject().put("personIds", JSONArray().put(id)), page)

    suspend fun renamePerson(id: String, name: String) {
        putJson(need(), "/people/$id", JSONObject().put("name", name))
    }

    // ---------------------------------------------------------------- albums

    data class Album(val id: String, val name: String, val coverId: String?, val count: Int, val shared: Boolean)

    suspend fun albums(): List<Album> {
        val arr = getJson(need(), "/albums") as? JSONArray ?: JSONArray()
        val out = ArrayList<Album>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += Album(
                id = o.optString("id"),
                name = o.optString("albumName").ifBlank { "Untitled" },
                coverId = o.optString("albumThumbnailAssetId").takeIf { it.isNotBlank() && it != "null" },
                count = o.optInt("assetCount"),
                shared = o.optBoolean("shared"),
            )
        }
        return out.sortedBy { it.name.lowercase() }
    }

    suspend fun albumAssets(id: String): List<ImmichAsset> {
        val res = getJson(need(), "/albums/$id?withoutAssets=false") as JSONObject
        val arr = res.optJSONArray("assets")
        if (arr != null && arr.length() > 0) return parseList(arr).first.sortedByDescending { it.takenAt }
        if (res.optInt("assetCount") == 0) return emptyList()
        // Newer servers leave the list out of the album itself: search for it instead.
        val all = ArrayList<ImmichAsset>()
        var page: Int? = 1
        while (page != null) {
            val p = searchMetadata(JSONObject().put("albumIds", JSONArray().put(id)), page, 1000)
            all += p.assets
            page = p.next
        }
        return all
    }

    /** Creates an album (optionally with photos in it) and returns its id. */
    suspend fun createAlbum(name: String, assetIds: List<String>): String {
        val body = JSONObject().put("albumName", name)
        if (assetIds.isNotEmpty()) body.put("assetIds", JSONArray(assetIds))
        return postJson(need(), "/albums", body).optString("id")
    }

    suspend fun addToAlbum(albumId: String, assetIds: List<String>) {
        putJson(need(), "/albums/$albumId/assets", JSONObject().put("ids", JSONArray(assetIds)))
    }

    suspend fun removeFromAlbum(albumId: String, assetIds: List<String>) {
        deleteJson(need(), "/albums/$albumId/assets", JSONObject().put("ids", JSONArray(assetIds)))
    }

    // ---------------------------------------------------------------- places

    data class City(val name: String, val country: String, val coverId: String)
    data class MapPoint(val id: String, val lat: Double, val lon: Double)

    suspend fun cities(): List<City> {
        val arr = getJson(need(), "/search/cities") as? JSONArray ?: JSONArray()
        val out = ArrayList<City>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val exif = o.optJSONObject("exifInfo") ?: continue
            val city = exif.optString("city").takeIf { it.isNotBlank() && it != "null" } ?: continue
            out += City(city, exif.optString("country").takeIf { it != "null" }.orEmpty(), o.optString("id"))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    suspend fun cityAssets(city: String, page: Int) = searchMetadata(JSONObject().put("city", city), page)

    suspend fun mapMarkers(): List<MapPoint> {
        val arr = getJson(need(), "/map/markers") as? JSONArray ?: JSONArray()
        val out = ArrayList<MapPoint>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += MapPoint(o.optString("id"), o.optDouble("lat"), o.optDouble("lon"))
        }
        return out
    }

    /** Full details for a handful of assets (e.g. one bubble on the map). */
    suspend fun assets(ids: List<String>): List<ImmichAsset> = kotlinx.coroutines.coroutineScope {
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        ids.map { id ->
            async {
                gate.withPermit {
                    runCatching { getJson(need(), "/assets/$id") as JSONObject }.getOrNull()?.let(::parseAsset)
                }
            }
        }.awaitAll().filterNotNull().sortedByDescending { it.takenAt }
    }

    // ---------------------------------------------------------------- memories

    data class Memory(val title: String, val assets: List<ImmichAsset>)

    /** Today's "on this day" memories. */
    suspend fun memories(): List<Memory> {
        val today = java.time.LocalDate.now()
        val arr = getJson(need(), "/memories?for=${today}T12:00:00.000Z") as? JSONArray ?: JSONArray()
        val now = System.currentTimeMillis()
        val out = ArrayList<Memory>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val showAt = parseInstant(o.optString("showAt"))
            val hideAt = parseInstant(o.optString("hideAt"))
            val memoryAt = parseInstant(o.optString("memoryAt"))
            val current = when {
                showAt != null && hideAt != null -> now in showAt..hideAt
                memoryAt != null -> java.time.Instant.ofEpochMilli(memoryAt).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    .let { it.monthValue == today.monthValue && it.dayOfMonth == today.dayOfMonth }
                else -> true
            }
            if (!current) continue
            val assets = parseList(o.optJSONArray("assets") ?: JSONArray()).first
            if (assets.isEmpty()) continue
            val year = o.optJSONObject("data")?.optInt("year", 0) ?: 0
            val ago = if (year > 0) today.year - year else 0
            out += Memory(
                when {
                    ago == 1 -> "1 year ago"
                    ago > 1 -> "$ago years ago"
                    else -> "Memory"
                },
                assets,
            )
        }
        return out.sortedBy { it.title }
    }

    // ---------------------------------------------------------------- deleting

    /** Moves assets to Immich's trash (restorable from Immich for 30 days by default). */
    suspend fun trash(ids: List<String>) {
        if (ids.isEmpty()) return
        deleteJson(need(), "/assets", JSONObject().put("ids", JSONArray(ids)).put("force", false))
    }

    // ---------------------------------------------------------------- favourites

    suspend fun setFavourite(ids: List<String>, favourite: Boolean) {
        putJson(need(), "/assets", JSONObject().put("ids", JSONArray(ids)).put("isFavorite", favourite))
    }

    private fun parseAsset(o: JSONObject): ImmichAsset? {
        val id = o.optString("id").ifBlank { return null }
        val exif = o.optJSONObject("exifInfo")
        val taken = parseInstant(o.optString("fileCreatedAt"))
            ?: parseInstant(o.optString("localDateTime")) ?: 0L
        var w = o.optInt("width", 0)
        var h = o.optInt("height", 0)
        if (w == 0 || h == 0) {
            w = exif?.optInt("exifImageWidth", 0) ?: 0
            h = exif?.optInt("exifImageHeight", 0) ?: 0
        }
        return ImmichAsset(
            id = id,
            isVideo = o.optString("type") == "VIDEO",
            fileName = o.optString("originalFileName").ifBlank { id },
            mimeType = o.optString("originalMimeType").ifBlank { if (o.optString("type") == "VIDEO") "video/mp4" else "image/jpeg" },
            takenAt = taken,
            durationMs = parseDuration(o.optString("duration")),
            isFavorite = o.optBoolean("isFavorite"),
            width = w,
            height = h,
        )
    }

    private fun parseInstant(s: String?): Long? =
        s?.takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    /** "0:01:23.456000" → milliseconds. */
    private fun parseDuration(s: String?): Long {
        if (s.isNullOrBlank() || s == "null") return 0
        val parts = s.split(":")
        if (parts.size != 3) return 0
        val h = parts[0].toLongOrNull() ?: 0
        val m = parts[1].toLongOrNull() ?: 0
        val sec = parts[2].toDoubleOrNull() ?: 0.0
        return (h * 3600 + m * 60) * 1000 + (sec * 1000).toLong()
    }

    // ---------------------------------------------------------------- backup

    /**
     * Asks the server which of these files it already has. [checks] is (our id, SHA-1 hex).
     * Returns the ids the server already has.
     */
    suspend fun alreadyOnServer(checks: List<Pair<String, String>>): Set<String> {
        if (checks.isEmpty()) return emptySet()
        val arr = JSONArray()
        checks.forEach { (id, sum) -> arr.put(JSONObject().put("id", id).put("checksum", sum)) }
        val res = postJson(need(), "/assets/bulk-upload-check", JSONObject().put("assets", arr))
        val results = res.optJSONArray("results") ?: return emptySet()
        val out = HashSet<String>()
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            if (r.optString("action") == "reject" && r.optString("reason") == "duplicate") out += r.optString("id")
        }
        return out
    }

    /** Uploads one file. Returns true if it was new to the server, false if it was a duplicate. */
    suspend fun upload(
        context: Context,
        file: LocalFile,
        sha1: String,
        deviceId: String,
        favourite: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val a = need()
        val resolver = context.contentResolver
        val stream = object : okhttp3.RequestBody() {
            override fun contentType() = file.mime.toMediaTypeOrNull()
            override fun contentLength() = if (file.size > 0) file.size else -1
            override fun writeTo(sink: okio.BufferedSink) {
                resolver.openInputStream(file.uri)?.use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                    }
                } ?: throw IOException("Couldn't read ${file.name}")
            }
        }
        val created = Instant.ofEpochMilli(file.takenAt).toString()
        val modified = Instant.ofEpochMilli(file.modifiedSec * 1000).toString()
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("deviceAssetId", "glimpse-${file.id}-${file.modifiedSec}")
            .addFormDataPart("deviceId", deviceId)
            .addFormDataPart("fileCreatedAt", created)
            .addFormDataPart("fileModifiedAt", modified)
            .addFormDataPart("filename", file.name)
            .addFormDataPart("isFavorite", favourite.toString())
            .apply { if (file.durationMs > 0) addFormDataPart("duration", formatDuration(file.durationMs)) }
            .addFormDataPart("assetData", file.name, stream)
            .build()
        val (k, v) = authHeader(a)
        val req = Request.Builder().url("${a.server}/api/assets")
            .header(k, v)
            .header("x-immich-checksum", sha1)
            .post(body)
            .build()
        try {
            uploadClient.newCall(req).execute().use { r ->
                if (r.code == 401) throw ImmichException("Your Immich sign-in has expired. Connect again in Settings.")
                if (!r.isSuccessful) throw ImmichException("Upload of ${file.name} failed (error ${r.code})")
                val json = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
                json?.optString("status") != "duplicate"
            }
        } catch (e: ImmichException) {
            throw e
        } catch (e: IOException) {
            throw ImmichException("Lost connection to your Immich server")
        }
    }

    /** Uploads can take a while for big videos. */
    private val uploadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES)
            .readTimeout(5, TimeUnit.MINUTES)
            .build()
    }

    private fun formatDuration(ms: Long): String {
        val h = ms / 3_600_000
        val m = (ms / 60_000) % 60
        val sec = (ms / 1000) % 60
        val frac = ms % 1000
        return "%d:%02d:%02d.%03d000".format(h, m, sec, frac)
    }

    // ---------------------------------------------------------------- URLs and grid items

    fun thumbnailUrl(id: String, big: Boolean): String =
        "${need().server}/api/assets/$id/thumbnail?size=${if (big) "preview" else "thumbnail"}"

    fun originalUrl(id: String) = "${need().server}/api/assets/$id/original"
    fun playbackUrl(id: String) = "${need().server}/api/assets/$id/video/playback"

    /** The Immich id inside one of our asset URLs, if it is one. */
    fun assetIdOf(uri: Uri): String? {
        val seg = uri.pathSegments
        val i = seg.indexOf("assets")
        return if (i >= 0 && i + 1 < seg.size) seg[i + 1] else null
    }

    fun assetIdOf(item: MediaItem): String? = ids[item.id] ?: if (item.isRemote) assetIdOf(item.uri) else null

    /** The numeric id Glimpse uses for an Immich asset id. */
    fun numericId(id: String): Long =
        runCatching { UUID.fromString(id).let { it.mostSignificantBits xor it.leastSignificantBits } }
            .getOrElse { id.hashCode().toLong() }

    /** Favourites on the server, by numeric id (kept up to date as pages load and hearts are tapped). */
    val favourites = MutableStateFlow<Set<Long>>(emptySet())

    fun noteFavourites(assets: List<ImmichAsset>) {
        if (assets.isEmpty()) return
        val on = assets.filter { it.isFavorite }.map { numericId(it.id) }
        val off = assets.filterNot { it.isFavorite }.map { numericId(it.id) }.toSet()
        favourites.value = favourites.value - off + on
    }

    /** Wraps an asset as a [MediaItem] so the normal grid, photo view and video player can show it. */
    fun toMediaItem(a: ImmichAsset): MediaItem {
        val numeric = numericId(a.id)
        ids[numeric] = a.id
        val uri = Uri.parse(if (a.isVideo) playbackUrl(a.id) else thumbnailUrl(a.id, big = true))
        return MediaItem(
            id = numeric,
            uri = uri,
            name = a.fileName,
            mimeType = a.mimeType,
            dateTaken = a.takenAt,
            dateModified = 0,
            size = 0,
            width = a.width,
            height = a.height,
            durationMs = a.durationMs,
            bucketId = -1,
            bucketName = "Immich",
            relativePath = "",
            isVideo = a.isVideo,
            isExternal = true,
        )
    }

    /** Downloads the original file into [dir]. */
    suspend fun downloadOriginal(id: String, name: String, dir: File): File = withContext(Dispatchers.IO) {
        val a = need()
        val (k, v) = authHeader(a)
        val f = File(dir.apply { mkdirs() }, name.replace('/', '_'))
        try {
            plain.newCall(Request.Builder().url(originalUrl(id)).header(k, v).build()).execute().use { r ->
                if (!r.isSuccessful) throw ImmichException("Download failed (error ${r.code})")
                r.body!!.byteStream().use { input -> f.outputStream().use { input.copyTo(it) } }
            }
        } catch (e: ImmichException) {
            throw e
        } catch (e: IOException) {
            throw ImmichException("Can't reach your Immich server")
        }
        f
    }
}

/** True for a photo or video that lives on the Immich server rather than the phone. */
val MediaItem.isRemote: Boolean get() = uri.scheme == "http" || uri.scheme == "https"
