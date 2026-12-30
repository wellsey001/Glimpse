package com.wellsey.glimpse.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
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
import java.nio.FloatBuffer
import kotlin.math.sqrt

/** One face in one photo: where it is (0..1) and its fingerprint (8-bit, 512 numbers). */
class FaceRecord(val mediaId: Long, val box: RectF, val vector: ByteArray)

/** A group of faces that look like the same person. */
data class PersonGroup(val key: String, val name: String, val cover: FaceRecord, val mediaIds: List<Long>, val faces: Int)

/** Turns an aligned face into a fingerprint, using InsightFace's small recognition model. */
class FaceEmbedder : AutoCloseable {
    private val session: OrtSession = Models.session(AiFeature.People, "face.onnx")

    fun embed(src: Bitmap, points: List<PointF>): FloatArray {
        val aligned = align(src, points)
        val px = IntArray(112 * 112)
        aligned.getPixels(px, 0, 112, 0, 0, 112, 112)
        aligned.recycle()
        val plane = 112 * 112
        val data = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = px[i]
            data[i] = (((p shr 16) and 0xff) - 127.5f) / 127.5f
            data[plane + i] = (((p shr 8) and 0xff) - 127.5f) / 127.5f
            data[2 * plane + i] = ((p and 0xff) - 127.5f) / 127.5f
        }
        val t = OnnxTensor.createTensor(Models.env, FloatBuffer.wrap(data), longArrayOf(1, 3, 112, 112))
        try {
            session.run(mapOf(session.inputNames.first() to t)).use { r ->
                @Suppress("UNCHECKED_CAST")
                val v = (r.get(0).value as Array<FloatArray>)[0]
                return Clip.normalise(v)
            }
        } finally {
            t.close()
        }
    }

    override fun close() = session.close()

    companion object {
        /** Where the eyes, nose and mouth corners sit in a standard 112 × 112 face. */
        private val TEMPLATE = floatArrayOf(
            38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f,
        )

        /** Rotates, scales and crops so the face lines up with [TEMPLATE]. */
        fun align(src: Bitmap, raw: List<PointF>): Bitmap {
            // Image-left eye first, then image-right; same for the mouth corners.
            val eyes = raw.take(2).sortedBy { it.x }
            val mouth = raw.drop(3).take(2).sortedBy { it.x }
            val pts = listOf(eyes[0], eyes[1], raw[2], mouth[0], mouth[1])
            var mx = 0f; var my = 0f; var nx = 0f; var ny = 0f
            for (i in 0 until 5) { mx += pts[i].x; my += pts[i].y; nx += TEMPLATE[i * 2]; ny += TEMPLATE[i * 2 + 1] }
            mx /= 5; my /= 5; nx /= 5; ny /= 5
            var a = 0f; var b = 0f; var norm = 0f
            for (i in 0 until 5) {
                val sx = pts[i].x - mx; val sy = pts[i].y - my
                val dx = TEMPLATE[i * 2] - nx; val dy = TEMPLATE[i * 2 + 1] - ny
                a += sx * dx + sy * dy
                b += sx * dy - sy * dx
                norm += sx * sx + sy * sy
            }
            val c = a / norm; val s = b / norm
            val tx = nx - (c * mx - s * my)
            val ty = ny - (s * mx + c * my)
            val m = Matrix().apply { setValues(floatArrayOf(c, -s, tx, s, c, ty, 0f, 0f, 1f)) }
            val out = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            return out
        }
    }
}

/**
 * Faces found in the phone's photos, and the people they group into.
 * Built in the background by [PeopleWorker]; names are kept with a fingerprint so they
 * stick to the same person as more photos are added.
 */
object People {
    private lateinit var file: File
    private lateinit var namesFile: File
    private val faces = HashMap<Long, Pair<Long, List<FaceRecord>>>() // mediaId → (modified, faces)
    private var loaded = false

    /** Named people: name → fingerprint. */
    private val names = LinkedHashMap<String, FloatArray>()

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()
    private val _progress = MutableStateFlow(SmartIndex.Progress())
    val progress: StateFlow<SmartIndex.Progress> = _progress.asStateFlow()

    private const val SAME_PERSON = 0.42f
    private const val WORK = "people-index"

    fun init(c: Context) {
        file = File(c.filesDir, "faces.bin")
        namesFile = File(c.filesDir, "face_names.bin")
        if (Models.isReady(AiFeature.People)) start(c)
    }

