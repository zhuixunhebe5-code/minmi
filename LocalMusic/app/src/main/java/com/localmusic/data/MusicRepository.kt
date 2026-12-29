package com.localmusic.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.util.concurrent.Executors

/**
 * 全盘扫描：
 * 1) 先查 MediaStore 中的音频（快、带完整元数据）；
 * 2) 再遍历整个外部存储目录，找出没被系统媒体库收录的音频文件，
 *    用 MediaMetadataRetriever 读取时长，只保留 >= minDurationMs 的；
 * 3) 按文件路径去重、按标题排序。
 */
object MusicRepository {

    private val AUDIO_EXT = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "ape", "amr", "mp2", "3gp", "mid"
    )

    /** 录音目录不受 20 秒限制（短录音也要能出现在列表里） */
    private const val RECORD_DIR = "/本地音乐/录音/"

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun scan(
        context: Context,
        minDurationMs: Long,
        onProgress: (scanned: Int, found: Int) -> Unit = { _, _ -> },
        callback: (List<Song>) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val result = try {
                val storeSongs = queryMediaStore(appContext, minDurationMs)
                val knownPaths = storeSongs.map { it.path }.toMutableSet()
                main.post { onProgress(0, storeSongs.size) }

                val extra = scanFileSystem(appContext, minDurationMs, knownPaths, onProgress)

                (storeSongs + extra)
                    .distinctBy { it.path }
                    .sortedBy { it.title.lowercase() }
            } catch (e: Exception) {
                emptyList<Song>()
            }
            main.post { callback(result) }
        }
    }

    // ---------------- MediaStore ----------------

    private fun queryMediaStore(context: Context, minDurationMs: Long): List<Song> {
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
        val lowerBound = if (minDurationMs > 1000L) 1000L else minDurationMs
        val selection =
            "${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.SIZE} > 0"
        val args = arrayOf(lowerBound.toString())

        runCatching {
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

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val path = cursor.getString(dataCol) ?: continue
                    val duration = cursor.getLong(durationCol)
                    val isRecording = path.contains(RECORD_DIR)
                    if (duration < minDurationMs && !isRecording) continue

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
        }
        return songs
    }

    // ---------------- 全盘文件遍历 ----------------

    private fun scanFileSystem(
        context: Context,
        minDurationMs: Long,
        knownPaths: MutableSet<String>,
        onProgress: (Int, Int) -> Unit
    ): List<Song> {
        val result = mutableListOf<Song>()
        var scanned = 0
        var lastReportAt = 0

        val stack = ArrayDeque<File>()
        collectRoots(context).forEach { if (it.exists()) stack.add(it) }

        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue

            for (file in children) {
                if (file.isDirectory) {
                    // 跳过 Android/data、Android/obb，其余目录（含隐藏目录）都扫
                    if (file.name == "Android" || file.name == "obb") continue
                    stack.add(file)
                    continue
                }
                scanned++
                if (scanned - lastReportAt >= 300) {
                    lastReportAt = scanned
                    val found = result.size
                    main.post { onProgress(scanned, found) }
                }

                val ext = file.extension.lowercase()
                if (ext !in AUDIO_EXT) continue
                if (file.length() < 8 * 1024) continue

                val path = file.absolutePath
                if (!knownPaths.add(path)) continue

                val limit = if (path.contains(RECORD_DIR)) 1000L else minDurationMs
                val song = readFileMeta(file, limit) ?: continue
                result.add(song)
            }
        }
        main.post { onProgress(scanned, result.size) }
        return result
    }

    private fun collectRoots(context: Context): List<File> {
        val roots = linkedSetOf<File>()
        runCatching { Environment.getExternalStorageDirectory()?.let { roots.add(it) } }
        runCatching {
            context.getExternalFilesDirs(null).forEach { dir ->
                dir ?: return@forEach
                val path = dir.absolutePath
                val index = path.indexOf("/Android/")
                if (index > 0) roots.add(File(path.substring(0, index)))
            }
        }
        return roots.toList()
    }

    private fun readFileMeta(file: File, minDurationMs: Long): Song? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (duration < minDurationMs) return null

            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: file.nameWithoutExtension
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: "未知歌手"
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()

            Song(
                id = -kotlin.math.abs(file.absolutePath.hashCode()).toLong(),
                title = title,
                artist = artist,
                album = album,
                duration = duration,
                path = file.absolutePath,
                uri = Uri.fromFile(file).toString(),
                size = file.length(),
                dateAdded = file.lastModified() / 1000
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
