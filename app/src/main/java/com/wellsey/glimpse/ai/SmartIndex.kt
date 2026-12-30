package com.wellsey.glimpse.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.ServiceInfo
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wellsey.glimpse.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** A group of photos the phone recognised (food, pets, beaches…). */
data class Category(val label: String, val prompts: List<String>)

val CATEGORIES = listOf(
    Category("People", listOf("a photo of people", "a photo of a group of friends", "a portrait of a person")),
    Category("Selfies", listOf("a selfie", "a close-up selfie of a face")),
    Category("Food", listOf("a photo of food", "a plate of food on a table", "a meal at a restaurant")),
    Category("Drinks", listOf("a photo of drinks", "a glass of beer", "a cup of coffee", "a cocktail")),
    Category("Pets", listOf("a photo of a dog", "a photo of a cat", "a photo of a pet")),
    Category("Nature", listOf("a photo of nature", "a landscape photo", "a forest", "a field and trees")),
    Category("Beach", listOf("a photo of a beach", "the sea and sand")),
    Category("Mountains", listOf("a photo of mountains", "a mountain landscape")),
    Category("Snow", listOf("a photo of snow", "a snowy landscape")),
    Category("Sunsets", listOf("a photo of a sunset", "a sunrise sky")),
    Category("Flowers", listOf("a photo of flowers", "a close-up of a flower")),
    Category("City", listOf("a photo of a city street", "a photo of buildings", "a city skyline")),
    Category("Cars", listOf("a photo of a car", "a car on the road")),
    Category("Night", listOf("a photo taken at night", "city lights at night")),
    Category("Celebrations", listOf("a birthday party", "a celebration with balloons", "a wedding")),
    Category("Babies", listOf("a photo of a baby", "a newborn baby")),
    Category("Documents", listOf("a photo of a document", "text on a sheet of paper", "a receipt", "a letter")),
    Category("Screenshots", listOf("a screenshot of a phone screen", "a screenshot of an app")),
)

/** Catch-alls so ordinary photos don't get forced into a category. */
private val OTHER = listOf("a photo", "a blurry photo", "a photo of an object", "a photo of a room")

/**
 * The on-device search index: one MobileCLIP vector per photo or video (stored as 8-bit numbers,
 * 512 bytes each). Built in the background by [SmartIndexWorker].
 */
object SmartIndex {
    private const val DIM_GUESS = 512
    private lateinit var file: File
    private lateinit var prefs: android.content.SharedPreferences

    /** id → (dateModified, vector) */
    private val vectors = HashMap<Long, Pair<Long, ByteArray>>()
    private var loaded = false

    data class Progress(val running: Boolean = false, val done: Int = 0, val total: Int = 0)

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    /** Bumped whenever the index changes, so screens can recompute. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _chargingOnly = MutableStateFlow(false)
    val chargingOnly: StateFlow<Boolean> = _chargingOnly.asStateFlow()

    fun init(c: Context) {
        file = File(c.filesDir, "smart_index.bin")
        prefs = c.getSharedPreferences("smart", Context.MODE_PRIVATE)
        _chargingOnly.value = prefs.getBoolean("chargingOnly", false)
        if (Models.isReady(AiFeature.Search)) start(c)
    }

    fun setChargingOnly(c: Context, v: Boolean) {
        _chargingOnly.value = v
        prefs.edit().putBoolean("chargingOnly", v).apply()
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
        start(c)
    }

    val ready: Boolean get() = Models.isReady(AiFeature.Search)

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                while (input.available() > 0) {
                    val id = input.readLong()
                    val mod = input.readLong()
                    val n = input.readShort().toInt()
                    val v = ByteArray(n)
                    input.readFully(v)
                    vectors[id] = mod to v
                }
            }
        }
    }

    @Synchronized
    fun count(): Int { ensureLoaded(); return vectors.size }

    @Synchronized
    fun has(id: Long, modified: Long): Boolean {
        ensureLoaded()
        return vectors[id]?.first == modified
    }

    @Synchronized
    fun add(entries: List<Triple<Long, Long, FloatArray>>) {
        ensureLoaded()
        if (entries.isEmpty()) return
        DataOutputStream(java.io.FileOutputStream(file, true).buffered()).use { out ->
            for ((id, mod, v) in entries) {
                val q = quantise(v)
                vectors[id] = mod to q
                out.writeLong(id); out.writeLong(mod); out.writeShort(q.size); out.write(q)
            }
        }
        _version.value++
    }

    @Synchronized
    fun clear() {
        vectors.clear()
        file.delete()
        categoryCache = null
        _version.value++
    }

    private fun quantise(v: FloatArray) = ByteArray(v.size) { (v[it] * 127f).toInt().coerceIn(-127, 127).toByte() }

    private fun dot(q: FloatArray, v: ByteArray): Float {
        var s = 0f
        val n = minOf(q.size, v.size)
        for (i in 0 until n) s += q[i] * v[i]
        return s / 127f
    }

    // ---------------------------------------------------------------- search

    /** Photos best matching a description, best first, as (id, score). */
    suspend fun search(query: String, allowed: Set<Long>): List<Pair<Long, Float>> = withContext(Dispatchers.Default) {
        val q = Clip.embedText(query)
        val snapshot = synchronized(this@SmartIndex) { ensureLoaded(); vectors.entries.map { it.key to it.value.second } }
        val scored = snapshot.asSequence()
            .filter { it.first in allowed }
            .map { (id, v) -> id to dot(q, v) }
            .sortedByDescending { it.second }
            .take(400)
            .toList()
        val best = scored.firstOrNull()?.second ?: return@withContext emptyList()
        // Keep the clear matches: close to the best one, and not just noise.
        scored.filter { it.second >= maxOf(0.16f, best - 0.07f) }
    }