    val ready get() = Models.isReady(AiFeature.People)

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            if (file.exists()) DataInputStream(file.inputStream().buffered()).use { input ->
                while (input.available() > 0) {
                    val id = input.readLong(); val mod = input.readLong(); val n = input.readShort().toInt()
                    val list = ArrayList<FaceRecord>(n)
                    repeat(n) {
                        val box = RectF(input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat())
                        val len = input.readShort().toInt()
                        val v = ByteArray(len); input.readFully(v)
                        list += FaceRecord(id, box, v)
                    }
                    faces[id] = mod to list
                }
            }
        }
        runCatching {
            if (namesFile.exists()) DataInputStream(namesFile.inputStream().buffered()).use { input ->
                while (input.available() > 0) {
                    val name = input.readUTF(); val len = input.readShort().toInt()
                    names[name] = FloatArray(len) { input.readFloat() }
                }
            }
        }
    }

    @Synchronized
    fun has(id: Long, mod: Long): Boolean { ensureLoaded(); return faces[id]?.first == mod }

    @Synchronized
    fun add(entries: List<Triple<Long, Long, List<Pair<RectF, FloatArray>>>>) {
        ensureLoaded()
        if (entries.isEmpty()) return
        DataOutputStream(java.io.FileOutputStream(file, true).buffered()).use { out ->
            for ((id, mod, list) in entries) {
                val recs = list.map { (box, v) -> FaceRecord(id, box, ByteArray(v.size) { (v[it] * 127f).toInt().coerceIn(-127, 127).toByte() }) }
                faces[id] = mod to recs
                out.writeLong(id); out.writeLong(mod); out.writeShort(recs.size)
                for (r in recs) {
                    out.writeFloat(r.box.left); out.writeFloat(r.box.top); out.writeFloat(r.box.right); out.writeFloat(r.box.bottom)
                    out.writeShort(r.vector.size); out.write(r.vector)
                }
            }
        }
        cache = null
        _version.value++
    }

    @Synchronized
    fun clear() {
        faces.clear(); names.clear(); file.delete(); namesFile.delete(); cache = null; _version.value++
    }

    @Synchronized
    fun faceCount(): Int { ensureLoaded(); return faces.values.sumOf { it.second.size } }

    // ---------------------------------------------------------------- grouping

    private var cache: List<PersonGroup>? = null

    /** People with at least [minFaces] photos (named people always), biggest first. */
    suspend fun groups(allowed: Set<Long>, minFaces: Int = 3): List<PersonGroup> = withContext(Dispatchers.Default) {
        val all = synchronized(this@People) {
            ensureLoaded()
            cache?.let { return@withContext filter(it, allowed, minFaces) }
            faces.values.flatMap { it.second } to names.toList()
        }
        val (records, named) = all
        // Bigger faces first: they're the clearest, so they make better group centres.
        val sorted = records.sortedByDescending { (it.box.right - it.box.left) * (it.box.bottom - it.box.top) }
        val centres = ArrayList<FloatArray>()
        val sums = ArrayList<FloatArray>()
        val members = ArrayList<MutableList<FaceRecord>>()
        val groupNames = ArrayList<String>()
        for ((name, v) in named) { centres += v.copyOf(); sums += FloatArray(v.size); members.add(ArrayList()); groupNames += name }
        for (f in sorted) {
            val v = FloatArray(f.vector.size) { f.vector[it] / 127f }
            var best = -1; var bestSim = SAME_PERSON
            for (g in centres.indices) {
                val c = centres[g]
                var s = 0f
                for (i in v.indices) s += v[i] * c[i]
                if (s > bestSim) { bestSim = s; best = g }
            }
            if (best < 0) {
                centres += v.copyOf(); sums += v.copyOf(); members.add(mutableListOf(f)); groupNames += ""
            } else {
                members[best] += f
                val sum = sums[best]
                for (i in v.indices) sum[i] += v[i]
                // Named people keep their saved fingerprint as the centre.
                if (groupNames[best].isEmpty()) centres[best] = Clip.normalise(sum)
            }
        }
        val out = members.indices.filter { members[it].isNotEmpty() }.map { g ->
            val list = members[g]
            val cover = list.first()
            PersonGroup(
                key = groupNames[g].ifEmpty { "${cover.mediaId}:${cover.box.left}" },
                name = groupNames[g],
                cover = cover,
                mediaIds = list.map { it.mediaId }.distinct(),
                faces = list.size,
            )
        }.sortedWith(compareByDescending<PersonGroup> { it.name.isNotEmpty() }.thenByDescending { it.mediaIds.size })
        synchronized(this@People) { cache = out }
        filter(out, allowed, minFaces)
    }

    private fun filter(groups: List<PersonGroup>, allowed: Set<Long>, minFaces: Int) = groups.mapNotNull { g ->
        val ids = g.mediaIds.filter { it in allowed }
        if (ids.isEmpty() || (g.name.isEmpty() && ids.size < minFaces)) null else g.copy(mediaIds = ids)
    }

    /** Names a group (or renames it). The name sticks to this person's fingerprint. */
    suspend fun rename(group: PersonGroup, name: String) = withContext(Dispatchers.IO) {
        synchronized(this@People) {
            ensureLoaded()
            if (group.name.isNotEmpty()) names.remove(group.name)
            if (name.isNotBlank()) {
                // The centre of this group's faces.
                val all = faces.values.flatMap { it.second }.filter { it.mediaId in group.mediaIds.toSet() }
                val sum = FloatArray(group.cover.vector.size)
                val coverVec = FloatArray(sum.size) { group.cover.vector[it] / 127f }
                var used = 0
                for (f in all) {
                    val v = FloatArray(sum.size) { f.vector[it] / 127f }
                    var s = 0f
                    for (i in v.indices) s += v[i] * coverVec[i]
                    if (s > SAME_PERSON) { for (i in v.indices) sum[i] += v[i]; used++ }
                }
                names[name.trim()] = if (used > 0) Clip.normalise(sum) else coverVec
            }
            DataOutputStream(namesFile.outputStream().buffered()).use { out ->
                for ((n, v) in names) { out.writeUTF(n); out.writeShort(v.size); v.forEach { out.writeFloat(it) } }
            }
            cache = null
            _version.value++
        }
    }

    // ---------------------------------------------------------------- background scanning

    fun start(c: Context) {
        if (!ready) return
        val req = OneTimeWorkRequestBuilder<PeopleWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .setRequiresCharging(SmartIndex.chargingOnly.value)
                    .build()
            )
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }

    fun stop(c: Context) {
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
        _progress.value = SmartIndex.Progress()
    }

    internal fun setProgress(p: SmartIndex.Progress) { _progress.value = p }
}

