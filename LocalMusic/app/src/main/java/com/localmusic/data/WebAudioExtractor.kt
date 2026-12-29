package com.localmusic.data

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder

/**
 * 从网页 HTML 中提取音频直链。
 * 支持 <audio>/<source> 标签、og:audio 元信息、以及脚本里出现的常见音频地址（含相对路径）。
 */
object WebAudioExtractor {

    data class Candidate(val url: String, val label: String)

    private const val MAX_HTML_BYTES = 3 * 1024 * 1024

    private val audioExt = Regex(
        """\.(mp3|m4a|aac|flac|ogg|opus|wav)(?=$|[?"'\#\s&])""",
        RegexOption.IGNORE_CASE
    )

    private val patterns = listOf(
        Regex(
            """<(?:audio|source|video)[^>]*?src\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """(?:property|name)\s*=\s*["']og:audio["'][^>]*?content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """content\s*=\s*["']([^"']+)["'][^>]*?(?:property|name)\s*=\s*["']og:audio["']""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """["']((?:https?:)?//[^"'\\\s]+?\.(?:mp3|m4a|aac|flac|ogg|opus|wav)(?:\?[^"'\\\s]*)?)["']""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """(?:url|src|file|audio|source)\s*[:=]\s*["']([^"']+\.(?:mp3|m4a|aac|flac|ogg|opus|wav)(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE
        )
    )

    fun extract(pageUrl: String): List<Candidate> {
        val found = LinkedHashMap<String, String>()
        val visited = mutableSetOf<String>()
        val first = fetch(pageUrl) ?: throw IllegalStateException("无法访问该网页")
        parse(pageUrl, first, found, visited, depth = 0)
        return found.map { Candidate(it.key, it.value) }
    }

    private fun parse(
        pageUrl: String,
        html: String,
        found: LinkedHashMap<String, String>,
        visited: MutableSet<String>,
        depth: Int
    ) {
        if (!visited.add(pageUrl)) return
        val base = resolveBase(pageUrl, html)

        patterns.forEach { pattern ->
            pattern.findAll(html).forEach { match ->
                val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (raw.isEmpty() || raw.startsWith("data:")) return@forEach
                val absolute = absoluteUrl(base, raw.replace("&amp;", "&")) ?: return@forEach
                if (!audioExt.containsMatchIn(absolute)) return@forEach
                found.putIfAbsent(absolute, labelOf(absolute))
            }
        }

        // 跟随一层 iframe（很多播客/播放器是内嵌页面）
        if (depth < 1) {
            Regex("""<iframe[^>]*src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .findAll(html)
                .take(3)
                .forEach { match ->
                    val src = absoluteUrl(base, match.groupValues[1]) ?: return@forEach
                    val inner = fetch(src) ?: return@forEach
                    parse(src, inner, found, visited, depth + 1)
                }
        }
    }

    private fun labelOf(url: String): String {
        val raw = url.substringAfterLast('/').substringBefore('?')
        return runCatching { URLDecoder.decode(raw, "UTF-8") }
            .getOrDefault(raw)
            .ifBlank { "网页音频" }
    }

    private fun resolveBase(pageUrl: String, html: String): String {
        val baseTag = Regex(
            """<base[^>]*href\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)
        return baseTag?.let { absoluteUrl(pageUrl, it) } ?: pageUrl
    }

    private fun absoluteUrl(base: String, ref: String): String? = runCatching {
        when {
            ref.startsWith("//") -> URI(base).scheme + ":" + ref
            ref.startsWith("http://") || ref.startsWith("https://") -> ref
            else -> URI(base).resolve(ref).toString()
        }
    }.getOrNull()

    private fun fetch(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"
                )
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            if (connection.responseCode !in 200..299) return null
            val contentType = connection.contentType.orEmpty().lowercase()
            val charset = when {
                contentType.contains("gbk") || contentType.contains("gb2312") -> "GBK"
                else -> "UTF-8"
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            String(bytes, 0, minOf(bytes.size, MAX_HTML_BYTES), charset(charset))
        } catch (e: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun charset(name: String) = java.nio.charset.Charset.forName(name)
}
