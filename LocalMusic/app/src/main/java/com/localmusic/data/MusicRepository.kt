package com.localmusic.data

import android.content.ContentUris
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.util.concurrent.Executors

/**
 * 扫描手机里所有音频文件，只保留时长 >= minDurationMs 的条目。
 * 结果按标题排序，去重（同一文件可能被多个目录索引）。
 */
object MusicRepository {

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun scan(context: Context, minDurationMs: Long, callback: (List<Song>) -> Unit) {
        val appContext = context.applicationContext
        executor.execute {
            val result = query(appContext, minDurationMs)
            main.post { callback(result) }
        }
    }

    private fun query(context: Context, minDurationMs: Long): List<Song> {
        val songs = mutableListOf<Song>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED
        )
        val selection =
            "${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.SIZE} > 0"
        val args = arrayOf(minDurationMs.toString())

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

                val seen = HashSet<String>()
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val path = cursor.getString(dataCol) ?: continue
                    if (!seen.add(path)) continue
                    val duration = cursor.getLong(durationCol)
                    if (duration < minDurationMs) continue

                    val rawTitle = cursor.getString(titleCol)
                    val title = if (rawTitle.isNullOrBlank()) {
                        path.substringAfterLast('/')
                    } else rawTitle
                    val artist = cursor.getString(artistCol)
                        ?.takeIf { it != MediaStore.UNKNOWN_STRING && it.isNotBlank() }
                        ?: "未知歌手"

                    songs.add(
                        Song(
                            id = id,
                            title = title,
                            artist = artist,
                            album = cursor.getString(albumCol).orEmpty(),
                            duration = duration,
                            path = path,
                            uri = ContentUris.withAppendedId(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                id
                            ).toString(),
                            size = cursor.getLong(sizeCol),
                            dateAdded = cursor.getLong(dateCol)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // 无权限或 MediaStore 异常时返回空列表，界面会提示
        }
        return songs
    }
}