/** Finds and fingerprints faces in photos that haven't been looked at yet. */
class PeopleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val ctx = context.applicationContext

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        if (!People.ready) return@withContext Result.success()
        val todo = SmartIndex.allMedia(ctx).filter { !it.third && !People.has(it.first, it.second) }
        if (todo.isEmpty()) return@withContext Result.success()
        runCatching { setForeground(info(0, todo.size)) }
        val embedder = try { FaceEmbedder() } catch (e: Exception) { return@withContext Result.failure() }
        try {
            val batch = ArrayList<Triple<Long, Long, List<Pair<RectF, FloatArray>>>>()
            for ((i, t) in todo.withIndex()) {
                if (isStopped) break
                val (id, mod, _) = t
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val bmp = runCatching { ctx.contentResolver.loadThumbnail(uri, Size(1024, 1024), null) }.getOrNull()
                val found = ArrayList<Pair<RectF, FloatArray>>()
                if (bmp != null) {
                    val list = runCatching { Faces.find(bmp, landmarks = true) }.getOrDefault(emptyList())
                    for (f in list) {
                        if (f.landmarks.size != 5) continue
                        if ((f.box.right - f.box.left) * bmp.width < 36) continue // too small to recognise
                        runCatching { embedder.embed(bmp, f.landmarks) }.getOrNull()?.let { found += f.box to it }
                    }
                    bmp.recycle()
                }
                batch += Triple(id, mod, found)
                if (batch.size >= 24) { People.add(batch); batch.clear() }
                if (i % 8 == 0) {
                    People.setProgress(SmartIndex.Progress(true, i, todo.size))
                    if (i % 64 == 0) runCatching { setForeground(info(i, todo.size)) }
                }
            }
            People.add(batch)
        } finally {
            embedder.close()
            People.setProgress(SmartIndex.Progress())
        }
        Result.success()
    }

    private fun info(done: Int, total: Int): ForegroundInfo {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "People", NotificationManager.IMPORTANCE_MIN))
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Finding people in your photos")
            .setContentText("$done of $total")
            .setProgress(total, done, false)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(4301, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private companion object {
        const val CHANNEL = "people-index"
    }
}
