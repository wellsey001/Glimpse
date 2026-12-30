package com.wellsey.glimpse.data.immich

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.wellsey.glimpse.MainActivity
import com.wellsey.glimpse.R
import com.wellsey.glimpse.data.FavoritesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Something changed (new photos, or the periodic check): start a backup run. */
class BackupTriggerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (Backup.settings.value.enabled && Immich.isConnected) Backup.runNow(applicationContext, manual = false)
        return Result.success()
    }
}

/** Uploads everything in the chosen folders that the server doesn't have yet. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val ctx = context.applicationContext
    private val notifications = ctx.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result {
        val settings = Backup.settings.value
        if (!settings.enabled || !Immich.isConnected) return Result.success()

        var uploaded = 0
        try {
            val all = Backup.localFiles(ctx, settings.folders)
            val done = withContext(Dispatchers.IO) { Backup.doneKeys(ctx) }
            val todo = all.filter { it.key !in done }
            if (todo.isEmpty()) {
                Backup.finished(ctx, 0, null)
                Backup.armWatch(ctx)
                return Result.success()
            }

            runCatching { setForeground(foreground(0, todo.size, "")) }
            val favourites = FavoritesStore(ctx).ids.value
            val deviceId = Backup.deviceId(ctx)
            var processed = 0

            for (batch in todo.chunked(40)) {
                if (isStopped) break
                // 1. Fingerprint each file, then ask the server which ones it already has.
                val sums = LinkedHashMap<LocalFile, String>()
                for (f in batch) {
                    if (isStopped) break
                    Backup.progress(processed, todo.size, "Checking ${f.name}")
                    sha1(f)?.let { sums[f] = it }
                }
                val have = Immich.alreadyOnServer(sums.map { (f, sum) -> f.key to sum })
                Backup.markDone(ctx, have)
                processed += sums.keys.count { it.key in have }

                // 2. Upload the rest.
                for ((f, sum) in sums) {
                    if (isStopped) break
                    if (f.key in have) continue
                    Backup.progress(processed, todo.size, f.name)
                    runCatching { setForeground(foreground(processed, todo.size, f.name)) }
                    if (Immich.upload(ctx, f, sum, deviceId, f.id in favourites)) uploaded++
                    Backup.markDone(ctx, listOf(f.key))
                    processed++
                }
                Backup.progress(processed, todo.size, "")
            }
            Backup.finished(ctx, uploaded, null)
            if (uploaded > 0) notifyDone(uploaded)
            Backup.armWatch(ctx)
            return Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) {
                Backup.finished(ctx, uploaded, null)
                throw e
            }
            Backup.finished(ctx, uploaded, e.message ?: "Backup failed")
            Backup.armWatch(ctx)
            // Server unreachable or similar: try again later (WorkManager backs off).
            return if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    private suspend fun sha1(f: LocalFile): String? = withContext(Dispatchers.IO) {
        runCatching {
            val md = MessageDigest.getInstance("SHA-1")
            ctx.contentResolver.openInputStream(f.uri)?.use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            } ?: return@runCatching null
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    // ---------------------------------------------------------------- notifications

    private fun channel() {
        if (notifications.getNotificationChannel(CHANNEL) == null) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Immich backup", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress while photos are backed up to Immich"
                }
            )
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun foreground(done: Int, total: Int, name: String): ForegroundInfo {
        channel()
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Backing up to Immich")
            .setContentText(if (name.isBlank()) "$done of $total" else "$done of $total · $name")
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .build()
        return ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun notifyDone(count: Int) {
        channel()
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Backup complete")
            .setContentText(if (count == 1) "1 photo or video backed up to Immich" else "$count photos and videos backed up to Immich")
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        runCatching { notifications.notify(DONE_ID, n) }
    }

    private companion object {
        const val CHANNEL = "backup"
        const val NOTIFICATION_ID = 4101
        const val DONE_ID = 4102
    }
}
