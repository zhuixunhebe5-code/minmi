package com.localmusic.data

/** 手机里的一首音频 */
data class Song(
    val id: Long = 0L,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val duration: Long = 0L,
    val path: String = "",
    val uri: String = "",
    val size: Long = 0L,
    val dateAdded: Long = 0L
) {
    val durationText: String get() = formatDuration(duration)
    val subtitle: String get() = if (artist.isBlank()) album.ifBlank { "未知歌手" } else artist

    companion object {
        fun formatDuration(ms: Long): String {
            val total = (ms / 1000).coerceAtLeast(0)
            return "%d:%02d".format(total / 60, total % 60)
        }
    }
}
