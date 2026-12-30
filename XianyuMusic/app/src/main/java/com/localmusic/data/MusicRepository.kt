package com.localmusic.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * 扫描手机音频：
 * 1) MediaStore 全量音频（快速）
 * 2) 从各存储根目录递归遍历文件系统，按扩展名识别，用 MediaMetadataRetriever 读真实时长
 * 两者按路径去重，只保留时长达到阈值的文件。
 */
object MusicRepository {

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "ape", "amr", "3gp", "mid", "m4b"
    )

    fun scan(
        context: Context,
        minDurationMs: Long,
        onProgress: (Int, Int) -> Unit,
        onDone: (List<Song>) -> Unit
    ) {
        Thread {
            val result = LinkedHashMap<String, Song>()
            val checked = intArrayOf(0)

            runCatching { scanMediaStore(context, minDurationMs, result) }

            runCatching {
                storageRoots().forEach { root ->
                    traverse(root, minDurationMs, checked, result) {
                        onProgress(checked[0], result.size)
                    }
                }
            }

            val list = result.values
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            onDone(list)
        }.start()
    }

    private fun scanMediaStore(context: Context, minDurationMs: Long, into: MutableMap<String, Song>) {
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
        val selection = "${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val args = arrayOf(minDurationMs.toString())

        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(5) ?: continue
                val id = cursor.getLong(0)
                val song = Song(
                    id = id,
                    title = cursor.getString(1) ?: File(path).nameWithoutExtension,
                    artist = cursor.getString(2).orEmpty(),
                    album = cursor.getString(3).orEmpty(),
                    duration = cursor.getLong(4),
                    path = path,
                    uri = Uri.withAppendedPath(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString()
                    ).toString(),
                    size = cursor.getLong(6),
                    dateAdded = cursor.getLong(7)
                )
                into[path] = song
            }
        }
    }

    private fun storageRoots(): List<File> {
        val roots = mutableListOf<File>()
        Environment.getExternalStorageDirectory()?.let { roots.add(it) }
        runCatching {
            File("/storage").listFiles()?.forEach { dir ->
                val name = dir.name
                if (dir.isDirectory && name != "emulated" && name != "self" &&
                    name != "sdcard0" && File(dir, "Android").exists()
                ) {
                    roots.add(dir)
                }
            }
        }
        return roots.distinctBy { it.absolutePath }
    }

    private fun traverse(
        dir: File,
        minDurationMs: Long,
        checked: IntArray,
        into: MutableMap<String, Song>,
        onProgress: () -> Unit
    ) {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (file in children) {
            if (file.isDirectory) {
                val name = file.name
                if (name == "Android" || name == "LOST.DIR") continue
                traverse(file, minDurationMs, checked, into, onProgress)
                continue
            }
            val extension = file.extension.lowercase()
            if (extension !in AUDIO_EXTENSIONS) continue
            checked[0]++
            if (checked[0] % 40 == 0) onProgress()

            val path = file.absolutePath
            if (into.containsKey(path)) continue

            val meta = readMeta(file) ?: continue
            val effectiveMin = if (isRecording(path)) 1000L else minDurationMs
            if (meta.first < effectiveMin) continue

            into[path] = Song(
                id = fileId(path),
                title = meta.second.ifBlank { file.nameWithoutExtension },
                artist = meta.third,
                album = meta.fourth.ifBlank { file.parentFile?.name.orEmpty() },
                duration = meta.first,
                path = path,
                uri = Uri.fromFile(file).toString(),
                size = file.length(),
                dateAdded = file.lastModified()
            )
        }
    }

    /** 录音目录的文件不套用 20 秒门槛，避免短录音被过滤 */
    private fun isRecording(path: String): Boolean =
        path.contains("/本地音乐/录音/", ignoreCase = true)

    /** 文件系统扫到的歌曲用负数 ID，避免与媒体库 ID 冲突 */
    fun fileId(path: String): Long = -(path.hashCode().toLong() and 0x7FFFFFFFL) - 1L

    /** 返回 时长、标题、歌手、专辑 */
    private fun readMeta(file: File): Quadruple? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            Quadruple(
                duration,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private data class Quadruple(
        val first: Long,
        val second: String,
        val third: String,
        val fourth: String
    )
}
