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

    fun update(list: List<Song>) {
        songs = list
        scanned = true
    }

    fun clear() {
        songs = emptyList()
        scanned = false
    }

    fun ensure(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        if (scanned) {
            callback(songs)
            return
        }
        MusicRepository.scan(context, minMs) { list ->
            update(list)
            callback(list)
        }
    }

    fun rescan(context: Context, minMs: Long, callback: (List<Song>) -> Unit) {
        MusicRepository.scan(context, minMs) { list ->
            update(list)
            callback(list)
        }
    }

    fun byIds(ids: Set<Long>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        return songs.filter { ids.contains(it.id) }
    }
}
