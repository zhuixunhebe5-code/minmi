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

    /** 百度（千千音乐）候选列表，供手动选择匹配 */
    data class Candidate(val songId: String, val title: String, val artist: String) {
        val label: String get() = if (artist.isBlank()) title else "$title · $artist"
    }

    /** 百度音乐接口的固定参数 */
    private const val BAIDU_BASE = "https://musicapi.taihe.com/v1/restserver/ting"
    private const val BAIDU_COMMON =
        "format=json&from=android&version=5.9.0.0&channel=0&app_id=16073360"

    /** 关键词搜索百度曲库，返回可选的歌曲条目 */
    fun searchBaidu(keyword: String): List<Candidate> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        val url = "$BAIDU_BASE?method=baidu.ting.search.merge&query=${enc(query)}" +
            "&page_no=1&page_size=15&type=1&$BAIDU_COMMON"
        val body = runCatching { request(url, mapOf("Referer" to "https://music.taihe.com/")) }
            .getOrNull() ?: return emptyList()
        val result = runCatching { org.json.JSONObject(body).optJSONObject("result") }
            .getOrNull() ?: return emptyList()
        val song = result.optJSONObject("song") ?: return emptyList()
        val array = song.optJSONArray("list") ?: return emptyList()

        val candidates = mutableListOf<Candidate>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("songid").ifBlank { item.optString("song_id") }
            val title = item.optString("songname").ifBlank { item.optString("title") }
            val artist = item.optString("artistname").ifBlank { item.optString("author") }
            if (id.isNotBlank() && title.isNotBlank()) {
                candidates.add(Candidate(id, title, artist))
            }
        }
        return candidates
    }

    /** 按百度歌曲 ID 取歌词（含 LRC 时间戳） */
    fun fetchBaidu(songId: String): Lyrics? {
        val url = "$BAIDU_BASE?method=baidu.ting.song.lry&songid=${enc(songId)}&$BAIDU_COMMON"
        val body = runCatching { request(url, mapOf("Referer" to "https://music.taihe.com/")) }
            .getOrNull() ?: return null
        val json = runCatching { org.json.JSONObject(body) }.getOrNull() ?: return null
        val data = json.optJSONObject("result") ?: json
        val lrc = data.optString("lrcContent")
        val raw = lrc.ifBlank { data.optString("lyric") }
        val lines = parse(raw)
        if (lines.isEmpty()) return null
        return Lyrics(lines, "百度歌词 · music.taihe.com", raw)
    }

    /**
     * 综合搜索：先百度，再 lyrics.ovh，最后才放弃。
     * keyword 形如「歌手 歌名」，也可只给歌名。
     */
    fun search(keyword: String): Lyrics? {
        val text = keyword.trim()
        if (text.isEmpty()) return null
        val candidates = searchBaidu(text)
        val first = candidates.firstOrNull()
        if (first != null) {
            val lyrics = fetchBaidu(first.songId)
            if (lyrics != null) return lyrics
        }
        val parts = text.split(Regex("\\s+"), limit = 2)
        val artist = if (parts.size > 1) parts[0] else ""
        return fetch(artist, parts.last())
    }

    /** 把歌词保存到歌曲旁边的 .lrc / .txt，供其它播放器使用 */
    fun saveBeside(song: Song, lyrics: Lyrics): String? {
        if (song.path.isBlank()) return null
        val base = song.path.substringBeforeLast('.')
        val timed = lyrics.lines.any { it.timed }
        val target = File(if (timed) "$base.lrc" else "$base.txt")
        return runCatching {
            target.writeText(lyrics.raw)
            target.name
        }.getOrNull()
    }

    /** 去掉 (Live)、[Remix]、feat. 等后缀，提高匹配率 */
    fun cleanTitle(title: String): String = title
        .replace(Regex("[(（\\[【].*?[)）\\]】]"), " ")
        .replace(Regex("(?i)\\s*(feat\\.?|ft\\.?)\\s.*$"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun enc(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    private fun request(url: String, headers: Map<String, String> = emptyMap()): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 12000
            connection.readTimeout = 15000
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "XianyuMusic/2.2 (Android)")
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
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
