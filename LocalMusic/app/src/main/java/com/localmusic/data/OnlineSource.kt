package com.localmusic.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 在线曲库：Internet Archive 的公共领域 / CC 授权音频。
 * 免费、无需 API Key；也可用于解析音频直链。
 */
object OnlineSource {

    data class Track(
        val id: String,
        val title: String,
        val creator: String
    )

    data class Resolved(val url: String, val fileName: String)

    private const val BASE = "https://archive.org"

    private val audioExtensions = listOf(".mp3", ".m4a", ".ogg", ".opus", ".flac", ".wav")

    fun search(query: String): List<Track> {
        val q = URLEncoder.encode("mediatype:(audio) AND title:($query)", "UTF-8")
        val url = "$BASE/advancedsearch.php?q=$q" +
            "&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator" +
            "&rows=40&page=1&output=json"

        val body = httpGet(url) ?: throw IOException("无法连接音乐库，请检查网络")
        val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs")
            ?: throw IOException("音乐库返回数据异常")

        val result = mutableListOf<Track>()
        for (i in 0 until docs.length()) {
            val o = docs.optJSONObject(i) ?: continue
            val identifier = o.optString("identifier")
            if (identifier.isBlank()) continue
            result.add(
                Track(
                    id = identifier,
                    title = readText(o.opt("title")).ifBlank { identifier },
                    creator = readText(o.opt("creator")).ifBlank { "未知作者" }
                )
            )
        }
        return result
    }

    /** 读取条目详情，挑选一个可直接下载的音频文件 */
    fun resolve(track: Track): Resolved? {
        val body = httpGet("$BASE/metadata/${track.id}") ?: return null
        val files = JSONObject(body).optJSONArray("files") ?: return null

        var fallback: String? = null
        for (i in 0 until files.length()) {
            val name = files.optJSONObject(i)?.optString("name").orEmpty()
            val lower = name.lowercase()
            if (audioExtensions.none { lower.endsWith(it) }) continue
            if (lower.endsWith(".mp3")) {
                return Resolved(
                    url = "$BASE/download/${track.id}/" + encodePath(name),
                    fileName = sanitize(name)
                )
            }
            if (fallback == null) fallback = name
        }

        val chosen = fallback ?: return null
        return Resolved(
            url = "$BASE/download/${track.id}/" + encodePath(chosen),
            fileName = sanitize(chosen)
        )
    }

    private fun encodePath(name: String): String =
        URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    private fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank {
            "audio_" + System.currentTimeMillis() + ".mp3"
        }

    private fun readText(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is JSONArray -> (0 until value.length())
            .mapNotNull { value.optString(it).takeIf { s -> s.isNotBlank() } }
            .joinToString(" / ")

        else -> value.toString()
    }

    private fun httpGet(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "LocalMusic/1.0 (Android)")
            }
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
