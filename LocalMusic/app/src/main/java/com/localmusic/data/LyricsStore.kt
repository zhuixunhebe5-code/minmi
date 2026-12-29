package com.localmusic.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 歌词缓存：按歌曲 ID 存在本地，避免重复联网 */
object LyricsStore {

    private fun file(context: Context, id: Long): File {
        val dir = File(context.applicationContext.filesDir, "lyrics")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "song_$id.json")
    }

    fun load(context: Context, id: Long): LyricsSource.Lyrics? {
        val target = file(context, id)
        if (!target.exists()) return null
        return runCatching {
            val json = JSONObject(target.readText())
            val raw = json.optString("raw")
            val lines = LyricsSource.parse(raw)
            if (lines.isEmpty()) null
            else LyricsSource.Lyrics(lines, json.optString("source", "已保存歌词"), raw)
        }.getOrNull()
    }

    fun clear(context: Context, id: Long) {
        runCatching { file(context, id).delete() }
    }

    fun save(context: Context, id: Long, raw: String, source: String) {
        runCatching {
            val json = JSONObject().put("raw", raw).put("source", source)
            file(context, id).writeText(json.toString())
        }
    }
}
