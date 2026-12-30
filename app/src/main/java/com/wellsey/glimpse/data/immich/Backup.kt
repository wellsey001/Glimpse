package com.wellsey.glimpse.data.immich

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit

/** A photo or video on the phone that may need backing up. */
data class LocalFile(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val takenAt: Long,
    val modifiedSec: Long,
    val durationMs: Long,
    val bucketId: Long,
) {
    /** Changes when the file is edited, so an edited photo is backed up again (as Immich's app does). */
    val key: String get() = "$id:$modifiedSec"
}

data class BackupStatus(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val current: String = "",
    /** Milliseconds since epoch of the last finished run (0 = never). */
    val lastRun: Long = 0,
    val lastUploaded: Int = 0,
    val lastError: String? = null,
)

/**
 * Backup of chosen phone folders to Immich. Settings live here; the work itself is
 * done by [BackupWorker] in the background through WorkManager.
 */
object Backup {
    private const val RUN = "immich-backup-run"
    private const val WATCH = "immich-backup-watch"
    private const val PERIODIC = "immich-backup-periodic"

    private fun prefs(c: Context) = c.getSharedPreferences("backup", Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(BackupStatus())
    val status: StateFlow<BackupStatus> = _status.asStateFlow()

    private val _settings = MutableStateFlow(BackupSettings())
    val settings: StateFlow<BackupSettings> = _settings.asStateFlow()

    data class BackupSettings(
        val enabled: Boolean = false,
        val folders: Set<Long> = emptySet(),
        val wifiOnly: Boolean = true,
        val chargingOnly: Boolean = false,
    )

    fun init(c: Context) {
        val p = prefs(c)
        _settings.value = BackupSettings(
            enabled = p.getBoolean("enabled", false),
            folders = p.getStringSet("folders", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
            wifiOnly = p.getBoolean("wifiOnly", true),
            chargingOnly = p.getBoolean("chargingOnly", false),
        )
        _status.value = BackupStatus(
            lastRun = p.getLong("lastRun", 0),
            lastUploaded = p.getInt("lastUploaded", 0),
            lastError = p.getString("lastError", null),
        )
        if (_settings.value.enabled) schedule(c)
    }

    fun update(c: Context, change: (BackupSettings) -> BackupSettings) {
        val next = change(_settings.value)
        _settings.value = next
        prefs(c).edit()
            .putBoolean("enabled", next.enabled)
            .putStringSet("folders", next.folders.map { it.toString() }.toSet())
            .putBoolean("wifiOnly", next.wifiOnly)
            .putBoolean("chargingOnly", next.chargingOnly)
            .apply()
        if (next.enabled) {
            schedule(c)
            runNow(c, manual = false)
        } else {
            cancel(c)
        }
    }

    /** A stable id for this phone, sent to Immich with every upload. */
    fun deviceId(c: Context): String {
        val p = prefs(c)
        return p.getString("deviceId", null) ?: ("glimpse-" + UUID.randomUUID()).also {
            p.edit().putString("deviceId", it).apply()
        }
    }

    // ---------------------------------------------------------------- scheduling

    private fun constraints(manual: Boolean): Constraints {
        val s = _settings.value
        return Constraints.Builder()
            .setRequiredNetworkType(if (s.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(!manual && s.chargingOnly)
            .build()
    }

    /** Starts a backup run (if one isn't already going). */
    fun runNow(c: Context, manual: Boolean = true) {
        val req = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraints(manual))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(RUN, ExistingWorkPolicy.KEEP, req)
    }

    /** A check every few hours, and a run soon after new photos or videos appear. */
    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        val periodic = PeriodicWorkRequestBuilder<BackupTriggerWorker>(Duration.ofHours(4)).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, periodic)
        armWatch(c)
    }

    /** Wakes up when the phone's photo library changes (re-armed after each run). */
    fun armWatch(c: Context) {
        if (!_settings.value.enabled) return
        val watch = OneTimeWorkRequestBuilder<BackupTriggerWorker>()
            .setConstraints(
                Constraints.Builder()
                    .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                    .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                    .setTriggerContentUpdateDelay(Duration.ofSeconds(20))
                    .setTriggerContentMaxDelay(Duration.ofMinutes(2))
                    .build()
            )
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork(WATCH, ExistingWorkPolicy.REPLACE, watch)
    }

    fun cancel(c: Context) {
        val wm = WorkManager.getInstance(c)
        wm.cancelUniqueWork(RUN)
        wm.cancelUniqueWork(WATCH)
        wm.cancelUniqueWork(PERIODIC)
        _status.value = _status.value.copy(running = false)
    }

    // ---------------------------------------------------------------- progress

    internal fun progress(done: Int, total: Int, current: String) {
        _status.value = _status.value.copy(running = true, done = done, total = total, current = current)
    }

    internal fun finished(c: Context, uploaded: Int, error: String?) {
        val now = System.currentTimeMillis()
        _status.value = _status.value.copy(running = false, current = "", lastRun = now, lastUploaded = uploaded, lastError = error)
        prefs(c).edit().putLong("lastRun", now).putInt("lastUploaded", uploaded).putString("lastError", error).apply()
    }

    // ---------------------------------------------------------------- what's been backed up

    private fun doneFile(c: Context) = File(c.filesDir, "backup_done.txt")
    private var doneCache: HashSet<String>? = null

    @Synchronized
    fun doneKeys(c: Context): HashSet<String> =
        doneCache ?: HashSet<String>().also { set ->
            runCatching { doneFile(c).forEachLine { if (it.isNotBlank()) set += it } }
            doneCache = set
        }

    @Synchronized
    fun markDone(c: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val set = doneKeys(c)
        val fresh = keys.filter { set.add(it) }
        if (fresh.isNotEmpty()) doneFile(c).appendText(fresh.joinToString("\n", postfix = "\n"))
    }

    /** Forgets what has been backed up, so the next run checks everything again with the server. */
    @Synchronized
    fun forget(c: Context) {
        doneFile(c).delete()
        doneCache = null
    }

    /** Photos and videos in the chosen folders, newest first. */
    suspend fun localFiles(c: Context, folders: Set<Long>): List<LocalFile> = withContext(Dispatchers.IO) {
        if (folders.isEmpty()) return@withContext emptyList()
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val cols = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.BUCKET_ID,
        )
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND ${MediaStore.MediaColumns.BUCKET_ID} IN (${folders.joinToString(",") { "?" }}) AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        ) + folders.map { it.toString() }
        val out = ArrayList<LocalFile>()
        c.contentResolver.query(uri, cols, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cur ->
            val id = cur.getColumnIndexOrThrow(cols[0])
            val type = cur.getColumnIndexOrThrow(cols[1])
            val name = cur.getColumnIndexOrThrow(cols[2])
            val mime = cur.getColumnIndexOrThrow(cols[3])
            val size = cur.getColumnIndexOrThrow(cols[4])
            val taken = cur.getColumnIndexOrThrow(cols[5])
            val modified = cur.getColumnIndexOrThrow(cols[6])
            val added = cur.getColumnIndexOrThrow(cols[7])
            val dur = cur.getColumnIndexOrThrow(cols[8])
            val bucket = cur.getColumnIndexOrThrow(cols[9])
            while (cur.moveToNext()) {
                val isVideo = cur.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val rowId = cur.getLong(id)
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val mod = cur.getLong(modified)
                out += LocalFile(
                    id = rowId,
                    uri = android.content.ContentUris.withAppendedId(base, rowId),
                    name = cur.getString(name) ?: "$rowId",
                    mime = cur.getString(mime) ?: if (isVideo) "video/mp4" else "image/jpeg",
                    size = cur.getLong(size),
                    takenAt = cur.getLong(taken).takeIf { it > 0 } ?: (cur.getLong(added) * 1000).takeIf { it > 0 } ?: mod * 1000,
                    modifiedSec = mod,
                    durationMs = if (isVideo) cur.getLong(dur) else 0,
                    bucketId = cur.getLong(bucket),
                )
            }
        }
        out
    }

    /** (backed up, total) for the chosen folders. */
    suspend fun summary(c: Context): Pair<Int, Int> {
        val files = localFiles(c, _settings.value.folders)
        val done = withContext(Dispatchers.IO) { doneKeys(c) }
        return files.count { it.key in done } to files.size
    }
}
