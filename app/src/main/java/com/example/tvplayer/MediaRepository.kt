package com.example.tvplayer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.util.Locale

object MediaRepository {

    val DOC_EXTS = listOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "txt", "csv", "odt", "ods", "odp", "rtf", "md", "json", "xml", "log"
    )

    fun load(context: Context, kind: Kind): List<MediaFile> {
        val collection: Uri
        val projection = arrayListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE
        )
        var selection: String? = null
        var args: Array<String>? = null
        val order: String
        var hasDuration = false

        when (kind) {
            Kind.VIDEO -> {
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                projection.add(MediaStore.Video.Media.DURATION)
                hasDuration = true
                order = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            }
            Kind.MUSIC -> {
                collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                projection.add(MediaStore.Audio.Media.DURATION)
                hasDuration = true
                order = "${MediaStore.MediaColumns.DISPLAY_NAME} ASC"
            }
            Kind.PHOTO -> {
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                order = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            }
            else -> {
                collection = MediaStore.Files.getContentUri("external")
                selection = DOC_EXTS.joinToString(" OR ") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" }
                args = DOC_EXTS.map { "%.$it" }.toTypedArray()
                order = "${MediaStore.MediaColumns.DISPLAY_NAME} ASC"
            }
        }

        val result = mutableListOf<MediaFile>()
        try {
            context.contentResolver.query(
                collection, projection.toTypedArray(), selection, args, order
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val durCol = if (hasDuration) c.getColumnIndex("duration") else -1
                while (c.moveToNext()) {
                    val name = c.getString(nameCol) ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    val uri = ContentUris.withAppendedId(collection, c.getLong(idCol))
                    val badge = if (durCol >= 0) formatDuration(c.getLong(durCol)) else ext.uppercase(Locale.ROOT)
                    result += MediaFile(
                        title = name.substringBeforeLast('.'),
                        subtitle = formatSize(c.getLong(sizeCol)),
                        badge = badge,
                        uri = uri,
                        kind = kind,
                        ext = ext
                    )
                }
            }
        } catch (e: Exception) {
            // permission missing or provider problem: return what we have
        }
        return result
    }

    private fun formatDuration(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%d:%02d", m, sec)
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format(Locale.US, "%d KB", bytes / 1024)
        else -> "$bytes B"
    }
}
