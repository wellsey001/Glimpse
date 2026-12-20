package com.wellsey.glimpse

import android.content.Context
import android.content.Intent
import android.content.ContentUris
import android.provider.MediaStore
import com.wellsey.glimpse.data.SettingsStore
import com.wellsey.glimpse.ui.screens.Access
import com.wellsey.glimpse.ui.screens.mediaAccess
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What this app adds to its link with Knock-Off. Suite.java checks who's asking. */
object SuiteHooks : SuiteBase() {
    /** Favourites are kept by photo number, and those numbers are different on another phone. */
    override fun secrets(ctx: Context): JSONObject = JSONObject().put("phone", Suite.phone(ctx))

    override fun restoreSecrets(ctx: Context, o: JSONObject) {
        if (o.optString("phone") != Suite.phone(ctx)) ctx.getSharedPreferences("favorites", Context.MODE_PRIVATE).edit().clear().commit()
    }

    override fun searches() = true

    /** Matches names, folders and dates ("June 2026"). Hidden folders stay hidden. */
    override fun search(ctx: Context, text: String): List<Suite.Hit> {
        if (mediaAccess(ctx) == Access.None) return emptyList()
        val hidden = SettingsStore(ctx).hiddenFolders.value
        val day = SimpleDateFormat("d MMMM yyyy", Locale.getDefault())
        val out = ArrayList<Suite.Hit>()
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val c = MediaStore.Files.FileColumns.MEDIA_TYPE
        ctx.contentResolver.query(
            files,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.BUCKET_ID,
                MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED, c, MediaStore.MediaColumns.MIME_TYPE),
            "$c IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})", null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { q ->
            while (q.moveToNext() && out.size < 20) {
                if (q.getLong(3) in hidden) continue
                val name = q.getString(1).orEmpty()
                val folder = q.getString(2).orEmpty()
                val taken = q.getLong(4).takeIf { it > 0 } ?: (q.getLong(5) * 1000)
                if (listOf(name, folder, day.format(Date(taken))).none { it.contains(text, ignoreCase = true) }) continue
                val video = q.getInt(6) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val uri = ContentUris.withAppendedId(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, q.getLong(0))
                out += Suite.Hit(name, folder, taken, Intent(Intent.ACTION_VIEW).setClass(ctx, MainActivity::class.java).setDataAndType(uri, q.getString(7)))
            }
        }
        return out
    }
}
