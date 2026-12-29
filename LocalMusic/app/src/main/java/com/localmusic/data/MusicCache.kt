package com.localmusic.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 扫描结果缓存，供各页面共享。
 * 结果会落盘到本地，App 启动时直接沿用上次的数据库，不再自动全盘扫描。
 */
object MusicCache {

    private const val CACHE_FILE = "songs_cache.json"

    @Volatile
    var songs: List<Song> = emptyList()
        private set

    @Volatile
    var scanned: Boolean = false
        private set

    @Volatile
    var scanning: Boolean = false
        private set

    @Volatile
    private var progressListener: ((Int, Int) -> Unit)? = null

    private val pending = mutableListOf<(List<Song>) -> Unit>()

    private var appContext: Context? = null

    /** 启动时恢复上次扫描结果；有缓存就不再自动扫描 */
    fun load(context: Context) {
        appContext = context.applicationContext
        if (scanned || scanning) return
        val file = File(appContext!!.filesDir, CACHE_FILE)
        if (!file.exists()) return
        val list = runCatching {
            val text = file.readText()
            if (text.isBlank()) emptyList() else {
                val arr = JSONArray(text)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    Song(
                        id = o.optLong("id"),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        duration = o.optLong("duration"),
                        path = o.optString("path"),
                        uri = o.optString("uri"),
                        size = o.optLong("size"),
                        dateAdded = o.optLong("dateAdded")
                    )
                }
            }
        }.getOrDefault(emptyList())

        if (list.isNotEmpty()) {
            songs = applyOverrides(list)
            scanned = true
        }
    }

    private fun applyOverrides(list: List<Song>): List<Song> {
        val context = appContext ?: return list
        val overrides = Store.titleOverrides(context)
        if (overrides.isEmpty()) return list
        return list.map { song ->
            val title = overrides[song.id]
            if (title != null && title != song.title) song.copy(title = title) else song
        }
    }

    private fun persist() {
        val context = appContext ?: return
        runCatching {
            val arr = JSONArray()
            songs.forEach { song ->
                arr.put(JSONObject().apply {
                    put("id", song.id)
                    put("title", song.title)
                    put("artist", song.artist)
                    put("album", song.album)
                    put("duration", song.duration)
                    put("path", song.path)
                    put("uri", song.uri)
                    put("size", song.size)
                    put("dateAdded", song.dateAdded)
                })
            }
            File(context.filesDir, CACHE_FILE).writeText(arr.toString())
        }
    }

    private fun update(list: List<Song>) {
        songs = applyOverrides(list)
        scanned = true
        scanning = false
        persist()
        val callbacks = pending.toList()
        pending.clear()
        callbacks.forEach { it(songs) }
    }

    /** 数据过期（如下载 / 录音了新文件），下次进入列表时重新扫描 */
    fun clear() {
        songs = emptyList()
        scanned = false
        appContext?.let { File(it.filesDir, CACHE_FILE).delete() }
    }

    fun ensure(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        appContext = context.applicationContext
        if (scanned) {
            callback(songs)
            return
        }
        enqueueScan(context, minMs, callback)
    }

    fun rescan(
        context: Context,
        minMs: Long,
        onProgress: (Int, Int) -> Unit,
        callback: (List<Song>) -> Unit
    ) {
        appContext = context.applicationContext
        progressListener = onProgress
        enqueueScan(context, minMs, callback)
    }

    private fun enqueueScan(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        pending.add(callback)
        if (scanning) return
        scanning = true
        MusicRepository.scan(
            context = context,
            minDurationMs = minMs,
            onProgress = { scannedCount, found ->
                progressListener?.invoke(scannedCount, found)
            }
        ) { list -> update(list) }
    }

    /** 就地更新缓存中的某首歌（如重命名后） */
    fun patch(id: Long, transform: (Song) -> Song) {
        songs = songs.map { if (it.id == id) transform(it) else it }
        persist()
    }

    fun byIds(ids: Set<Long>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        return songs.filter { ids.contains(it.id) }
    }
}
