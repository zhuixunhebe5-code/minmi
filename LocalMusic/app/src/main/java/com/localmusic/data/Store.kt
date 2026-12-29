package com.localmusic.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地轻量存储：隐藏歌曲、自定义文件夹、扫描阈值。
 * 隐藏只写记录，不移动 / 不删除手机里的原文件。
 */
object Store {

    private const val PREF = "local_music_store"
    private const val KEY_HIDDEN = "hidden_ids"
    private const val KEY_HIDDEN_META = "hidden_meta"
    private const val KEY_FOLDERS = "folders"
    private const val KEY_MIN_SECONDS = "min_seconds"
    private const val KEY_PINNED = "pinned_ids"
    private const val KEY_ORDER = "song_order"
    private const val KEY_TITLES = "title_overrides"
    private const val SEP = "\u0001"

    const val DEFAULT_MIN_SECONDS = 20L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    // ---------------- 扫描阈值 ----------------

    fun minSeconds(context: Context): Long =
        prefs(context).getLong(KEY_MIN_SECONDS, DEFAULT_MIN_SECONDS)

    fun setMinSeconds(context: Context, seconds: Long) {
        prefs(context).edit().putLong(KEY_MIN_SECONDS, seconds).apply()
    }

    // ---------------- 隐藏 ----------------

    fun hiddenIds(context: Context): Set<Long> =
        prefs(context).getStringSet(KEY_HIDDEN, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun hiddenCount(context: Context): Int = hiddenIds(context).size

    fun isHidden(context: Context, id: Long): Boolean = hiddenIds(context).contains(id)

    fun hide(context: Context, song: Song) {
        val ids = hiddenIds(context).toMutableSet()
        ids.add(song.id)
        val meta = hiddenSongs(context).filterNot { it.id == song.id }.toMutableList()
        meta.add(song)
        prefs(context).edit()
            .putStringSet(KEY_HIDDEN, ids.map { it.toString() }.toSet())
            .putString(KEY_HIDDEN_META, songsToJson(meta).toString())
            .apply()
    }

    fun restore(context: Context, id: Long) {
        val ids = hiddenIds(context).toMutableSet()
        ids.remove(id)
        val meta = hiddenSongs(context).filterNot { it.id == id }
        prefs(context).edit()
            .putStringSet(KEY_HIDDEN, ids.map { it.toString() }.toSet())
            .putString(KEY_HIDDEN_META, songsToJson(meta).toString())
            .apply()
    }

    fun restoreAll(context: Context) {
        prefs(context).edit()
            .remove(KEY_HIDDEN)
            .remove(KEY_HIDDEN_META)
            .apply()
    }

    fun hiddenSongs(context: Context): List<Song> {
        val raw = prefs(context).getString(KEY_HIDDEN_META, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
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
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun songsToJson(songs: List<Song>): JSONArray {
        val arr = JSONArray()
        songs.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("artist", s.artist)
                    .put("album", s.album)
                    .put("duration", s.duration)
                    .put("path", s.path)
                    .put("uri", s.uri)
                    .put("size", s.size)
                    .put("dateAdded", s.dateAdded)
            )
        }
        return arr
    }

    // ---------------- 置顶 ----------------

    fun pinnedIds(context: Context): Set<Long> =
        prefs(context).getStringSet(KEY_PINNED, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun isPinned(context: Context, id: Long): Boolean = pinnedIds(context).contains(id)

    /** 返回操作后是否处于置顶状态 */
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
        prefs(context).getString(KEY_ORDER, "")
            .orEmpty()
            .split(',')
            .mapNotNull { it.trim().toLongOrNull() }

    fun saveOrder(context: Context, ids: List<Long>) {
        prefs(context).edit().putString(KEY_ORDER, ids.joinToString(",")).apply()
    }

    // ---------------- 自定义歌曲名 ----------------

    /** 重命名后记录的自定义名称，重新扫描时也优先显示 */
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

    // ---------------- 文件夹（虚拟分组） ----------------

    data class Folder(val name: String, val ids: MutableSet<Long> = mutableSetOf())

    fun folders(context: Context): MutableList<Folder> {
        val raw = prefs(context).getString(KEY_FOLDERS, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<Folder>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ids = mutableSetOf<Long>()
                val idArr = o.optJSONArray("ids") ?: JSONArray()
                for (j in 0 until idArr.length()) ids.add(idArr.getLong(j))
                result.add(Folder(o.getString("name"), ids))
            }
            result
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    private fun saveFolders(context: Context, folders: List<Folder>) {
        val arr = JSONArray()
        folders.forEach { f ->
            val ids = JSONArray()
            f.ids.forEach { ids.put(it) }
            arr.put(JSONObject().put("name", f.name).put("ids", ids))
        }
        prefs(context).edit().putString(KEY_FOLDERS, arr.toString()).apply()
    }

    /** 新建文件夹，名称重复或为空时返回 false */
    fun createFolder(context: Context, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        val folders = folders(context)
        if (folders.any { it.name.equals(trimmed, ignoreCase = true) }) return false
        folders.add(Folder(trimmed))
        saveFolders(context, folders)
        return true
    }

    fun deleteFolder(context: Context, name: String) {
        val folders = folders(context).filterNot { it.name == name }
        saveFolders(context, folders)
    }

    fun addToFolder(context: Context, name: String, ids: Collection<Long>) {
        val folders = folders(context)
        val target = folders.firstOrNull { it.name == name } ?: return
        target.ids.addAll(ids)
        saveFolders(context, folders)
    }

    fun removeFromFolder(context: Context, name: String, id: Long) {
        val folders = folders(context)
        val target = folders.firstOrNull { it.name == name } ?: return
        target.ids.remove(id)
        saveFolders(context, folders)
    }

    fun folderIds(context: Context, name: String): Set<Long> =
        folders(context).firstOrNull { it.name == name }?.ids ?: emptySet()
}
