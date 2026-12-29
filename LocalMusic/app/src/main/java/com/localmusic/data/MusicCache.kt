package com.localmusic.data

import android.content.Context

/** 扫描结果内存缓存，供各页面共享，避免重复扫描 */
object MusicCache {

    @Volatile
    var songs: List<Song> = emptyList()
        private set

    @Volatile
    var scanned: Boolean = false
        private set

    @Volatile
    var scanning: Boolean = false
        private set

    private val pending = mutableListOf<(List<Song>) -> Unit>()

    private fun update(list: List<Song>) {
        songs = list
        scanned = true
        scanning = false
        val callbacks = pending.toList()
        pending.clear()
        callbacks.forEach { it(list) }
    }

    /** 数据可能过期（如下载了新文件），下次进入列表时重新扫描 */
    fun clear() {
        songs = emptyList()
        scanned = false
    }

    fun ensure(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        if (scanned) {
            callback(songs)
            return
        }
        enqueueScan(context, minMs, callback)
    }

    fun rescan(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        enqueueScan(context, minMs, callback)
    }

    private fun enqueueScan(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        pending.add(callback)
        if (scanning) return
        scanning = true
        MusicRepository.scan(context, minMs) { list -> update(list) }
    }

    fun byIds(ids: Set<Long>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        return songs.filter { ids.contains(it.id) }
    }
}
