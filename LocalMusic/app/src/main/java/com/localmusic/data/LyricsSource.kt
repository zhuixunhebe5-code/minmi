package com.localmusic.data

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 歌词获取：优先读音频同目录的同名 .lrc / .txt，其次用歌词接口在线搜索。
 * 支持 LRC 时间戳，解析后可用于跟随时滚动。
 */
object LyricsSource {

    data class Line(val timeMs: Long, val text: String) {
        val timed: Boolean get() = timeMs >= 0
    }

    data class Lyrics(val lines: List<Line>, val source: String, val raw: String = "") {
        val timed: Boolean get() = lines.any { it.timed }

        /** 当前播放位置对应的行号，无时间戳返回 -1 */
        fun indexAt(positionMs: Long): Int {
            var index = -1
            lines.forEachIndexed { i, line ->
                if (line.timed && line.timeMs <= positionMs) index = i
            }
            return index
        }
    }

    /** 同目录同名歌词文件 */
    fun local(song: Song): Lyrics? {
        if (song.path.isBlank()) return null
        val base = song.path.substringBeforeLast('.')
        for (ext in listOf("lrc", "LRC", "txt")) {
            val file = File("$base.$ext")
            if (file.exists() && file.length() > 0) {
                val raw = runCatching { file.readText() }.getOrNull() ?: continue
                val lines = parse(raw)
                if (lines.isNotEmpty()) return Lyrics(lines, "本地歌词 · ${file.name}", raw)
            }
        }
        return null
    }

    /** 在线搜索（lyrics.ovh 公开接口，无需密钥） */
    fun fetch(artist: String, title: String): Lyrics? {
        val songTitle = cleanTitle(title)
        if (songTitle.isBlank()) return null
        val singer = artist.trim().ifBlank { "" }
        val url = "https://api.lyrics.ovh/v1/${enc(singer)}/${enc(songTitle)}"
        val body = runCatching { request(url) }.getOrNull()
        if (body.isNullOrBlank()) return null
        val raw = runCatching {
            org.json.JSONObject(body).optString("lyrics")
        }.getOrNull().orEmpty()
        val lines = parse(raw)
        if (lines.isEmpty()) return null
        return Lyrics(lines, "在线歌词 · lyrics.ovh", raw)
    }

    /** 去掉 (Live)、[Remix]、feat. 等后缀，提高匹配率 */
    fun cleanTitle(title: String): String = title
        .replace(Regex("[(（\\[【].*?[)）\\]】]"), " ")
        .replace(Regex("(?i)\\s*(feat\\.?|ft\\.?)\\s.*$"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun enc(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    private fun request(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 12000
            connection.readTimeout = 15000
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "XianyuMusic/2.2 (Android)")
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** 解析 LRC / 纯文本歌词 */
    fun parse(raw: String): List<Line> {
        if (raw.isBlank()) return emptyList()
        val timed = mutableListOf<Line>()
        val plain = mutableListOf<String>()
        val timeTag = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        val metaTag = Regex("^\\[(ar|ti|al|by|offset|re|ve):.*]$", RegexOption.IGNORE_CASE)

        raw.split('\n').forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || metaTag.matches(line)) return@forEach
            val matches = timeTag.findAll(line).toList()
            val text = line.replace(timeTag, "").trim()
            if (matches.isEmpty()) {
                if (timed.isEmpty() && text.isNotEmpty()) plain.add(text)
                return@forEach
            }
            if (text.isEmpty()) return@forEach
            matches.forEach { m ->
                val minutes = m.groupValues[1].toLongOrNull() ?: 0L
                val seconds = m.groupValues[2].toLongOrNull() ?: 0L
                val fraction = m.groupValues[3]
                val millis = when (fraction.length) {
                    0 -> 0L
                    1 -> fraction.toLong() * 100
                    2 -> fraction.toLong() * 10
                    else -> fraction.take(3).toLong()
                }
                timed.add(Line(minutes * 60_000 + seconds * 1000 + millis, text))
            }
        }

        return if (timed.isNotEmpty()) {
            timed.sortedBy { it.timeMs }
        } else {
            // 纯文本：按行展示，去掉多余空行
            plain.filter { it.isNotBlank() }.map { Line(-1L, it) }
        }
    }
}
