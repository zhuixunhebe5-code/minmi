package com.localmusic.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 本地轻量存储：隐藏记录、文件夹、置顶、手动顺序、扫描阈值、改名覆盖 */
object Store {

    private const val PREF = "xianyu_music_store"
    private const val KEY_HIDDEN = "hidden_songs"
    private const val KEY_FOLDERS = "folders"
    private const val KEY_MIN_SECONDS = "min_seconds"
    private const val KEY_PINNED = "pinned_ids"
    private const val KEY_ORDER = "song_order"
    private const val KEY_TITLES = "title_overrides"
    private const val KEY_PLAYS = "play_counts"
    private const val SEP = "\u0001"

    const val DEFAULT_MIN_SECONDS = 20L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun minSeconds(context: Context): Long = prefs(context).getLong(KEY_MIN_SECONDS, DEFAULT_MIN_SECONDS)

    fun setMinSeconds(context: Context, seconds: Long) {
        prefs(context).edit().putLong(KEY_MIN_SECONDS, seconds).apply()
    }

    // ---------------- 隐藏 ----------------

    fun hiddenSongs(context: Context): List<Song> {
        val raw = prefs(context).getString(KEY_HIDDEN, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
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
        }.getOrDefault(emptyList())
    }

    fun hiddenIds(context: Context): Set<Long> = hiddenSongs(context).map { it.id }.toSet()

    fun hiddenCount(context: Context): Int = hiddenSongs(context).size

    fun hide(context: Context, song: Song) {
        saveHidden(context, hiddenSongs(context).filterNot { it.id == song.id } + song)
    }

    fun restoreHidden(context: Context, id: Long) {
        saveHidden(context, hiddenSongs(context).filterNot { it.id == id })
    }

    fun restoreAllHidden(context: Context) = saveHidden(context, emptyList())

    fun removeHidden(context: Context, id: Long) = restoreHidden(context, id)

    private fun saveHidden(context: Context, list: List<Song>) {
        val array = JSONArray()
        list.forEach { song ->
            array.put(JSONObject().apply {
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
        prefs(context).edit().putString(KEY_HIDDEN, array.toString()).apply()
    }

    // ---------------- 文件夹 ----------------

    data class Folder(val name: String, val ids: Set<Long>)

    fun folders(context: Context): List<Folder> {
        val raw = prefs(context).getString(KEY_FOLDERS, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val ids = mutableSetOf<Long>()
                o.optJSONArray("ids")?.let { arr ->
                    for (j in 0 until arr.length()) ids.add(arr.optLong(j))
                }
                Folder(o.optString("name"), ids)
            }
        }.getOrDefault(emptyList())
    }

    fun createFolder(context: Context, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        val list = folders(context)
        if (list.any { it.name == trimmed }) return false
        saveFolders(context, list + Folder(trimmed, emptySet()))
        return true
    }

    fun deleteFolder(context: Context, name: String) {
        saveFolders(context, folders(context).filterNot { it.name == name })
    }

    fun folderIds(context: Context, name: String): Set<Long> =
        folders(context).firstOrNull { it.name == name }?.ids ?: emptySet()

    fun addToFolder(context: Context, name: String, ids: List<Long>) {
        saveFolders(context, folders(context).map {
            if (it.name == name) it.copy(ids = it.ids + ids) else it
        })
    }

    fun removeFromFolder(context: Context, name: String, id: Long) {
        saveFolders(context, folders(context).map {
            if (it.name == name) it.copy(ids = it.ids - id) else it
        })
    }

    private fun saveFolders(context: Context, folders: List<Folder>) {
        val array = JSONArray()
        folders.forEach { folder ->
            array.put(JSONObject().apply {
                put("name", folder.name)
                put("ids", JSONArray(folder.ids.toList()))
            })
        }
        prefs(context).edit().putString(KEY_FOLDERS, array.toString()).apply()
    }

    // ---------------- 置顶 ----------------

    fun pinnedIds(context: Context): Set<Long> =
        prefs(context).getStringSet(KEY_PINNED, emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun isPinned(context: Context, id: Long): Boolean = pinnedIds(context).contains(id)

    fun togglePin(context: Context, id: Long): Boolean {
        val ids = pinnedIds(context).toMutableSet()
        val pinned = if (ids.contains(id)) {
            ids.remove(id)
            false
        } else {
            ids.add(id)
            true
        }
        prefs(context).edit()
            .putStringSet(KEY_PINNED, ids.map { it.toString() }.toSet())
            .apply()
        return pinned
    }

    // ---------------- 手动排序 ----------------

    fun savedOrder(context: Context): List<Long> =
        prefs(context).getString(KEY_ORDER, "").orEmpty()
            .split(',')
            .mapNotNull { it.trim().toLongOrNull() }

    fun saveOrder(context: Context, ids: List<Long>) {
        prefs(context).edit().putString(KEY_ORDER, ids.joinToString(",")).apply()
    }

    // ---------------- 播放次数 ----------------

    fun playCounts(context: Context): Map<Long, Int> =
        prefs(context).getStringSet(KEY_PLAYS, emptySet()).orEmpty()
            .mapNotNull { entry ->
                val index = entry.indexOf(SEP)
                if (index <= 0) return@mapNotNull null
                val id = entry.substring(0, index).toLongOrNull() ?: return@mapNotNull null
                val count = entry.substring(index + 1).toIntOrNull() ?: return@mapNotNull null
                id to count
            }
            .toMap()

    /** 播放一次，返回累计次数 */
    fun incrementPlayCount(context: Context, id: Long): Int {
        val counts = playCounts(context).toMutableMap()
        val next = (counts[id] ?: 0) + 1
        counts[id] = next
        prefs(context).edit()
            .putStringSet(KEY_PLAYS, counts.map { "${it.key}$SEP${it.value}" }.toSet())
            .apply()
        return next
    }

    // ---------------- 自定义歌曲名 ----------------

    fun titleOverrides(context: Context): Map<Long, String> =
        prefs(context).getStringSet(KEY_TITLES, emptySet()).orEmpty()
            .mapNotNull { entry ->
                val index = entry.indexOf(SEP)
                if (index <= 0) return@mapNotNull null
                val id = entry.substring(0, index).toLongOrNull() ?: return@mapNotNull null
                id to entry.substring(index + 1)
            }
            .toMap()

    fun setTitleOverride(context: Context, id: Long, title: String) {
        val set = prefs(context).getStringSet(KEY_TITLES, emptySet()).orEmpty()
            .filterNot { it.substringBefore(SEP).toLongOrNull() == id }
            .toMutableSet()
        set.add("$id$SEP$title")
        prefs(context).edit().putStringSet(KEY_TITLES, set).apply()
    }
}
