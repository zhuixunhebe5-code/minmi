package com.localmusic.data

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * 手机中的一首音频文件。
 * uri 由 MediaStore 的 _ID 拼装，播放时无需真实文件路径权限。
 */
@Parcelize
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
) : Parcelable {

    val durationText: String
        get() = formatDuration(duration)

    val subtitle: String
        get() = if (artist.isBlank()) album.ifBlank { "未知歌手" } else artist

    companion object {
        fun formatDuration(ms: Long): String {
            val totalSeconds = (ms / 1000).coerceAtLeast(0)
            return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
        }
    }
}