    // ---------------------------------------------------------------- categories

    private var categoryCache: Pair<Int, Map<String, List<Pair<Long, Float>>>>? = null
    private var labelVectors: List<FloatArray>? = null

    /** Category → photo ids (most typical first). */
    suspend fun categories(): Map<String, List<Long>> = withContext(Dispatchers.Default) {
        val v = _version.value
        categoryCache?.takeIf { it.first == v }?.let { return@withContext it.second.mapValues { e -> e.value.map { it.first } } }
        val labels = labelVectors ?: (CATEGORIES.map { c -> mean(c.prompts.map(Clip::embedText)) } +
            OTHER.map(Clip::embedText)).also { labelVectors = it }
        val snapshot = synchronized(this@SmartIndex) { ensureLoaded(); vectors.entries.map { it.key to it.value.second } }
        val out = HashMap<String, MutableList<Pair<Long, Float>>>()
        val scores = FloatArray(labels.size)
        for ((id, vec) in snapshot) {
            var max = -1e9f
            for (i in labels.indices) { scores[i] = dot(labels[i], vec) * 100f; if (scores[i] > max) max = scores[i] }
            var sum = 0f
            for (i in labels.indices) { scores[i] = kotlin.math.exp(scores[i] - max); sum += scores[i] }
            var top = 0
            for (i in labels.indices) if (scores[i] > scores[top]) top = i
            val p = scores[top] / sum
            if (top < CATEGORIES.size && p >= 0.45f) {
                out.getOrPut(CATEGORIES[top].label) { ArrayList() } += id to p
            }
        }
        val sorted = out.mapValues { (_, l) -> l.sortedByDescending { it.second } }
        categoryCache = v to sorted
        sorted.mapValues { e -> e.value.map { it.first } }
    }

    private fun mean(vs: List<FloatArray>): FloatArray {
        val out = FloatArray(vs.first().size)
        for (v in vs) for (i in v.indices) out[i] += v[i]
        return Clip.normalise(out)
    }

    // ---------------------------------------------------------------- background indexing

    private const val WORK = "smart-index"

    /** Starts (or continues) indexing in the background. */
    fun start(c: Context) {
        if (!ready) return
        val req = OneTimeWorkRequestBuilder<SmartIndexWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .setRequiresCharging(_chargingOnly.value)
                    .build()
            )
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }

    fun stop(c: Context) {
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
        _progress.value = Progress()
    }

    internal fun setProgress(p: Progress) { _progress.value = p }

    /** Ids and dates of every photo and video on the phone. */
    internal fun allMedia(c: Context): List<Triple<Long, Long, Boolean>> {
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val cols = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.Files.FileColumns.MEDIA_TYPE)
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val out = ArrayList<Triple<Long, Long, Boolean>>()
        c.contentResolver.query(uri, cols, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cur ->
            while (cur.moveToNext()) {
                out += Triple(cur.getLong(0), cur.getLong(1), cur.getInt(2) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
            }
        }
        return out
    }
}

/** Works through the photos that aren't in the search index yet. */
class SmartIndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val ctx = context.applicationContext

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        if (!SmartIndex.ready) return@withContext Result.success()
        val todo = SmartIndex.allMedia(ctx).filterNot { (id, mod, _) -> SmartIndex.has(id, mod) }
        if (todo.isEmpty()) {
            SmartIndex.setProgress(SmartIndex.Progress())
            return@withContext Result.success()
        }
        runCatching { setForeground(info(0, todo.size)) }
        val session = try { Clip.openVision() } catch (e: Exception) { return@withContext Result.failure() }
        try {
            val batch = ArrayList<Triple<Long, Long, FloatArray>>()
            for ((i, t) in todo.withIndex()) {
                if (isStopped) break
                val (id, mod, video) = t
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val bmp = runCatching { ctx.contentResolver.loadThumbnail(ContentUris.withAppendedId(base, id), Size(320, 320), null) }.getOrNull()
                if (bmp != null) {
                    runCatching { Clip.embedImage(session, bmp) }.getOrNull()?.let { batch += Triple(id, mod, it) }
                    bmp.recycle()
                }
                if (batch.size >= 32) { SmartIndex.add(batch); batch.clear() }
                if (i % 16 == 0) {
                    SmartIndex.setProgress(SmartIndex.Progress(true, i, todo.size))
                    if (i % 64 == 0) runCatching { setForeground(info(i, todo.size)) }
                }
            }
            SmartIndex.add(batch)
        } finally {
            session.close()
            SmartIndex.setProgress(SmartIndex.Progress())
        }
        Result.success()
    }

    private fun info(done: Int, total: Int): ForegroundInfo {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Smart search", NotificationManager.IMPORTANCE_MIN))
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Getting photos ready for smart search")
            .setContentText("$done of $total")
            .setProgress(total, done, false)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(4201, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private companion object {
        const val CHANNEL = "smart-index"
    }
}
