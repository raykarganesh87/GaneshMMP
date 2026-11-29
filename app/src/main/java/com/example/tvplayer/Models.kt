package com.example.tvplayer

import android.net.Uri

enum class Kind(val label: String) {
    VIDEO("Videos"), MUSIC("Music"), PHOTO("Photos"), DOCUMENT("Documents")
}

data class MediaFile(
    val title: String,
    val subtitle: String,
    val badge: String,
    val uri: Uri,
    val kind: Kind,
    val ext: String
) {
    /** Real file name including the extension. */
    fun fileName(): String = if (ext.isEmpty()) title else "$title.$ext"
}

/** Holds the list currently shown so viewers/players can step through it. */
object Session {
    var items: List<MediaFile> = emptyList()
}
